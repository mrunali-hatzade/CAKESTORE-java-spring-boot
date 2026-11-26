-- =========================================================================
-- V60: Retail Payment Ledger Foundation (Phase 2.10.8B - Slice 2B)
-- =========================================================================
-- Implements the 5-table retail financial ledger architecture:
--   1. order_payment_intents
--   2. order_payment_transactions (append-only, immutable)
--   3. order_refund_requests (1-to-many partial refund execution)
--   4. order_payment_reconciliations (separated mutable reconciliation state)
--   5. order_price_adjustments (append-only sequential payable chain)
-- Plus optimistic locking (@Version) and financial_status projection on orders.
-- =========================================================================

-- 1. Orders: optimistic version, financial_status projection, composite tenant key
ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS financial_status VARCHAR(35) NOT NULL DEFAULT 'UNCOLLECTED';

DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uq_orders_id_shop_id') THEN
        ALTER TABLE orders ADD CONSTRAINT uq_orders_id_shop_id UNIQUE (id, shop_id);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_orders_total_non_neg') THEN
        ALTER TABLE orders ADD CONSTRAINT chk_orders_total_non_neg CHECK (total_amount >= 0);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_orders_financial_status') THEN
        ALTER TABLE orders ADD CONSTRAINT chk_orders_financial_status CHECK (financial_status IN (
            'UNCOLLECTED', 'PARTIALLY_COLLECTED', 'SETTLED',
            'REFUND_PENDING', 'PARTIALLY_REFUNDED', 'REFUNDED',
            'FINANCIALLY_VOID', 'FINANCIALLY_CLOSED', 'RECONCILIATION_REQUIRED'
        ));
    END IF;
END $$;

-- 2. Mutable Gateway Payment Intents
CREATE TABLE IF NOT EXISTS order_payment_intents (
    id BIGSERIAL PRIMARY KEY,
    intent_reference VARCHAR(64) NOT NULL UNIQUE,
    order_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL,
    amount NUMERIC(12, 2) NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'INR',
    gateway_provider VARCHAR(30) NOT NULL,
    gateway_order_id VARCHAR(100) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'INITIATED',
    failure_message VARCHAR(255),
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_opi_order_shop FOREIGN KEY (order_id, shop_id) REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT uq_opi_id_order_shop UNIQUE (id, order_id, shop_id),
    CONSTRAINT uq_opi_provider_gateway_order UNIQUE (gateway_provider, gateway_order_id),
    CONSTRAINT chk_opi_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_opi_currency CHECK (currency = 'INR'),
    CONSTRAINT chk_opi_status CHECK (status IN ('INITIATED', 'PROCESSING', 'SUCCEEDED', 'FAILED', 'EXPIRED', 'CANCELLED'))
);

-- 3. Immutable Append-Only Retail Financial Ledger
CREATE TABLE IF NOT EXISTS order_payment_transactions (
    id BIGSERIAL PRIMARY KEY,
    transaction_ref VARCHAR(64) NOT NULL UNIQUE,
    order_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL,
    intent_id BIGINT,
    refund_request_id BIGINT,

    amount NUMERIC(12, 2) NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'INR',
    entry_type VARCHAR(30) NOT NULL,
    payment_method VARCHAR(30) NOT NULL,
    collection_purpose VARCHAR(30) NOT NULL DEFAULT 'FULL_OR_BALANCE',

    original_collection_id BIGINT,
    expected_orig_entry_type VARCHAR(30) GENERATED ALWAYS AS (
        CASE WHEN entry_type IN ('REFUND', 'CORRECTION_REVERSAL') THEN 'COLLECTION' ELSE NULL END
    ) STORED,

    gateway_provider VARCHAR(30) NOT NULL,
    gateway_order_id VARCHAR(100),
    gateway_payment_id VARCHAR(100),
    gateway_refund_id VARCHAR(100),
    external_reference VARCHAR(120),
    idempotency_key VARCHAR(120) NOT NULL UNIQUE,

    provenance VARCHAR(40) NOT NULL DEFAULT 'MANUAL_RECORDED',
    recorded_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    effective_at TIMESTAMP WITH TIME ZONE NOT NULL,
    notes VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_opt_order_shop FOREIGN KEY (order_id, shop_id) REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT fk_opt_intent_order_shop FOREIGN KEY (intent_id, order_id, shop_id) REFERENCES order_payment_intents(id, order_id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT uq_opt_target_collection UNIQUE (id, order_id, shop_id, currency, entry_type),
    CONSTRAINT fk_opt_orig_collection FOREIGN KEY (original_collection_id, order_id, shop_id, currency, expected_orig_entry_type)
        REFERENCES order_payment_transactions(id, order_id, shop_id, currency, entry_type) ON DELETE RESTRICT,

    CONSTRAINT chk_opt_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_opt_currency CHECK (currency = 'INR'),
    CONSTRAINT chk_opt_entry_type CHECK (entry_type IN ('COLLECTION', 'REFUND', 'CORRECTION_REVERSAL')),
    CONSTRAINT chk_opt_payment_method CHECK (payment_method IN ('ONLINE_GATEWAY', 'CASH', 'MANUAL_UPI', 'CARD_POS', 'UNKNOWN_LEGACY')),
    CONSTRAINT chk_opt_collection_purpose CHECK (collection_purpose IN ('ADVANCE', 'FULL_OR_BALANCE', 'SPLIT_PART', 'REFUND_DISBURSAL', 'CORRECTION')),
    CONSTRAINT chk_opt_provenance CHECK (provenance IN (
        'VERIFIED_GATEWAY', 'MANUAL_RECORDED', 'LEGACY_VERIFIED_GATEWAY',
        'LEGACY_COD_RECORDED', 'LEGACY_ADVANCE_AMBIGUOUS',
        'LEGACY_UNVERIFIED_STATUS_ONLY', 'LEGACY_PAYMENT_METHOD_UNKNOWN'
    )),
    CONSTRAINT chk_opt_refund_req_type CHECK (refund_request_id IS NULL OR entry_type = 'REFUND'),
    CONSTRAINT chk_opt_linkage CHECK (
        (entry_type IN ('REFUND', 'CORRECTION_REVERSAL') AND original_collection_id IS NOT NULL) OR
        (entry_type = 'COLLECTION' AND original_collection_id IS NULL)
    )
);

-- 4. Refund Obligations & Execution Lifecycle (1-to-Many Partial Execution)
CREATE TABLE IF NOT EXISTS order_refund_requests (
    id BIGSERIAL PRIMARY KEY,
    refund_ref VARCHAR(64) NOT NULL UNIQUE,
    order_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL,
    original_collection_id BIGINT NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'INR',
    expected_orig_entry_type VARCHAR(30) GENERATED ALWAYS AS ('COLLECTION') STORED,
    requested_amount NUMERIC(12, 2) NOT NULL,
    refund_method VARCHAR(30) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'APPROVED',
    reason VARCHAR(255) NOT NULL,
    failure_message VARCHAR(255),
    approved_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    idempotency_key VARCHAR(120) NOT NULL UNIQUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_orr_order_shop FOREIGN KEY (order_id, shop_id) REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT fk_orr_orig_collection FOREIGN KEY (original_collection_id, order_id, shop_id, currency, expected_orig_entry_type)
        REFERENCES order_payment_transactions(id, order_id, shop_id, currency, entry_type) ON DELETE RESTRICT,
    CONSTRAINT uq_orr_composite UNIQUE (id, order_id, shop_id, currency, original_collection_id),
    CONSTRAINT chk_orr_amount_positive CHECK (requested_amount > 0),
    CONSTRAINT chk_orr_currency CHECK (currency = 'INR'),
    CONSTRAINT chk_orr_method CHECK (refund_method IN ('GATEWAY_REFUND', 'CASH', 'MANUAL_UPI')),
    CONSTRAINT chk_orr_status CHECK (status IN ('REQUESTED', 'APPROVED', 'PROCESSING', 'PARTIALLY_SETTLED', 'SETTLED', 'FAILED', 'CANCELLED'))
);

DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_opt_refund_request') THEN
        ALTER TABLE order_payment_transactions
            ADD CONSTRAINT fk_opt_refund_request
            FOREIGN KEY (refund_request_id, order_id, shop_id, currency, original_collection_id)
            REFERENCES order_refund_requests(id, order_id, shop_id, currency, original_collection_id)
            ON DELETE RESTRICT;
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uq_opt_intent_collection
    ON order_payment_transactions (intent_id)
    WHERE intent_id IS NOT NULL AND entry_type = 'COLLECTION';

CREATE UNIQUE INDEX IF NOT EXISTS uq_opt_provider_payment
    ON order_payment_transactions (gateway_provider, gateway_payment_id)
    WHERE gateway_payment_id IS NOT NULL AND entry_type = 'COLLECTION';

CREATE UNIQUE INDEX IF NOT EXISTS uq_opt_provider_refund
    ON order_payment_transactions (gateway_provider, gateway_refund_id)
    WHERE gateway_refund_id IS NOT NULL AND entry_type = 'REFUND';

-- 5. Separated Mutable Reconciliation State
CREATE TABLE IF NOT EXISTS order_payment_reconciliations (
    id BIGSERIAL PRIMARY KEY,
    transaction_id BIGINT NOT NULL UNIQUE REFERENCES order_payment_transactions(id) ON DELETE RESTRICT,
    order_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL,
    status VARCHAR(30) NOT NULL,
    discrepancy_reason VARCHAR(255),
    resolved_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    resolved_at TIMESTAMP WITH TIME ZONE,
    resolution_notes VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_opr_order_shop FOREIGN KEY (order_id, shop_id) REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT chk_opr_status CHECK (status IN ('MATCHED', 'PENDING_VERIFICATION', 'DISCREPANCY', 'UNVERIFIED_LEGACY', 'RESOLVED'))
);

-- 6. Sequential Commercial Order Price Adjustments (Immutable)
CREATE TABLE IF NOT EXISTS order_price_adjustments (
    id BIGSERIAL PRIMARY KEY,
    order_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL,
    sequence_no INTEGER NOT NULL,
    adjustment_type VARCHAR(35) NOT NULL,
    previous_payable NUMERIC(12, 2) NOT NULL,
    adjusted_payable NUMERIC(12, 2) NOT NULL,
    net_change NUMERIC(12, 2) NOT NULL,
    reason VARCHAR(255) NOT NULL,
    approved_by_user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_opa_order_shop FOREIGN KEY (order_id, shop_id) REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT uq_opa_order_seq UNIQUE (order_id, sequence_no),
    CONSTRAINT chk_opa_seq_positive CHECK (sequence_no > 0),
    CONSTRAINT chk_opa_type CHECK (adjustment_type IN ('ADDON_ADDED', 'ITEM_MODIFIED', 'DELIVERY_UPDATED', 'DISCOUNT_APPLIED', 'CANCELLATION_SETTLEMENT')),
    CONSTRAINT chk_opa_prev_non_neg CHECK (previous_payable >= 0),
    CONSTRAINT chk_opa_adjusted_non_neg CHECK (adjusted_payable >= 0),
    CONSTRAINT chk_opa_net_change CHECK (net_change = adjusted_payable - previous_payable)
);

-- Indexes
CREATE INDEX IF NOT EXISTS idx_opt_order_entry ON order_payment_transactions(order_id, entry_type);
CREATE INDEX IF NOT EXISTS idx_opt_shop_effective ON order_payment_transactions(shop_id, effective_at);
CREATE INDEX IF NOT EXISTS idx_opt_orig_coll ON order_payment_transactions(original_collection_id) WHERE original_collection_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_opt_refund_req ON order_payment_transactions(refund_request_id) WHERE refund_request_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_opr_shop_status ON order_payment_reconciliations(shop_id, status);
CREATE INDEX IF NOT EXISTS idx_opi_order_status ON order_payment_intents(order_id, status);
CREATE INDEX IF NOT EXISTS idx_orr_order_status ON order_refund_requests(order_id, status);

-- =========================================================================
-- 7. PostgreSQL Immutability & Financial Invariant Triggers
-- =========================================================================

-- 7A. Prevent UPDATE or DELETE on immutable ledger tables
CREATE OR REPLACE FUNCTION fn_ledger_immutable()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'Financial ledger rows in % are immutable and cannot be modified or deleted', TG_TABLE_NAME;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_opt_immutable ON order_payment_transactions;
CREATE TRIGGER trg_opt_immutable
    BEFORE UPDATE OR DELETE ON order_payment_transactions
    FOR EACH ROW EXECUTE FUNCTION fn_ledger_immutable();

DROP TRIGGER IF EXISTS trg_opa_immutable ON order_price_adjustments;
CREATE TRIGGER trg_opa_immutable
    BEFORE UPDATE OR DELETE ON order_price_adjustments
    FOR EACH ROW EXECUTE FUNCTION fn_ledger_immutable();

-- 7B. Enforce collection capacity (no double counting) on REFUND / CORRECTION_REVERSAL insert
CREATE OR REPLACE FUNCTION fn_enforce_collection_capacity()
RETURNS TRIGGER AS $$
DECLARE
    v_orig_amount NUMERIC(12, 2);
    v_settled_used NUMERIC(12, 2);
    v_other_reserved NUMERIC(12, 2);
    v_req_amount NUMERIC(12, 2);
    v_req_settled NUMERIC(12, 2);
    v_new_req_rem NUMERIC(12, 2) := 0;
BEGIN
    IF NEW.entry_type NOT IN ('REFUND', 'CORRECTION_REVERSAL') THEN
        RETURN NEW;
    END IF;

    -- Lock original collection row (follows canonical lock order: orders -> collection -> refund_request)
    SELECT amount INTO v_orig_amount
    FROM order_payment_transactions
    WHERE id = NEW.original_collection_id
    FOR UPDATE;

    IF v_orig_amount IS NULL THEN
        RAISE EXCEPTION 'Original collection % not found', NEW.original_collection_id;
    END IF;

    -- Sum already settled refunds and correction reversals against this collection
    SELECT COALESCE(SUM(amount), 0) INTO v_settled_used
    FROM order_payment_transactions
    WHERE original_collection_id = NEW.original_collection_id
      AND entry_type IN ('REFUND', 'CORRECTION_REVERSAL');

    -- Sum remaining unexecuted reservations from OTHER active refund requests
    SELECT COALESCE(SUM(GREATEST(0, r.requested_amount - COALESCE((
        SELECT SUM(tx.amount) FROM order_payment_transactions tx WHERE tx.refund_request_id = r.id
    ), 0))), 0) INTO v_other_reserved
    FROM order_refund_requests r
    WHERE r.original_collection_id = NEW.original_collection_id
      AND r.status IN ('APPROVED', 'PROCESSING', 'PARTIALLY_SETTLED')
      AND (NEW.refund_request_id IS NULL OR r.id <> NEW.refund_request_id);

    -- If linked to a refund request, lock it, verify request cap, and compute its remaining reservation after NEW
    IF NEW.refund_request_id IS NOT NULL THEN
        SELECT requested_amount INTO v_req_amount
        FROM order_refund_requests
        WHERE id = NEW.refund_request_id
        FOR UPDATE;

        SELECT COALESCE(SUM(amount), 0) INTO v_req_settled
        FROM order_payment_transactions
        WHERE refund_request_id = NEW.refund_request_id;

        IF (v_req_settled + NEW.amount) > v_req_amount THEN
            RAISE EXCEPTION 'Refund execution % exceeds approved refund request % amount (%)',
                (v_req_settled + NEW.amount), NEW.refund_request_id, v_req_amount;
        END IF;

        v_new_req_rem := GREATEST(0, v_req_amount - (v_req_settled + NEW.amount));
    END IF;

    IF (v_settled_used + NEW.amount + v_other_reserved + v_new_req_rem) > v_orig_amount THEN
        RAISE EXCEPTION 'Consumed capacity (%) exceeds original collection % amount (%)',
            (v_settled_used + NEW.amount + v_other_reserved + v_new_req_rem), NEW.original_collection_id, v_orig_amount;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_opt_capacity ON order_payment_transactions;
CREATE TRIGGER trg_opt_capacity
    BEFORE INSERT ON order_payment_transactions
    FOR EACH ROW EXECUTE FUNCTION fn_enforce_collection_capacity();

-- 7C. Enforce collection capacity when approving/updating refund requests
CREATE OR REPLACE FUNCTION fn_enforce_refund_request_capacity()
RETURNS TRIGGER AS $$
DECLARE
    v_orig_amount NUMERIC(12, 2);
    v_settled_used NUMERIC(12, 2);
    v_other_reserved NUMERIC(12, 2);
    v_self_settled NUMERIC(12, 2) := 0;
BEGIN
    IF NEW.status NOT IN ('APPROVED', 'PROCESSING', 'PARTIALLY_SETTLED') THEN
        RETURN NEW;
    END IF;

    SELECT amount INTO v_orig_amount
    FROM order_payment_transactions
    WHERE id = NEW.original_collection_id
    FOR UPDATE;

    IF v_orig_amount IS NULL THEN
        RAISE EXCEPTION 'Original collection % not found', NEW.original_collection_id;
    END IF;

    SELECT COALESCE(SUM(amount), 0) INTO v_settled_used
    FROM order_payment_transactions
    WHERE original_collection_id = NEW.original_collection_id
      AND entry_type IN ('REFUND', 'CORRECTION_REVERSAL');

    SELECT COALESCE(SUM(GREATEST(0, r.requested_amount - COALESCE((
        SELECT SUM(tx.amount) FROM order_payment_transactions tx WHERE tx.refund_request_id = r.id
    ), 0))), 0) INTO v_other_reserved
    FROM order_refund_requests r
    WHERE r.original_collection_id = NEW.original_collection_id
      AND r.status IN ('APPROVED', 'PROCESSING', 'PARTIALLY_SETTLED')
      AND (TG_OP = 'INSERT' OR r.id <> NEW.id);

    IF TG_OP = 'UPDATE' THEN
        SELECT COALESCE(SUM(amount), 0) INTO v_self_settled
        FROM order_payment_transactions
        WHERE refund_request_id = NEW.id;
    END IF;

    IF (v_settled_used + v_other_reserved + GREATEST(0, NEW.requested_amount - v_self_settled)) > v_orig_amount THEN
        RAISE EXCEPTION 'Refund request reservation exceeds original collection % capacity (%)',
            NEW.original_collection_id, v_orig_amount;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_orr_capacity ON order_refund_requests;
CREATE TRIGGER trg_orr_capacity
    BEFORE INSERT OR UPDATE OF requested_amount, status ON order_refund_requests
    FOR EACH ROW EXECUTE FUNCTION fn_enforce_refund_request_capacity();

-- 7D. Enforce sequential order price adjustment chain
CREATE OR REPLACE FUNCTION fn_enforce_price_adjustment_chain()
RETURNS TRIGGER AS $$
DECLARE
    v_current_total NUMERIC(12, 2);
    v_next_seq INTEGER;
BEGIN
    SELECT total_amount INTO v_current_total
    FROM orders
    WHERE id = NEW.order_id
    FOR UPDATE;

    IF NEW.previous_payable <> v_current_total THEN
        RAISE EXCEPTION 'Price adjustment previous_payable (%) does not match current order total (%) for order %',
            NEW.previous_payable, v_current_total, NEW.order_id;
    END IF;

    SELECT COALESCE(MAX(sequence_no), 0) + 1 INTO v_next_seq
    FROM order_price_adjustments
    WHERE order_id = NEW.order_id;

    IF NEW.sequence_no <> v_next_seq THEN
        RAISE EXCEPTION 'Price adjustment sequence_no (%) must equal next expected sequence (%) for order %',
            NEW.sequence_no, v_next_seq, NEW.order_id;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_opa_chain ON order_price_adjustments;
CREATE TRIGGER trg_opa_chain
    BEFORE INSERT ON order_price_adjustments
    FOR EACH ROW EXECUTE FUNCTION fn_enforce_price_adjustment_chain();
