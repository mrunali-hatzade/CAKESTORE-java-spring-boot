-- Stage 1: Financial Reconciliation Separation (Aggregator vs Bakery-Direct vs Card-Acquirer)
-- Preserves V66 historical rows without fabricating UNKNOWN_LEGACY classifications.

-- 1. Add separated collection & expected settlement projection columns to sales_entries
ALTER TABLE sales_entries
    ADD COLUMN IF NOT EXISTS bakery_direct_collected NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (bakery_direct_collected >= 0),
    ADD COLUMN IF NOT EXISTS aggregator_collected NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (aggregator_collected >= 0),
    ADD COLUMN IF NOT EXISTS card_acquirer_collected NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (card_acquirer_collected >= 0),
    ADD COLUMN IF NOT EXISTS expected_aggregator_settlement NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (expected_aggregator_settlement >= 0),
    ADD COLUMN IF NOT EXISTS expected_card_acquirer_settlement NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (expected_card_acquirer_settlement >= 0);

-- 2. Safely backfill existing external/manual sales_entries (source_order_id IS NULL) from explicit collection_source values
UPDATE sales_entries se
SET bakery_direct_collected = COALESCE(agg.bakery_direct, 0.00),
    aggregator_collected = COALESCE(agg.aggregator, 0.00),
    card_acquirer_collected = COALESCE(agg.card_acquirer, 0.00),
    expected_aggregator_settlement = CASE
        WHEN se.status IN ('CANCELLED', 'VOIDED') THEN 0.00
        WHEN COALESCE(agg.aggregator, 0.00) > 0 THEN GREATEST(0.00, COALESCE(agg.aggregator, 0.00) - se.platform_fee_amount - se.gateway_fee_amount)
        ELSE 0.00
    END,
    expected_card_acquirer_settlement = CASE
        WHEN se.status IN ('CANCELLED', 'VOIDED') THEN 0.00
        WHEN COALESCE(agg.aggregator, 0.00) = 0 AND COALESCE(agg.card_acquirer, 0.00) > 0 THEN GREATEST(0.00, COALESCE(agg.card_acquirer, 0.00) - se.platform_fee_amount - se.gateway_fee_amount)
        ELSE COALESCE(agg.card_acquirer, 0.00)
    END
FROM (
    SELECT
        c.sales_entry_id,
        SUM(CASE WHEN c.collection_source = 'BAKERY_DIRECT' THEN c.amount ELSE 0.00 END) AS bakery_direct,
        SUM(CASE WHEN c.collection_source IN ('ZOMATO', 'SWIGGY', 'ONLINE_GATEWAY', 'AGGREGATOR', 'OTHER_AGGREGATOR') THEN c.amount ELSE 0.00 END) AS aggregator,
        SUM(CASE WHEN c.collection_source = 'BAKERY_DIRECT' AND UPPER(c.payment_method) IN ('CARD', 'CARD_POS', 'ONLINE_GATEWAY') THEN c.amount ELSE 0.00 END) AS card_acquirer
    FROM sales_entry_collections c
    GROUP BY c.sales_entry_id
) agg
WHERE se.id = agg.sales_entry_id
  AND se.source_order_id IS NULL;

-- 3. Extend sales_ledger_adjustments with unambiguous settlement category & provider for SETTLEMENT_DEDUCTION / SETTLEMENT_RECOVERY
ALTER TABLE sales_ledger_adjustments
    ADD COLUMN IF NOT EXISTS settlement_category VARCHAR(32),
    ADD COLUMN IF NOT EXISTS settlement_provider VARCHAR(32);

ALTER TABLE sales_ledger_adjustments
    ADD CONSTRAINT chk_sla_settlement_category
        CHECK (settlement_category IS NULL OR settlement_category IN ('AGGREGATOR', 'CARD_ACQUIRER'));

ALTER TABLE sales_ledger_adjustments
    ADD CONSTRAINT chk_sla_settlement_adj_metadata
        CHECK (
            adjustment_type NOT IN ('SETTLEMENT_DEDUCTION', 'SETTLEMENT_RECOVERY')
            OR (
                settlement_category IS NOT NULL
                AND settlement_provider IS NOT NULL
                AND length(btrim(settlement_provider)) > 0
                AND reason IS NOT NULL
                AND length(btrim(reason)) > 0
            )
        );
