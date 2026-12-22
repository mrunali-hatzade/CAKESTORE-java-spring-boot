-- Stage 1.1: Settlement Allocation Category Safety & Explicit Fee Attribution
-- Preserves V66 and V67 untouched; never fabricates attribution for mixed/unknown historical records.

-- 1. Settlement allocation category & idempotency
ALTER TABLE sales_settlement_batches
    ADD COLUMN IF NOT EXISTS settlement_category VARCHAR(32);

ALTER TABLE sales_settlement_batches
    ADD CONSTRAINT chk_ssb_settlement_category
        CHECK (settlement_category IS NULL OR settlement_category IN ('AGGREGATOR', 'CARD_ACQUIRER', 'NATIVE_GATEWAY', 'LEGACY_UNSPECIFIED'));

ALTER TABLE sales_settlement_allocations
    ADD COLUMN IF NOT EXISTS settlement_category VARCHAR(32),
    ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(128);

ALTER TABLE sales_settlement_allocations
    ADD CONSTRAINT chk_ssa_settlement_category
        CHECK (settlement_category IS NULL OR settlement_category IN ('AGGREGATOR', 'CARD_ACQUIRER', 'NATIVE_GATEWAY', 'LEGACY_UNSPECIFIED'));

CREATE UNIQUE INDEX IF NOT EXISTS uq_ssa_shop_idem
    ON sales_settlement_allocations (shop_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- 2. Explicit fee attribution on sales_entries
ALTER TABLE sales_entries
    ADD COLUMN IF NOT EXISTS aggregator_platform_fee_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (aggregator_platform_fee_amount >= 0),
    ADD COLUMN IF NOT EXISTS aggregator_gateway_fee_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (aggregator_gateway_fee_amount >= 0),
    ADD COLUMN IF NOT EXISTS card_acquirer_fee_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (card_acquirer_fee_amount >= 0),
    ADD COLUMN IF NOT EXISTS fee_attribution_status VARCHAR(32) NOT NULL DEFAULT 'UNKNOWN_LEGACY'
        CHECK (fee_attribution_status IN ('EXPLICIT', 'UNKNOWN_LEGACY'));

-- Safe non-fabricating backfill for existing rows:
-- Only assign fees when zero-fee OR unambiguously single-category; mixed/unclassified rows remain UNKNOWN_LEGACY.
UPDATE sales_entries
SET fee_attribution_status = 'EXPLICIT'
WHERE platform_fee_amount = 0.00
  AND gateway_fee_amount = 0.00;

UPDATE sales_entries
SET aggregator_platform_fee_amount = platform_fee_amount,
    aggregator_gateway_fee_amount = gateway_fee_amount,
    fee_attribution_status = 'EXPLICIT'
WHERE source_order_id IS NULL
  AND (platform_fee_amount > 0.00 OR gateway_fee_amount > 0.00)
  AND aggregator_collected > 0.00
  AND card_acquirer_collected = 0.00;

UPDATE sales_entries
SET card_acquirer_fee_amount = platform_fee_amount + gateway_fee_amount,
    fee_attribution_status = 'EXPLICIT'
WHERE source_order_id IS NULL
  AND (platform_fee_amount > 0.00 OR gateway_fee_amount > 0.00)
  AND card_acquirer_collected > 0.00
  AND aggregator_collected = 0.00;
