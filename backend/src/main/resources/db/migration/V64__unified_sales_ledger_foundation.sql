-- M1.1: Unified Sales Ledger Foundation
-- Tables: sales_entries, sales_ledger_adjustments, sales_settlement_batches, sales_settlement_allocations

CREATE TABLE IF NOT EXISTS sales_entries (
    id BIGSERIAL PRIMARY KEY,
    shop_id BIGINT NOT NULL REFERENCES shops(id),
    source_channel VARCHAR(32) NOT NULL,
    source_order_id BIGINT NULL REFERENCES orders(id),
    external_reference VARCHAR(128) NULL,
    idempotency_key VARCHAR(128) NULL,
    sale_date TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    status VARCHAR(32) NOT NULL DEFAULT 'RECORDED',
    gross_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (gross_amount >= 0),
    discount_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (discount_amount >= 0),
    tax_amount NUMERIC(12, 2) NULL CHECK (tax_amount IS NULL OR tax_amount >= 0),
    delivery_charge NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (delivery_charge >= 0),
    refund_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (refund_amount >= 0),
    platform_fee_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (platform_fee_amount >= 0),
    gateway_fee_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (gateway_fee_amount >= 0),
    net_revenue NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    collected_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (collected_amount >= 0),
    expected_settlement_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    actual_settlement_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (actual_settlement_amount >= 0),
    currency VARCHAR(10) NOT NULL DEFAULT 'INR',
    import_batch_id BIGINT NULL,
    created_by_user_id BIGINT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_sales_entries_shop_order
    ON sales_entries (shop_id, source_order_id)
    WHERE source_order_id IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uq_sales_entries_shop_channel_extref
    ON sales_entries (shop_id, source_channel, external_reference)
    WHERE external_reference IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uq_sales_entries_shop_idempotency
    ON sales_entries (shop_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_sales_entries_shop_date
    ON sales_entries (shop_id, sale_date DESC);

CREATE INDEX IF NOT EXISTS idx_sales_entries_shop_channel_date
    ON sales_entries (shop_id, source_channel, sale_date DESC);

CREATE TABLE IF NOT EXISTS sales_ledger_adjustments (
    id BIGSERIAL PRIMARY KEY,
    shop_id BIGINT NOT NULL REFERENCES shops(id),
    sales_entry_id BIGINT NOT NULL REFERENCES sales_entries(id),
    adjustment_type VARCHAR(32) NOT NULL,
    amount NUMERIC(12, 2) NOT NULL CHECK (amount >= 0),
    source_transaction_id BIGINT NULL REFERENCES order_payment_transactions(id),
    reason VARCHAR(500) NULL,
    idempotency_key VARCHAR(128) NULL,
    recorded_by_user_id BIGINT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_sales_adjustments_shop_idempotency
    ON sales_ledger_adjustments (shop_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_sales_adjustments_entry
    ON sales_ledger_adjustments (sales_entry_id, created_at ASC);

CREATE TABLE IF NOT EXISTS sales_settlement_batches (
    id BIGSERIAL PRIMARY KEY,
    shop_id BIGINT NOT NULL REFERENCES shops(id),
    source_channel VARCHAR(32) NOT NULL,
    payout_reference VARCHAR(128) NULL,
    payout_date TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    gross_payout_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (gross_payout_amount >= 0),
    platform_fee_deducted NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (platform_fee_deducted >= 0),
    gateway_fee_deducted NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (gateway_fee_deducted >= 0),
    net_payout_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (net_payout_amount >= 0),
    discrepancy_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    reconciliation_status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    notes VARCHAR(500) NULL,
    created_by_user_id BIGINT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_settlement_batches_shop_channel_ref
    ON sales_settlement_batches (shop_id, source_channel, payout_reference)
    WHERE payout_reference IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_settlement_batches_shop_date
    ON sales_settlement_batches (shop_id, payout_date DESC);

CREATE TABLE IF NOT EXISTS sales_settlement_allocations (
    id BIGSERIAL PRIMARY KEY,
    shop_id BIGINT NOT NULL REFERENCES shops(id),
    settlement_batch_id BIGINT NOT NULL REFERENCES sales_settlement_batches(id),
    sales_entry_id BIGINT NOT NULL REFERENCES sales_entries(id),
    allocated_amount NUMERIC(12, 2) NOT NULL CHECK (allocated_amount > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_settlement_allocation_batch_entry UNIQUE (settlement_batch_id, sales_entry_id)
);

CREATE INDEX IF NOT EXISTS idx_settlement_allocations_entry
    ON sales_settlement_allocations (sales_entry_id);
