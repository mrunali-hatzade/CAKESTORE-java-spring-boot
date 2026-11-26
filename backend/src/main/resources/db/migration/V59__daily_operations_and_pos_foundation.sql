-- V59__daily_operations_and_pos_foundation.sql
-- Description: Add order_source for POS/walk-in preparation and create composite indexes for daily operations performance

-- 1. Add order_source column with default 'ONLINE_STOREFRONT'
ALTER TABLE orders 
ADD COLUMN IF NOT EXISTS order_source VARCHAR(30) DEFAULT 'ONLINE_STOREFRONT' NOT NULL;

-- 2. Add payment_notes for offline collection context (e.g. counter cash, UPI ref, etc.)
ALTER TABLE orders 
ADD COLUMN IF NOT EXISTS payment_notes VARCHAR(255);

-- 3. Composite index for shop daily fulfillment lookup (by delivery_date and status)
CREATE INDEX IF NOT EXISTS idx_orders_shop_delivery_date_status 
ON orders (shop_id, delivery_date, order_status);

-- 4. Composite index for shop daily booking lookup (by created_at and status)
CREATE INDEX IF NOT EXISTS idx_orders_shop_created_at_status 
ON orders (shop_id, created_at, order_status);
