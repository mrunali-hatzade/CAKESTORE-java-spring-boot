-- ============================================================
-- V62: Backfill Audit Composite Payment FK (Slice 2C-4.2 M-1)
-- ============================================================
-- The backfill_execution_audit_records table had a simple FK on payment_id → payments(id).
-- This does not prevent an audit record from referencing a payment that belongs
-- to a different shop than the audit record's own shop_id.
-- 
-- Fix: add UNIQUE(id, shop_id) on payments and a composite FK (payment_id, shop_id) → payments(id, shop_id).
-- This ensures the referenced payment is always co-located to the same shop as the audit record.
-- ============================================================

-- Step 1: Add UNIQUE(id, shop_id) on payments to support composite FK references.
-- payments.id is already PRIMARY KEY; this unique constraint adds the shop dimension.
ALTER TABLE payments
    ADD CONSTRAINT uq_payments_id_shop_id UNIQUE (id, shop_id);

-- Step 2: Drop the existing simple FK on payment_id → payments(id).
-- This FK will be superseded by the composite FK below.
ALTER TABLE backfill_execution_audit_records
    DROP CONSTRAINT IF EXISTS backfill_execution_audit_records_payment_id_fkey;

-- Step 3: Add composite FK (payment_id, shop_id) → payments(id, shop_id).
-- ON DELETE RESTRICT prevents removing a payment record that has associated backfill audit rows.
ALTER TABLE backfill_execution_audit_records
    ADD CONSTRAINT fk_bear_payment_shop
        FOREIGN KEY (payment_id, shop_id)
        REFERENCES payments (id, shop_id)
        ON DELETE RESTRICT;
