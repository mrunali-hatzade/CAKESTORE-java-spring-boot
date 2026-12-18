-- M2.1 Manual POS: Database and Domain Foundation
-- Extends Unified Sales Ledger (V64) with POS metadata, historical item snapshots, and auditable collection events.

ALTER TABLE sales_entries
    ADD COLUMN IF NOT EXISTS customer_name VARCHAR(120),
    ADD COLUMN IF NOT EXISTS customer_phone VARCHAR(32),
    ADD COLUMN IF NOT EXISTS entry_mode VARCHAR(32);

ALTER TABLE sales_entries
    DROP CONSTRAINT IF EXISTS chk_sales_entries_entry_mode;
ALTER TABLE sales_entries
    ADD CONSTRAINT chk_sales_entries_entry_mode
        CHECK (entry_mode IS NULL OR entry_mode IN ('QUICK_TOTAL', 'ITEM_WISE'));

CREATE TABLE IF NOT EXISTS sales_entry_items (
    id BIGSERIAL PRIMARY KEY,
    sales_entry_id BIGINT NOT NULL REFERENCES sales_entries(id) ON DELETE CASCADE,
    shop_id BIGINT NOT NULL REFERENCES shops(id),
    product_id BIGINT,
    variant_id BIGINT,
    product_name_snapshot VARCHAR(255) NOT NULL,
    variant_name_snapshot VARCHAR(255),
    addons_snapshot TEXT,
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    unit_price NUMERIC(12, 2) NOT NULL CHECK (unit_price >= 0),
    discount_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (discount_amount >= 0),
    line_total NUMERIC(12, 2) NOT NULL CHECK (line_total >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_sales_entry_items_entry
    ON sales_entry_items(sales_entry_id);
CREATE INDEX IF NOT EXISTS idx_sales_entry_items_shop
    ON sales_entry_items(shop_id);

CREATE TABLE IF NOT EXISTS sales_entry_collections (
    id BIGSERIAL PRIMARY KEY,
    shop_id BIGINT NOT NULL REFERENCES shops(id),
    sales_entry_id BIGINT NOT NULL REFERENCES sales_entries(id) ON DELETE CASCADE,
    payment_method VARCHAR(32) NOT NULL CHECK (payment_method IN ('CASH', 'UPI', 'CARD', 'OTHER')),
    amount NUMERIC(12, 2) NOT NULL CHECK (amount > 0),
    payment_reference VARCHAR(128),
    collected_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    recorded_by_user_id BIGINT REFERENCES users(id),
    idempotency_key VARCHAR(128),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_sales_entry_collections_entry
    ON sales_entry_collections(sales_entry_id);
CREATE INDEX IF NOT EXISTS idx_sales_entry_collections_shop_collected
    ON sales_entry_collections(shop_id, collected_at DESC);

CREATE UNIQUE INDEX IF NOT EXISTS uq_sales_entry_collections_shop_idem
    ON sales_entry_collections(shop_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;
