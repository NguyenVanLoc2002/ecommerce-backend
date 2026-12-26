-- REF-03 R2: new UTC server milestones, no inferred history or data backfill.
-- Collection observation means the canonical source was already present and locked,
-- not the actual collection timestamp. Explicit documentary confirmation is mandatory.
ALTER TABLE independent_refund_cases
    ADD COLUMN collection_observed_at_utc VARCHAR(40) NULL,
    ADD COLUMN approved_at_utc VARCHAR(40) NULL,
    ADD COLUMN confirmed_collection_before_transfer BOOLEAN NULL;
ALTER TABLE independent_refund_history
    ADD COLUMN collection_observed_at_utc VARCHAR(40) NULL,
    ADD COLUMN approved_at_utc VARCHAR(40) NULL,
    ADD COLUMN confirmed_collection_before_transfer BOOLEAN NULL;
ALTER TABLE independent_refund_settlements
    ADD COLUMN collection_observed_at_utc VARCHAR(40) NULL,
    ADD COLUMN approved_at_utc VARCHAR(40) NULL,
    ADD COLUMN confirmed_collection_before_transfer BOOLEAN NULL;
DELIMITER $$
CREATE TRIGGER independent_refund_chronology_guard BEFORE UPDATE ON independent_refund_cases FOR EACH ROW
BEGIN
    IF NOT (NEW.collection_observed_at_utc <=> OLD.collection_observed_at_utc)
        OR (NOT (NEW.approved_at_utc <=> OLD.approved_at_utc)
            AND NOT (OLD.approved_at_utc IS NULL AND OLD.state='REQUESTED' AND NEW.state='APPROVED'))
        OR (NOT (NEW.confirmed_collection_before_transfer <=> OLD.confirmed_collection_before_transfer)
            AND NOT (OLD.confirmed_collection_before_transfer IS NULL AND OLD.state='VERIFY_PENDING' AND NEW.state='SETTLED')) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Independent refund chronology provenance immutable';
    END IF;
    IF NEW.state='SETTLED' AND OLD.state<>'SETTLED' AND
       (OLD.collection_observed_at_utc IS NULL OR OLD.approved_at_utc IS NULL
        OR NOT (NEW.confirmed_collection_before_transfer <=> TRUE)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Independent refund chronology evidence required';
    END IF;
END$$
DELIMITER ;
