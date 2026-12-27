-- LOY-107: explicit per-account controls, independent metadata, prospective attribution.
-- No historical assignment/preparation or event provenance is inferred.
INSERT INTO staff_permissions(code, minimum_role, staff_delegable, warehouse_minimum_role)
VALUES ('loyalty.assignment.manage','ADMIN',FALSE,NULL),
       ('loyalty.preparation.write','STAFF',FALSE,NULL),
       ('loyalty.report.read','ADMIN',FALSE,NULL);
UPDATE staff_permission_policy SET revision=revision+1 WHERE id=1;

CREATE TABLE loyalty_redemption_operations (
    redemption_id CHAR(36) PRIMARY KEY,
    revision BIGINT NOT NULL DEFAULT 0,
    cycle_id CHAR(36),
    assignee_id CHAR(36),
    assignment_known BOOLEAN NOT NULL DEFAULT FALSE,
    preparation VARCHAR(16),
    CONSTRAINT fk_loyalty_operations_redemption FOREIGN KEY (redemption_id) REFERENCES loyalty_redemptions(id),
    CONSTRAINT ck_loyalty_operations_metadata CHECK (
       revision >= 0 AND (assignee_id IS NULL OR assignment_known)
       AND (preparation IS NULL OR (cycle_id IS NOT NULL AND preparation IN ('NOT_STARTED','PREPARING','READY'))))
);

CREATE TABLE loyalty_operations_history (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    redemption_id CHAR(36) NOT NULL,
    revision BIGINT NOT NULL,
    action VARCHAR(32) NOT NULL,
    actor_id CHAR(36) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    reason VARCHAR(500),
    permission_scope VARCHAR(16) NOT NULL DEFAULT 'GLOBAL',
    before_cycle_id CHAR(36), before_assignee_id CHAR(36),
    before_assignment_known BOOLEAN NOT NULL, before_preparation VARCHAR(16),
    after_cycle_id CHAR(36), after_assignee_id CHAR(36),
    after_assignment_known BOOLEAN NOT NULL, after_preparation VARCHAR(16),
    CONSTRAINT fk_loyalty_ops_history_redemption FOREIGN KEY (redemption_id) REFERENCES loyalty_redemptions(id),
    CONSTRAINT uq_loyalty_ops_history_revision UNIQUE (redemption_id,revision),
    INDEX idx_loyalty_ops_history_page (redemption_id,id)
);

ALTER TABLE loyalty_redemption_events
    ADD COLUMN operations_cycle_id CHAR(36),
    ADD COLUMN operations_assignee_id CHAR(36),
    ADD COLUMN operations_assignment_known BOOLEAN,
    ADD INDEX idx_loyalty_event_recorded (occurred_at,id);
CREATE INDEX idx_loyalty_redemption_backlog ON loyalty_redemptions(status,id);
CREATE INDEX idx_loyalty_ledger_period ON customer_membership_ledger(source_type,occurred_at,id);

-- Lifecycle metadata fences and event provenance are attached to existing authoritative
-- database writes in the same transaction. This also covers rolling old writers and
-- rollback to the base executable. Never update/repair pre-V88 events.
DELIMITER $$
CREATE TRIGGER loyalty_ops_create AFTER INSERT ON loyalty_redemptions FOR EACH ROW
BEGIN
    INSERT INTO loyalty_redemption_operations
        (redemption_id,revision,cycle_id,assignee_id,assignment_known,preparation)
    VALUES (NEW.id,0,UUID(),NULL,TRUE,'NOT_STARTED');
END$$

CREATE TRIGGER loyalty_ops_event_before BEFORE INSERT ON loyalty_redemption_events FOR EACH ROW
BEGIN
    DECLARE current_cycle CHAR(36);
    DECLARE current_assignee CHAR(36);
    DECLARE current_known BOOLEAN;
    -- A legacy row gets only an UNKNOWN shell at the first prospective event.
    INSERT INTO loyalty_redemption_operations(redemption_id,revision,assignment_known)
    VALUES (NEW.redemption_id,0,FALSE)
    ON DUPLICATE KEY UPDATE redemption_id=loyalty_redemption_operations.redemption_id;
    SELECT cycle_id,assignee_id,assignment_known INTO current_cycle,current_assignee,current_known
    FROM loyalty_redemption_operations WHERE redemption_id=NEW.redemption_id;
    SET NEW.operations_cycle_id=current_cycle;
    SET NEW.operations_assignee_id=current_assignee;
    SET NEW.operations_assignment_known=current_known;
END$$

CREATE TRIGGER loyalty_ops_event_after AFTER INSERT ON loyalty_redemption_events FOR EACH ROW
BEGIN
    DECLARE current_revision BIGINT;
    DECLARE current_preparation VARCHAR(16);
    DECLARE next_cycle CHAR(36);
    SELECT revision,preparation INTO current_revision,current_preparation
    FROM loyalty_redemption_operations WHERE redemption_id=NEW.redemption_id;
    IF NEW.action='ACCEPTED' AND NEW.operations_cycle_id IS NOT NULL THEN
        INSERT INTO loyalty_operations_history(redemption_id,revision,action,actor_id,occurred_at,reason,permission_scope,
            before_cycle_id,before_assignee_id,before_assignment_known,before_preparation,
            after_cycle_id,after_assignee_id,after_assignment_known,after_preparation)
        VALUES(NEW.redemption_id,current_revision,'CREATE_CYCLE',NEW.actor_id,NEW.occurred_at,NULL,'LIFECYCLE',
            NULL,NULL,FALSE,NULL,NEW.operations_cycle_id,NULL,TRUE,'NOT_STARTED');
    ELSEIF NEW.action='REPLACE' THEN
        SET next_cycle=UUID();
        INSERT INTO loyalty_operations_history(redemption_id,revision,action,actor_id,occurred_at,reason,permission_scope,
            before_cycle_id,before_assignee_id,before_assignment_known,before_preparation,
            after_cycle_id,after_assignee_id,after_assignment_known,after_preparation)
        VALUES(NEW.redemption_id,current_revision+1,'REPLACE_CYCLE',NEW.actor_id,NEW.occurred_at,NEW.reason,'LIFECYCLE',
            NEW.operations_cycle_id,NEW.operations_assignee_id,NEW.operations_assignment_known,current_preparation,
            next_cycle,NULL,TRUE,'NOT_STARTED');
        UPDATE loyalty_redemption_operations SET revision=current_revision+1,
            cycle_id=next_cycle,assignee_id=NULL,assignment_known=TRUE,preparation='NOT_STARTED'
        WHERE redemption_id=NEW.redemption_id;
    ELSE
        UPDATE loyalty_redemption_operations SET revision=current_revision+1 WHERE redemption_id=NEW.redemption_id;
    END IF;
END$$

CREATE TRIGGER loyalty_ops_event_provenance_immutable BEFORE UPDATE ON loyalty_redemption_events FOR EACH ROW
BEGIN
    IF NOT (NEW.operations_cycle_id <=> OLD.operations_cycle_id)
        OR NOT (NEW.operations_assignee_id <=> OLD.operations_assignee_id)
        OR NOT (NEW.operations_assignment_known <=> OLD.operations_assignment_known) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Loyalty operations event provenance is immutable';
    END IF;
END$$
CREATE TRIGGER loyalty_ops_history_immutable_update BEFORE UPDATE ON loyalty_operations_history FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Loyalty operations history is append-only';
END$$
CREATE TRIGGER loyalty_ops_history_immutable_delete BEFORE DELETE ON loyalty_operations_history FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Loyalty operations history is append-only';
END$$
DELIMITER ;
