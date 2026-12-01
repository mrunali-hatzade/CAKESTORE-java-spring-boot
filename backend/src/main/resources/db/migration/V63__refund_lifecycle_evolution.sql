-- =========================================================================
-- V63: Refund Lifecycle Domain Evolution (Phase 2.10.9O - Stage O.2)
-- =========================================================================
-- Non-breaking evolution of order_refund_requests:
--   1. Add rejection_reason column for owner rejection justification
--   2. Add rejected_by_user_id FK for actor tracking
--   3. Add gateway_refund_id column for fast Razorpay webhook lookup
--   4. Update chk_orr_status check constraint to include 'REJECTED'
-- =========================================================================

-- 1. Add rejection metadata and gateway reference to order_refund_requests
ALTER TABLE order_refund_requests
    ADD COLUMN IF NOT EXISTS rejection_reason VARCHAR(255),
    ADD COLUMN IF NOT EXISTS rejected_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS gateway_refund_id VARCHAR(100);

-- 2. Index gateway_refund_id on order_refund_requests for fast webhook event routing
CREATE INDEX IF NOT EXISTS idx_orr_gateway_refund_id 
    ON order_refund_requests(gateway_refund_id) 
    WHERE gateway_refund_id IS NOT NULL;

-- 3. Update chk_orr_status to include REJECTED
ALTER TABLE order_refund_requests 
    DROP CONSTRAINT IF EXISTS chk_orr_status;

ALTER TABLE order_refund_requests 
    ADD CONSTRAINT chk_orr_status 
    CHECK (status IN ('REQUESTED', 'APPROVED', 'PROCESSING', 'PARTIALLY_SETTLED', 'SETTLED', 'FAILED', 'CANCELLED', 'REJECTED'));
