-- F08: additive, no role grants, no activation.
INSERT INTO staff_permissions(code, minimum_role, staff_delegable, warehouse_minimum_role) VALUES
('payment.refund.cases.read','ADMIN',FALSE,NULL),
('payment.refund.cases.request','ADMIN',FALSE,NULL),
('payment.refund.cases.approve','ADMIN',FALSE,NULL),
('payment.refund.cases.execute','ADMIN',FALSE,NULL),
('payment.refund.cases.verify','ADMIN',FALSE,NULL);
UPDATE staff_permission_policy SET revision=revision+1 WHERE id=1;

CREATE TABLE independent_refund_control (
    id INT PRIMARY KEY,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    legacy_reconciled BOOLEAN NOT NULL DEFAULT FALSE,
    activation_receipt VARCHAR(200) NULL
);
INSERT INTO independent_refund_control(id,enabled,legacy_reconciled) VALUES(1,FALSE,FALSE);

CREATE TABLE independent_refund_cases (
    id CHAR(36) PRIMARY KEY,
    payment_id CHAR(36) NOT NULL,
    refund_id CHAR(36) NULL,
    amount DECIMAL(18,2) NOT NULL CHECK(amount>0),
    currency CHAR(3) NOT NULL,
    original_provider_currency CHAR(3) NULL,
    original_provider_amount DECIMAL(18,2) NULL,
    original_exchange_rate DECIMAL(18,6) NULL,
    collection_evidence_id CHAR(36) NOT NULL,
    reason_category VARCHAR(32) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    state VARCHAR(32) NOT NULL CHECK(state IN ('REQUESTED','APPROVED','EXECUTING','UNKNOWN','VERIFY_PENDING','SETTLED','CANCELLED')),
    revision BIGINT NOT NULL DEFAULT 0,
    maker_id CHAR(36) NOT NULL,
    checker_id CHAR(36) NULL,
    executor_id CHAR(36) NULL,
    verifier_id CHAR(36) NULL,
    settlement_account VARCHAR(100) NULL,
    settlement_reference VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    settlement_currency CHAR(3) NULL,
    settlement_amount DECIMAL(18,2) NULL,
    evidence_ref VARCHAR(200) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_independent_refund_reservation(refund_id),
    INDEX ix_independent_refund_queue(state,updated_at,id),
    INDEX ix_independent_refund_payment(payment_id,updated_at,id)
);
ALTER TABLE payment_refunds ADD COLUMN independent_case_id CHAR(36) NULL;
ALTER TABLE payment_refunds ADD UNIQUE KEY uq_refund_case(independent_case_id);
ALTER TABLE payment_refunds ADD CONSTRAINT fk_refund_case FOREIGN KEY(independent_case_id) REFERENCES independent_refund_cases(id);

CREATE TABLE independent_refund_history (
    case_id CHAR(36) NOT NULL,
    revision BIGINT NOT NULL,
    actor_id CHAR(36) NOT NULL,
    action VARCHAR(40) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    before_state VARCHAR(32) NULL,
    after_state VARCHAR(32) NOT NULL,
    evidence_ref VARCHAR(200) NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY(case_id,revision),
    FOREIGN KEY(case_id) REFERENCES independent_refund_cases(id)
);
CREATE TABLE independent_refund_replays (
    actor_id CHAR(36) NOT NULL,
    idempotency_key VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    request_hash CHAR(64) NOT NULL,
    case_id CHAR(36) NOT NULL,
    receipt JSON NOT NULL,
    PRIMARY KEY(actor_id,idempotency_key),
    FOREIGN KEY(case_id) REFERENCES independent_refund_cases(id)
);
-- Registry namespace is the actual single transfer; never payment/case identity.
-- A conservative unique normalized reference additionally rejects ambiguous collisions.
CREATE TABLE independent_refund_settlements (
    identity_hash CHAR(64) PRIMARY KEY,
    reference_key VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    case_id CHAR(36) NOT NULL UNIQUE,
    refund_id CHAR(36) NOT NULL UNIQUE,
    account_label VARCHAR(100) NOT NULL,
    currency CHAR(3) NOT NULL,
    amount DECIMAL(18,2) NOT NULL CHECK(amount>0),
    evidence_ref VARCHAR(200) NOT NULL,
    verified_by CHAR(36) NOT NULL,
    verified_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_independent_actual_reference(reference_key),
    FOREIGN KEY(case_id) REFERENCES independent_refund_cases(id)
);

-- All legacy/Return writers lock this singleton as they modify refund rows. The DB
-- fence is independent of app version/flag and stays ON during emergency stop.
DELIMITER $$
CREATE TRIGGER independent_refund_insert_guard BEFORE INSERT ON payment_refunds FOR EACH ROW
BEGIN
    DECLARE gate_enabled BOOLEAN;
    DECLARE matching_case INT;
    DECLARE claim_count INT;
    SELECT enabled INTO gate_enabled FROM independent_refund_control WHERE id=1 FOR UPDATE;
    IF NEW.independent_case_id IS NULL THEN
        IF gate_enabled AND NEW.return_id IS NULL THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Legacy outside-Return refund writer fenced';
        END IF;
        SELECT COUNT(*) INTO claim_count FROM independent_refund_settlements s
        WHERE s.reference_key=LOWER(TRIM(NEW.provider_refund_id))
           OR s.reference_key=LOWER(TRIM(SUBSTRING_INDEX(NEW.settlement_reference,':',-1))) FOR UPDATE;
        IF claim_count>0 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Actual refund transfer already claimed';
        END IF;
    ELSE
        SELECT COUNT(*) INTO matching_case FROM independent_refund_cases c
        WHERE c.id=NEW.independent_case_id AND c.payment_id=NEW.payment_id
          AND c.amount=NEW.amount AND c.state='REQUESTED' AND c.refund_id IS NULL;
        IF NOT gate_enabled OR matching_case<>1 OR NEW.status<>'PENDING' OR NEW.return_id IS NOT NULL THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Independent refund reservation invalid';
        END IF;
    END IF;
END$$
CREATE TRIGGER independent_refund_update_guard BEFORE UPDATE ON payment_refunds FOR EACH ROW
BEGIN
    DECLARE gate_enabled BOOLEAN;
    DECLARE matching_case INT;
    DECLARE claim_count INT;
    SELECT enabled INTO gate_enabled FROM independent_refund_control WHERE id=1 FOR UPDATE;
    IF NOT (NEW.independent_case_id <=> OLD.independent_case_id) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Independent refund ownership immutable';
    END IF;
    IF OLD.independent_case_id IS NULL THEN
        IF gate_enabled AND OLD.return_id IS NULL THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Legacy outside-Return refund writer fenced';
        END IF;
        SELECT COUNT(*) INTO claim_count FROM independent_refund_settlements s
        WHERE s.reference_key=LOWER(TRIM(NEW.provider_refund_id))
           OR s.reference_key=LOWER(TRIM(SUBSTRING_INDEX(NEW.settlement_reference,':',-1))) FOR UPDATE;
        IF claim_count>0 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Actual refund transfer already claimed';
        END IF;
    ELSE
        SELECT COUNT(*) INTO matching_case FROM independent_refund_cases c
        WHERE c.id=OLD.independent_case_id AND c.refund_id=OLD.id AND c.payment_id=NEW.payment_id
          AND c.amount=NEW.amount
          AND ((NEW.status='PENDING' AND c.state IN ('REQUESTED','APPROVED'))
            OR (NEW.status='PROCESSING' AND c.state IN ('EXECUTING','UNKNOWN','VERIFY_PENDING'))
            OR (NEW.status='CANCELLED' AND c.state='CANCELLED')
            OR (NEW.status='COMPLETED' AND c.state='SETTLED'
                AND EXISTS (SELECT 1 FROM independent_refund_settlements s
                    WHERE s.case_id=c.id AND s.refund_id=OLD.id)));
        IF NOT gate_enabled OR matching_case<>1 OR NEW.return_id IS NOT NULL
          OR NOT (NEW.amount <=> OLD.amount) OR NOT (NEW.payment_id <=> OLD.payment_id)
          OR OLD.status IN ('COMPLETED','CANCELLED') THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Independent refund state fenced';
        END IF;
    END IF;
END$$
CREATE TRIGGER independent_refund_control_guard BEFORE UPDATE ON independent_refund_control FOR EACH ROW
BEGIN
    DECLARE unresolved_count INT;
    IF NEW.enabled AND NOT OLD.enabled THEN
        SELECT COUNT(*) INTO unresolved_count FROM payment_refunds
        WHERE independent_case_id IS NULL AND (
            (return_id IS NULL AND status IN ('PENDING','PROCESSING'))
            OR (status='COMPLETED' AND COALESCE(
                NULLIF(TRIM(provider_refund_id),''),
                NULLIF(TRIM(SUBSTRING_INDEX(settlement_reference,':',-1)),'')
            ) IS NULL)
        );
        IF NOT NEW.legacy_reconciled OR NEW.activation_receipt IS NULL OR TRIM(NEW.activation_receipt)=''
            OR unresolved_count>0 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Legacy holds or completed unknown settlement identity require reconciliation before activation';
        END IF;
    END IF;
    IF OLD.enabled AND NOT NEW.enabled THEN
        SELECT COUNT(*) INTO unresolved_count FROM independent_refund_cases
        WHERE state NOT IN ('SETTLED','CANCELLED');
        IF unresolved_count>0 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Keep writer fence while independent holds remain';
        END IF;
    END IF;
END$$
DELIMITER ;
