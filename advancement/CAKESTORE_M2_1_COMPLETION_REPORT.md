# CakeStore M2.1 — Completion Report (Database and Domain Foundation)

## 1. Actual M1 Structures Inspected
- `SalesEntry.java` (`sales_entries`): Confirmed `BigDecimal` monetary fields, nullable `tax_amount`, `collected_amount`, `expected_settlement_amount`, `actual_settlement_amount`, `idempotency_key`, and `V64__unified_sales_ledger_foundation.sql` partial unique indexes.
- `SalesLedgerAdjustment.java` (`sales_ledger_adjustments`): Confirmed supported `adjustment_type` values are `REFUND`, `VOID`, and `CORRECTION` (no `CANCELLATION` type).

## 2. Migration Version & Schema Changes
- Created [V65__manual_pos_domain_foundation.sql](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/db/migration/V65__manual_pos_domain_foundation.sql):
  - `ALTER TABLE sales_entries`: added `customer_name VARCHAR(120)`, `customer_phone VARCHAR(32)`, and `entry_mode VARCHAR(32)` with `CHECK (entry_mode IS NULL OR entry_mode IN ('QUICK_TOTAL', 'ITEM_WISE'))`.
  - `CREATE TABLE sales_entry_items`: historical item snapshot table (`product_id`, `variant_id`, `product_name_snapshot`, `variant_name_snapshot`, `addons_snapshot`, `quantity`, `unit_price`, `discount_amount`, `line_total`, `created_at`).
  - `CREATE TABLE sales_entry_collections`: auditable collection-event table (`payment_method` in `CASH|UPI|CARD|OTHER`, `amount > 0`, `payment_reference`, `collected_at`, `recorded_by_user_id`, `idempotency_key`) with partial unique index `uq_sales_entry_collections_shop_idem(shop_id, idempotency_key) WHERE idempotency_key IS NOT NULL`.

## 3. Entity & Repository Changes
- Updated [SalesEntry.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesEntry.java) with `customerName`, `customerPhone`, `entryMode`.
- Created [SalesEntryItem.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesEntryItem.java) and [SalesEntryItemRepository.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesEntryItemRepository.java).
- Created [SalesEntryCollection.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesEntryCollection.java) and [SalesEntryCollectionRepository.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesEntryCollectionRepository.java).

## 4. Collection-Event & Historical Snapshot Design
- **Collection Events:** `sales_entry_collections` supports multiple split/partial payments per sale (`CASH`, `UPI`, `CARD`, `OTHER`), actor attribution, and shop-scoped idempotency.
- **Historical Snapshots:** `sales_entry_items` stores `product_name_snapshot`, `variant_name_snapshot`, `addons_snapshot` (JSON), and `unit_price`/`line_total` without cascading deletes on `product_id`/`variant_id`, preserving historical sales if catalogue items change or are deleted.

## 5. Financial Integrity & Cancellation/Refund Compatibility
- Direct bakery collections (`CASH`, personal `UPI`, terminal `CARD`) do not create a CakeStore platform settlement receivable (`expected_settlement_amount = 0` for direct POS collections).
- Unknown `tax_amount` remains `NULL`.
- Cancellation/void uses M1's `VOID` adjustment type; money returned uses `REFUND`; non-money or delta adjustments use `CORRECTION`.

## 6. Tests Executed & Exact Results
- `mvn -B test "-Dtest=ManualPosPersistenceTest,SalesLedgerPersistenceTest,SalesLedgerServiceIntegrationTest,OwnerSalesLedgerControllerTest"`:
  - **11/11 passed**, 0 failures, 0 errors, 0 skipped (`BUILD SUCCESS`, `5m 26s`).
  - `ManualPosPersistenceTest`: 2/2 passed (verifies `QUICK_TOTAL` without items, split `CASH`+`UPI` collections, `ITEM_WISE` historical snapshots, and duplicate collection `idempotency_key` rejection).

## 7. Known Limitations & Scope Confirmation
- `ITEM_WISE` minimum-1-item validation and `QUICK_TOTAL` zero-item enforcement will be enforced in M2.2 (`SalesLedgerService`).
- M2.2–M2.5 and M3+ were **not** started. No commits, pushes, merges, or deployments were performed.
