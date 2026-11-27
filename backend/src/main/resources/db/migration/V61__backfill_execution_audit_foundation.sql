-- =========================================================================
-- V61: Persistent Backfill Execution Audit Foundation (Phase 2.10.8E - Slice 2C-4)
-- =========================================================================
-- Establishes durable, append-only audit storage for controlled historical
-- payment backfill batches and per-record execution attempts.
-- Protects financial audit history against UPDATE, DELETE, and cascade deletes.
-- =========================================================================

CREATE TABLE IF NOT EXISTS backfill_execution_batches (
    id BIGSERIAL PRIMARY KEY,
    batch_ref VARCHAR(64) NOT NULL UNIQUE,
    shop_id BIGINT NOT NULL REFERENCES shops(id) ON DELETE RESTRICT,
    manifest_id VARCHAR(100) NOT NULL,
    manifest_version VARCHAR(20) NOT NULL,
    manifest_checksum VARCHAR(128) NOT NULL,
    execution_mode VARCHAR(30) NOT NULL,
    batch_status VARCHAR(35) NOT NULL DEFAULT 'CREATED',
    execution_mechanism_version VARCHAR(32) NOT NULL,
    approved_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    approval_timestamp TIMESTAMP WITH TIME ZONE,
    batch_size INTEGER NOT NULL,
    executed_count INTEGER NOT NULL DEFAULT 0,
    simulated_count INTEGER NOT NULL DEFAULT 0,
    skipped_count INTEGER NOT NULL DEFAULT 0,
    rejected_count INTEGER NOT NULL DEFAULT 0,
    failed_count INTEGER NOT NULL DEFAULT 0,
    batch_result_summary VARCHAR(500),
    batch_failure_summary VARCHAR(500),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMP WITH TIME ZONE,

    CONSTRAINT uq_beb_batch_ref_shop UNIQUE (batch_ref, shop_id),
    CONSTRAINT chk_beb_mode CHECK (execution_mode IN ('DRY_RUN_SIMULATION', 'CONTROLLED_EXECUTION')),
    CONSTRAINT chk_beb_status CHECK (batch_status IN (
        'CREATED', 'APPROVAL_VALIDATED', 'EXECUTION_ATTEMPTED',
        'COMPLETED', 'COMPLETED_WITH_FAILURES', 'FAILED', 'REJECTED'
    )),
    CONSTRAINT chk_beb_batch_size CHECK (batch_size >= 0 AND batch_size <= 50),
    CONSTRAINT chk_beb_counts_non_neg CHECK (
        executed_count >= 0 AND simulated_count >= 0 AND skipped_count >= 0
        AND rejected_count >= 0 AND failed_count >= 0
    )
);

CREATE TABLE IF NOT EXISTS backfill_execution_audit_records (
    id BIGSERIAL PRIMARY KEY,
    batch_id BIGINT NOT NULL REFERENCES backfill_execution_batches(id) ON DELETE RESTRICT,
    batch_ref VARCHAR(64) NOT NULL,
    shop_id BIGINT NOT NULL REFERENCES shops(id) ON DELETE RESTRICT,
    order_id BIGINT NOT NULL,
    payment_id BIGINT NOT NULL REFERENCES payments(id) ON DELETE RESTRICT,
    approved_fingerprint VARCHAR(128) NOT NULL,
    idempotency_key VARCHAR(120) NOT NULL,
    approved_amount NUMERIC(12, 2) NOT NULL,
    execution_attempt INTEGER NOT NULL,
    execution_status VARCHAR(40) NOT NULL,
    revalidation_status VARCHAR(30) NOT NULL,
    revalidation_reason VARCHAR(500),
    execution_timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_ledger_transaction_id BIGINT,
    created_ledger_transaction_ref VARCHAR(64),
    failure_reason VARCHAR(500),
    execution_mechanism_version VARCHAR(32) NOT NULL,
    audit_metadata VARCHAR(500),

    CONSTRAINT fk_bear_batch_shop FOREIGN KEY (batch_ref, shop_id)
        REFERENCES backfill_execution_batches(batch_ref, shop_id) ON DELETE RESTRICT,
    CONSTRAINT fk_bear_order_shop FOREIGN KEY (order_id, shop_id)
        REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT fk_bear_ledger_tx FOREIGN KEY (created_ledger_transaction_id)
        REFERENCES order_payment_transactions(id) ON DELETE RESTRICT,
    CONSTRAINT uq_bear_batch_order_attempt UNIQUE (batch_id, order_id, execution_attempt),
    CONSTRAINT chk_bear_amount_positive CHECK (approved_amount > 0),
    CONSTRAINT chk_bear_attempt_positive CHECK (execution_attempt >= 1),
    CONSTRAINT chk_bear_status CHECK (execution_status IN (
        'PENDING', 'REVALIDATION_PASSED', 'REVALIDATION_REJECTED',
        'EXECUTION_SIMULATED', 'EXECUTION_SUCCESSFUL', 'EXECUTION_FAILED_ROLLED_BACK',
        'SKIPPED_ALREADY_RECORDED', 'SKIPPED_IDEMPOTENCY', 'REJECTED_INVALID_APPROVAL'
    )),
    CONSTRAINT chk_bear_tx_consistency CHECK (
        (execution_status = 'EXECUTION_SUCCESSFUL' AND created_ledger_transaction_id IS NOT NULL AND created_ledger_transaction_ref IS NOT NULL)
        OR (execution_status <> 'EXECUTION_SUCCESSFUL' AND created_ledger_transaction_id IS NULL)
    )
);

CREATE INDEX IF NOT EXISTS idx_beb_shop_created ON backfill_execution_batches(shop_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_bear_shop_status ON backfill_execution_audit_records(shop_id, execution_status, execution_timestamp DESC);
CREATE INDEX IF NOT EXISTS idx_bear_batch_id ON backfill_execution_audit_records(batch_id, execution_attempt);
CREATE INDEX IF NOT EXISTS idx_bear_idempotency ON backfill_execution_audit_records(shop_id, idempotency_key);
CREATE INDEX IF NOT EXISTS idx_bear_tx_ref ON backfill_execution_audit_records(shop_id, created_ledger_transaction_ref)
    WHERE created_ledger_transaction_ref IS NOT NULL;

-- =========================================================================
-- Immutability & Lifecycle Enforcement Triggers
-- =========================================================================

-- 1. Per-record audit rows are strictly append-only (no UPDATE or DELETE)
CREATE OR REPLACE FUNCTION fn_backfill_audit_immutable()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'Backfill audit records in % are append-only and cannot be modified or deleted', TG_TABLE_NAME;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_bear_immutable ON backfill_execution_audit_records;
CREATE TRIGGER trg_bear_immutable
    BEFORE UPDATE OR DELETE ON backfill_execution_audit_records
    FOR EACH ROW EXECUTE FUNCTION fn_backfill_audit_immutable();

-- 2. Batch rows cannot be deleted, immutable metadata cannot change, and lifecycle transitions are validated
CREATE OR REPLACE FUNCTION fn_backfill_batch_guard()
RETURNS TRIGGER AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Backfill execution batches cannot be deleted';
    END IF;

    IF NEW.id <> OLD.id
       OR NEW.batch_ref <> OLD.batch_ref
       OR NEW.shop_id <> OLD.shop_id
       OR NEW.manifest_id <> OLD.manifest_id
       OR NEW.manifest_version <> OLD.manifest_version
       OR NEW.manifest_checksum <> OLD.manifest_checksum
       OR NEW.execution_mode <> OLD.execution_mode
       OR NEW.execution_mechanism_version <> OLD.execution_mechanism_version
       OR NEW.approved_by_user_id IS DISTINCT FROM OLD.approved_by_user_id
       OR NEW.approval_timestamp IS DISTINCT FROM OLD.approval_timestamp
       OR NEW.batch_size <> OLD.batch_size
       OR NEW.created_at <> OLD.created_at THEN
        RAISE EXCEPTION 'Immutable metadata on backfill_execution_batches cannot be modified';
    END IF;

    IF NEW.batch_status <> OLD.batch_status THEN
        IF OLD.batch_status = 'CREATED' AND NEW.batch_status NOT IN ('APPROVAL_VALIDATED', 'REJECTED') THEN
            RAISE EXCEPTION 'Invalid batch lifecycle transition from % to %', OLD.batch_status, NEW.batch_status;
        ELSIF OLD.batch_status = 'APPROVAL_VALIDATED' AND NEW.batch_status NOT IN ('EXECUTION_ATTEMPTED', 'REJECTED') THEN
            RAISE EXCEPTION 'Invalid batch lifecycle transition from % to %', OLD.batch_status, NEW.batch_status;
        ELSIF OLD.batch_status = 'EXECUTION_ATTEMPTED' AND NEW.batch_status NOT IN ('COMPLETED', 'COMPLETED_WITH_FAILURES', 'FAILED', 'REJECTED') THEN
            RAISE EXCEPTION 'Invalid batch lifecycle transition from % to %', OLD.batch_status, NEW.batch_status;
        ELSIF OLD.batch_status IN ('COMPLETED', 'COMPLETED_WITH_FAILURES', 'FAILED', 'REJECTED') THEN
            RAISE EXCEPTION 'Terminal batch status % cannot transition to %', OLD.batch_status, NEW.batch_status;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_beb_guard ON backfill_execution_batches;
CREATE TRIGGER trg_beb_guard
    BEFORE UPDATE OR DELETE ON backfill_execution_batches
    FOR EACH ROW EXECUTE FUNCTION fn_backfill_batch_guard();
