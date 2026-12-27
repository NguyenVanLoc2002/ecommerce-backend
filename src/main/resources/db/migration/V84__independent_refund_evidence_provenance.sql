-- R1 additive provenance. Historical rows are not backfilled with guessed transfer times.
-- Offset-bearing ISO strings preserve source offset exactly; server stamps are UTC.
ALTER TABLE independent_refund_cases
    ADD COLUMN evidence_source VARCHAR(40) NULL,
    ADD COLUMN actual_transfer_at VARCHAR(40) NULL,
    ADD COLUMN evidence_recorded_at VARCHAR(40) NULL,
    ADD COLUMN verified_at_utc VARCHAR(40) NULL,
    ADD COLUMN evidence_revision VARCHAR(18) NULL;
ALTER TABLE independent_refund_history
    ADD COLUMN evidence_source VARCHAR(40) NULL,
    ADD COLUMN actual_transfer_at VARCHAR(40) NULL,
    ADD COLUMN evidence_recorded_at VARCHAR(40) NULL,
    ADD COLUMN verified_at_utc VARCHAR(40) NULL,
    ADD COLUMN evidence_revision VARCHAR(18) NULL;
ALTER TABLE independent_refund_settlements
    ADD COLUMN evidence_source VARCHAR(40) NULL,
    ADD COLUMN actual_transfer_at VARCHAR(40) NULL,
    ADD COLUMN evidence_recorded_at VARCHAR(40) NULL,
    ADD COLUMN verified_at_utc VARCHAR(40) NULL,
    ADD COLUMN evidence_revision VARCHAR(18) NULL;
-- Case evidence, once submitted, is revision-bound and immutable even on later state updates.
DELIMITER $$
CREATE TRIGGER independent_refund_provenance_guard BEFORE UPDATE ON independent_refund_cases FOR EACH ROW
BEGIN
    IF OLD.evidence_revision IS NOT NULL AND (
         NOT (NEW.evidence_source <=> OLD.evidence_source)
         OR NOT (NEW.actual_transfer_at <=> OLD.actual_transfer_at)
         OR NOT (NEW.evidence_recorded_at <=> OLD.evidence_recorded_at)
         OR NOT (NEW.evidence_revision <=> OLD.evidence_revision)
         OR NOT (NEW.evidence_ref <=> OLD.evidence_ref)
         OR NOT (NEW.settlement_account <=> OLD.settlement_account)
         OR NOT (NEW.settlement_reference <=> OLD.settlement_reference)
         OR NOT (NEW.settlement_currency <=> OLD.settlement_currency)
         OR NOT (NEW.settlement_amount <=> OLD.settlement_amount)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Independent refund transfer provenance immutable';
    END IF;
    IF OLD.verified_at_utc IS NOT NULL AND NOT (NEW.verified_at_utc <=> OLD.verified_at_utc) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Independent refund verification provenance immutable';
    END IF;
    IF NEW.state='VERIFY_PENDING' AND OLD.state<>'VERIFY_PENDING' AND (
        NEW.evidence_source IS NULL OR NEW.actual_transfer_at IS NULL OR NEW.evidence_recorded_at IS NULL
        OR NOT (NEW.evidence_revision <=> CAST(NEW.revision AS CHAR))) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Independent refund transfer provenance required';
    END IF;
    IF NEW.state='SETTLED' AND OLD.state<>'SETTLED' AND (
        OLD.state<>'VERIFY_PENDING' OR OLD.evidence_source IS NULL OR OLD.actual_transfer_at IS NULL
        OR OLD.evidence_recorded_at IS NULL OR NOT (OLD.evidence_revision <=> CAST(OLD.revision AS CHAR))
        OR NEW.verified_at_utc IS NULL) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Independent refund exact transfer provenance required';
    END IF;
END$$
DELIMITER ;
