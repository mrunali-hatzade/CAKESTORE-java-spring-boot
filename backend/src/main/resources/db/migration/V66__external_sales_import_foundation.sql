-- M5.4: V66 External Sales Imports, Collection Source Separation, Refund Attribution & External Order Fulfillment Foundation

-- 1. Create sales_import_batches
CREATE TABLE IF NOT EXISTS sales_import_batches (
    id BIGSERIAL PRIMARY KEY,
    shop_id BIGINT NOT NULL REFERENCES shops(id),
    source_channel VARCHAR(32) NOT NULL
        CHECK (source_channel IN ('ZOMATO', 'SWIGGY', 'WHATSAPP', 'PHONE', 'WALK_IN', 'OTHER')),
    import_type VARCHAR(24) NOT NULL DEFAULT 'SALES'
        CHECK (import_type IN ('SALES', 'REFUNDS')),
    file_name VARCHAR(255) NOT NULL,
    file_sha256 VARCHAR(64) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PREVIEW'
        CHECK (status IN ('PREVIEW', 'CONFIRMING', 'COMPLETED', 'PARTIAL_SUCCESS', 'FAILED', 'EXPIRED')),
    total_rows INTEGER NOT NULL DEFAULT 0 CHECK (total_rows >= 0),
    preview_valid_rows INTEGER NOT NULL DEFAULT 0 CHECK (preview_valid_rows >= 0),
    preview_duplicate_rows INTEGER NOT NULL DEFAULT 0 CHECK (preview_duplicate_rows >= 0),
    preview_invalid_rows INTEGER NOT NULL DEFAULT 0 CHECK (preview_invalid_rows >= 0),
    imported_rows INTEGER NOT NULL DEFAULT 0 CHECK (imported_rows >= 0),
    skipped_rows INTEGER NOT NULL DEFAULT 0 CHECK (skipped_rows >= 0),
    failed_rows INTEGER NOT NULL DEFAULT 0 CHECK (failed_rows >= 0),
    idempotency_key VARCHAR(128),
    processing_token VARCHAR(64),
    lease_expires_at TIMESTAMPTZ,
    created_by_user_id BIGINT NOT NULL REFERENCES users(id),
    confirmed_at TIMESTAMPTZ,
    expires_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_sales_import_batches_id_shop_id UNIQUE (id, shop_id),
    CONSTRAINT chk_sib_preview_sum CHECK (preview_valid_rows + preview_duplicate_rows + preview_invalid_rows = total_rows),
    CONSTRAINT chk_sib_outcome_bound CHECK (imported_rows + skipped_rows + failed_rows <= total_rows),
    CONSTRAINT chk_sib_final_sum CHECK (status NOT IN ('COMPLETED', 'PARTIAL_SUCCESS') OR (imported_rows + skipped_rows + failed_rows = total_rows)),
    CONSTRAINT chk_sib_partial_has_imports CHECK (status <> 'PARTIAL_SUCCESS' OR imported_rows > 0),
    CONSTRAINT chk_sib_failed_no_imports CHECK (status <> 'FAILED' OR imported_rows = 0)
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_sales_import_batches_shop_idem
    ON sales_import_batches (shop_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_sales_import_batches_shop_created
    ON sales_import_batches (shop_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_sales_import_batches_expiry
    ON sales_import_batches (status, expires_at)
    WHERE expires_at IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_sib_confirming_lease
    ON sales_import_batches (status, lease_expires_at)
    WHERE status = 'CONFIRMING';

-- 2. Extend sales_entries
ALTER TABLE sales_entries
    ADD COLUMN IF NOT EXISTS imported_at TIMESTAMPTZ;

ALTER TABLE sales_entries
    ADD CONSTRAINT uq_sales_entries_id_shop_id UNIQUE (id, shop_id);

ALTER TABLE sales_entries
    ADD CONSTRAINT fk_sales_entries_import_batch_shop
        FOREIGN KEY (import_batch_id, shop_id)
        REFERENCES sales_import_batches (id, shop_id)
        ON DELETE RESTRICT;

ALTER TABLE sales_entries
    ADD CONSTRAINT chk_sales_entries_source_channel
        CHECK (source_channel IN (
            'CAKESTORE_ONLINE',
            'CAKESTORE_COD',
            'ZOMATO',
            'SWIGGY',
            'WHATSAPP',
            'PHONE',
            'WALK_IN',
            'OTHER'
        ));

CREATE INDEX IF NOT EXISTS idx_sales_entries_import_batch
    ON sales_entries (import_batch_id)
    WHERE import_batch_id IS NOT NULL;

-- 3. Extend sales_entry_collections with non-fabricating historical backfill
ALTER TABLE sales_entry_collections
    ADD COLUMN IF NOT EXISTS collection_source VARCHAR(32),
    ADD COLUMN IF NOT EXISTS settlement_provider VARCHAR(32);

UPDATE sales_entry_collections c
SET collection_source = CASE
    WHEN se.source_channel IN ('WALK_IN', 'WHATSAPP', 'PHONE') AND c.payment_method IN ('CASH', 'UPI') THEN 'BAKERY_DIRECT'
    WHEN se.source_channel = 'CAKESTORE_ONLINE' THEN 'ONLINE_GATEWAY'
    ELSE 'UNKNOWN_LEGACY'
END
FROM sales_entries se
WHERE c.sales_entry_id = se.id
  AND c.collection_source IS NULL;

ALTER TABLE sales_entry_collections
    ALTER COLUMN collection_source SET NOT NULL;

ALTER TABLE sales_entry_collections
    ADD CONSTRAINT chk_sec_collection_source
        CHECK (collection_source IN (
            'BAKERY_DIRECT',
            'ZOMATO',
            'SWIGGY',
            'ONLINE_GATEWAY',
            'AGGREGATOR',
            'OTHER_AGGREGATOR',
            'UNKNOWN_LEGACY'
        ));

ALTER TABLE sales_entry_collections
    ADD CONSTRAINT fk_sec_entry_shop
        FOREIGN KEY (sales_entry_id, shop_id)
        REFERENCES sales_entries (id, shop_id)
        ON DELETE CASCADE;

-- 4. Extend sales_ledger_adjustments
ALTER TABLE sales_ledger_adjustments
    ADD COLUMN IF NOT EXISTS refund_responsibility VARCHAR(32),
    ADD COLUMN IF NOT EXISTS issued_by VARCHAR(64),
    ADD COLUMN IF NOT EXISTS refund_payment_method VARCHAR(32),
    ADD COLUMN IF NOT EXISTS refunded_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS external_refund_reference VARCHAR(128),
    ADD COLUMN IF NOT EXISTS is_goodwill_override BOOLEAN NOT NULL DEFAULT FALSE;

-- Backfill pre-existing V64/V65 REFUND rows without fabricating unknown historical metadata or refunded_at
UPDATE sales_ledger_adjustments
SET refund_responsibility = COALESCE(refund_responsibility, 'LEGACY_UNKNOWN'),
    issued_by = COALESCE(issued_by, 'LEGACY_UNKNOWN'),
    refund_payment_method = COALESCE(refund_payment_method, 'LEGACY_UNKNOWN')
WHERE adjustment_type = 'REFUND'
  AND (
      refund_responsibility IS NULL
      OR issued_by IS NULL
      OR refund_payment_method IS NULL
  );

ALTER TABLE sales_ledger_adjustments
    ADD CONSTRAINT uq_sales_adjustments_id_shop_id UNIQUE (id, shop_id);

ALTER TABLE sales_ledger_adjustments
    ADD CONSTRAINT chk_sla_refund_resp
        CHECK (refund_responsibility IS NULL OR refund_responsibility IN ('BAKERY_DIRECT', 'LEGACY_UNKNOWN'));

ALTER TABLE sales_ledger_adjustments
    ADD CONSTRAINT chk_sla_issued_by
        CHECK (issued_by IS NULL OR issued_by IN ('OWNER', 'LEGACY_UNKNOWN'));

ALTER TABLE sales_ledger_adjustments
    ADD CONSTRAINT chk_sla_refund_method
        CHECK (refund_payment_method IS NULL OR refund_payment_method IN ('CASH', 'UPI', 'CARD', 'OTHER', 'LEGACY_UNKNOWN'));

-- Enforced on all new INSERT/UPDATE rows (NOT VALID preserves pre-existing LEGACY_UNKNOWN + NULL refunded_at rows)
ALTER TABLE sales_ledger_adjustments
    ADD CONSTRAINT chk_sla_refund_required_metadata
        CHECK (
            adjustment_type <> 'REFUND'
            OR (
                refund_responsibility IS NOT NULL
                AND refund_responsibility = 'BAKERY_DIRECT'
                AND issued_by IS NOT NULL
                AND issued_by = 'OWNER'
                AND refund_payment_method IS NOT NULL
                AND refund_payment_method IN ('CASH', 'UPI', 'CARD', 'OTHER')
                AND refunded_at IS NOT NULL
            )
        ) NOT VALID;

ALTER TABLE sales_ledger_adjustments
    ADD CONSTRAINT chk_sla_goodwill_override_reason
        CHECK (
            is_goodwill_override = FALSE
            OR (reason IS NOT NULL AND length(btrim(reason)) > 0)
        );

ALTER TABLE sales_ledger_adjustments
    ADD CONSTRAINT fk_sla_entry_shop
        FOREIGN KEY (sales_entry_id, shop_id)
        REFERENCES sales_entries (id, shop_id)
        ON DELETE RESTRICT;

CREATE UNIQUE INDEX IF NOT EXISTS uq_sales_adj_shop_ext_refund
    ON sales_ledger_adjustments (shop_id, external_refund_reference)
    WHERE external_refund_reference IS NOT NULL;

-- 5. Create sales_import_rows
CREATE TABLE IF NOT EXISTS sales_import_rows (
    id BIGSERIAL PRIMARY KEY,
    batch_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL REFERENCES shops(id),
    row_number INTEGER NOT NULL CHECK (row_number > 0),
    external_reference VARCHAR(128),
    validation_status VARCHAR(32) NOT NULL
        CHECK (validation_status IN (
            'VALID',
            'DUPLICATE_IN_FILE',
            'DUPLICATE_EXISTING',
            'INVALID',
            'IMPORTED',
            'SKIPPED',
            'FAILED'
        )),
    error_message VARCHAR(500),
    parsed_payload_json TEXT,
    sales_entry_id BIGINT,
    adjustment_id BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_sir_batch_row UNIQUE (batch_id, row_number),
    CONSTRAINT chk_sir_exclusive_financial_link
        CHECK (NOT (sales_entry_id IS NOT NULL AND adjustment_id IS NOT NULL)),
    CONSTRAINT chk_sir_status_linkage
        CHECK (
            (validation_status = 'IMPORTED' AND (sales_entry_id IS NOT NULL) <> (adjustment_id IS NOT NULL))
            OR
            (validation_status <> 'IMPORTED' AND sales_entry_id IS NULL AND adjustment_id IS NULL)
        ),
    CONSTRAINT fk_sir_batch_shop
        FOREIGN KEY (batch_id, shop_id)
        REFERENCES sales_import_batches (id, shop_id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_sir_entry_shop
        FOREIGN KEY (sales_entry_id, shop_id)
        REFERENCES sales_entries (id, shop_id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_sir_adj_shop
        FOREIGN KEY (adjustment_id, shop_id)
        REFERENCES sales_ledger_adjustments (id, shop_id)
        ON DELETE RESTRICT
);

CREATE INDEX IF NOT EXISTS idx_sales_import_rows_batch_status
    ON sales_import_rows (batch_id, validation_status, row_number);

-- 6. Create external_order_fulfillments
CREATE TABLE IF NOT EXISTS external_order_fulfillments (
    id BIGSERIAL PRIMARY KEY,
    shop_id BIGINT NOT NULL REFERENCES shops(id),
    sales_entry_id BIGINT NOT NULL UNIQUE,
    prep_status VARCHAR(24) NOT NULL DEFAULT 'NEW'
        CHECK (prep_status IN ('NEW', 'ACCEPTED', 'PREPARING', 'READY', 'COMPLETED', 'CANCELLED')),
    external_platform_status VARCHAR(64),
    fulfillment_type VARCHAR(32),
    notes VARCHAR(500),
    accepted_at TIMESTAMPTZ,
    preparing_at TIMESTAMPTZ,
    ready_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    cancelled_at TIMESTAMPTZ,
    updated_by_user_id BIGINT REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_eof_entry_shop
        FOREIGN KEY (sales_entry_id, shop_id)
        REFERENCES sales_entries (id, shop_id)
        ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_ext_fulfillment_shop_status
    ON external_order_fulfillments (shop_id, prep_status, created_at DESC);
