# CakeStore — M3 Stage 3 Step 4B: Synthetic Financial UAT Design Corrections

**Mode:** Strictly Read-Only Audit & Design Revision (zero DB writes, zero source/migration edits, zero service starts/stops)  
**Revises:** [M3_STAGE_3_STEP_4A_SYNTHETIC_FINANCIAL_UAT_DATA_DESIGN.md](file:///d:/PROJECTS/CAKE%20SAAs1/M3_STAGE_3_STEP_4A_SYNTHETIC_FINANCIAL_UAT_DATA_DESIGN.md)  
**Target Database:** `cake_platform_e2e` (Flyway **V68**)  
**Final Verdict:** **`READY FOR SEEDING APPROVAL`**

> **Session Runtime Note:** `cake-platform-db` was stopped prior to this session (following a server restart) and was **not** started per strict read-only rules. All schema, FK, trigger, entity, and service findings below were verified directly against the Flyway migration files (`V1`, `V3`, `V60`, `V64`, `V65`, `V66`, `V67`, `V68`) and backend Java sources on disk, combined with the live V68 constraints already confirmed in Step 3/4A.

---

## 1. Corrections to Scenario S7 (Shop B — `UNKNOWN_LEGACY` Guard)

### Problem in Step 4A
Step 4A proposed assigning a `₹9,999.00` `AGGREGATOR` settlement allocation to S7 despite `fee_attribution_status = 'UNKNOWN_LEGACY'` and `platform_fee_amount = ₹99.00`. That violates the Stage 1.2 guard in [SalesSettlementService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesSettlementService.java#L259-L283) (`validateFeeAttributionSafety`), which throws `DuplicateResourceException` for non-native entries with `UNKNOWN_LEGACY` and non-zero legacy fees.

### Corrected S7 Definition (Shop B)
- **Channel / Mode:** `ZOMATO` / `QUICK_TOTAL`
- **Sale Date:** `2026-12-10 10:00 IST` (`2026-12-10T04:30:00Z`)
- **Gross Amount:** `₹9,999.00`
- **Collection:** `2026-12-11 12:00 IST` (`2026-12-11T06:30:00Z`), `collection_source = 'UNKNOWN_LEGACY'`, `payment_method = 'OTHER'`, `amount = ₹9,999.00`
- **Historical Unresolved Fee:** `platform_fee_amount = ₹99.00`, `gateway_fee_amount = ₹0.00`, `fee_attribution_status = 'UNKNOWN_LEGACY'`
- **Settlement Allocation:** **NONE** (removed; negative test confirms `allocateToSale()` rejects allocation with `DuplicateResourceException`).
- **Expected Dashboard Behavior:**
  - Shop B reports `unresolvedLegacyFeeEntryCount = 1` on `2026-12-10` (and across `2026-12-10..2026-12-13`), and `unknownLegacyCollected = ₹9,999.00` / `totalCollected = ₹9,999.00` on `2026-12-11`.
  - Shop A excludes all Shop B values (`₹9,999.00` collection, `₹99.00` unresolved fee, and `unresolvedLegacyFeeEntryCount`).

### Optional Separate Shop B Settlement Isolation Entry (S8 — `EXPLICIT`)
If Shop B also needs a valid settled payout to prove cross-tenant payout isolation:
- **Channel / Mode:** `SWIGGY` / `QUICK_TOTAL`
- **Sale Date:** `2026-12-10 11:00 IST` (`2026-12-10T05:30:00Z`), `gross_amount = ₹500.00`
- **Collection:** `2026-12-11 12:30 IST` (`2026-12-11T07:00:00Z`), `collection_source = 'SWIGGY'`, `payment_method = 'OTHER'`, `amount = ₹500.00`
- **Fees & Attribution:** `fee_attribution_status = 'EXPLICIT'`, `aggregator_platform_fee_amount = ₹50.00`, `expected_aggregator_settlement = ₹450.00`
- **Settlement Allocation:** `2026-12-12 15:00 IST` (`2026-12-12T09:30:00Z`), `AGGREGATOR`, `₹450.00` (valid through `SalesSettlementService.allocateToSale()`).

---

## 2. Separated Over-Settlement Tests (S2)

S2's expected aggregator settlement is **`₹760.00`** (`1,000 - 100 deduction + 40 recovery - 150 platform fee - 30 gateway fee`). The `₹200.00` bakery-funded customer refund (`refund_responsibility = 'BAKERY_DIRECT'`, `issued_by = 'OWNER'`, `refund_payment_method = 'UPI'`) reduces `netRevenue` (`₹1,000 → ₹800`) and does **not** reduce `expectedAggregatorSettlement`.

### Test A — Application Allocation Protection (Primary Service-Valid S2)
- Allocate `₹500.00` on `2026-12-12` (partial; remaining eligible = `₹260.00`).
- Attempt `SalesSettlementService.allocateToSale()` for `₹310.00` on `2026-12-13` (exceeds remaining `₹260.00` by `₹50.00`).
- **Expected result:** `IllegalArgumentException("Allocation exceeds remaining AGGREGATOR expected settlement: 260.00")`.
- Allocate the valid remaining `₹260.00` on `2026-12-13` (total allocated = `₹760.00`, `outstandingAggregatorSettlement = ₹0.00`, `overSettledAggregatorAmount = ₹0.00`).

### Test B — Optional Synthetic Historical Over-Settlement Discrepancy Fixture
Only execute if live UI verification of the amber `Over-settled` row (`overSettledAggregatorAmount = ₹50.00`) is required:
- **Why direct SQL is required:** `SalesSettlementService.allocateToSale()` ([SalesSettlementService.java:157-162](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesSettlementService.java#L157-L162)) strictly enforces `amount <= remainingEligible`, preventing new over-allocations through the service API.
- **Exact DB constraints that remain enforced:** `sales_settlement_allocations_allocated_amount_check (> 0)`, `chk_ssa_settlement_category`, `chk_ssb_settlement_category`, `uq_settlement_allocation_batch_entry`, `uq_ssa_shop_idem`, and all `shop_id` / `sales_entry_id` / `settlement_batch_id` foreign keys.
- **Application invariant intentionally bypassed:** The service-layer cap `sum(allocated_amount) <= expected_aggregator_settlement` on a single dedicated synthetic entry (`UAT-M3-S2-OVERSETTLE`).
- **Isolation:** Put Test B on a **separate** synthetic `SalesEntry` (or separate optional phase after Test A passes) tagged `idempotency_key = 'UAT-M3-OVERSETTLE-...'` so it never contaminates ordinary allocation tests.
- **Safe removal:** Delete only the tagged `sales_settlement_allocations` row and `sales_settlement_batches` row by recorded IDs/`UAT-M3-OVERSETTLE-` prefix, then recalculate/remove the test `SalesEntry`.
- **Verification:** Read-only check confirms `expected_aggregator_settlement`, `actualSettlement`, and all non-Test-B rows remain unchanged; dashboard reports `overSettledAggregatorAmount = ₹50.00`.

### Alternative Dashboard Test Without Over-Settled Allocation
Test partial vs. full settlement states cleanly using service-valid allocations only:
- Query `Dec 10–12` → `expectedAggregatorSettlement = ₹1,480.00`, `actualAggregatorSettlement = ₹500.00`, `outstandingAggregatorSettlement = ₹980.00`, `overSettledAggregatorAmount = ₹0.00`.
- Query `Dec 10–13` → `expectedAggregatorSettlement = ₹1,480.00`, `actualAggregatorSettlement = ₹1,480.00`, `outstandingAggregatorSettlement = ₹0.00`, `overSettledAggregatorAmount = ₹0.00`.
- Rely on existing `OwnerDailyDashboardServiceTest.stage2_2_categorySplitCollectionsSettlementsAndLegacyVisibility` for automated `overSettledAggregatorAmount` unit/integration coverage without bypassing application invariants in `cake_platform_e2e`.

---

## 3. Native CakeStore Order Verification (S5)

Inspected [Order.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/order/Order.java), [OrderPaymentTransaction.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentTransaction.java), [V1__init_schema.sql](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/db/migration/V1__init_schema.sql#L88-L106), [V60__retail_payment_ledger_foundation.sql](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/db/migration/V60__retail_payment_ledger_foundation.sql#L14-L111), and [SalesLedgerService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesLedgerService.java#L50-L139):

- **Required `orders` fields:** `shop_id`, `order_number` (unique, e.g., `UAT-M3-ORD-S5`), `subtotal = 500.00`, `delivery_charge = 0.00`, `discount_amount = 0.00`, `total_amount = 500.00`, `payment_status = 'PAID'`, `order_status = 'CONFIRMED'`, `payment_method = 'ONLINE_PAYMENT'`, `fulfillment_method = 'HOME_DELIVERY'`, `order_source = 'ONLINE_STOREFRONT'`, `financial_status = 'SETTLED'`, `version = 0`, `created_at = '2026-12-10 06:30:00'` (canonical UTC, `TIMESTAMP WITHOUT TIME ZONE`).
- **Required `order_payment_transactions` fields:** `transaction_ref` (unique), `order_id`, `shop_id`, `amount = 500.00`, `currency = 'INR'`, `entry_type = 'COLLECTION'`, `payment_method = 'ONLINE_GATEWAY'`, `collection_purpose = 'FULL_OR_BALANCE'`, `original_collection_id = NULL`, `gateway_provider = 'RAZORPAY'` (or synthetic string), `idempotency_key` (unique), `provenance = 'MANUAL_RECORDED'` (or `'VERIFIED_GATEWAY'`), `effective_at = '2026-12-11T04:30:00Z'`.
- **Linkage & Category:** `SalesEntry.source_order_id` → `orders.id` (`source_channel = 'CAKESTORE_ONLINE'`). `SalesSettlementBatch.settlement_category` and `SalesSettlementAllocation.settlement_category` = `'NATIVE_GATEWAY'` (validated by `SalesSettlementService.validateEntryCompatibility`).
- **Contribution to `expectedSettlement`:** In `SalesLedgerService.recomputeProjections(entry)` ([lines 328-370](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesLedgerService.java#L328-L370)):
  - Sets `expectedAggregatorSettlement = 0.00` and `expectedCardAcquirerSettlement = 0.00`.
  - Computes `expectedSettlementAmount = max(0, providerNet - platformFeeAmount - gatewayFeeAmount)`.
- **Service-creation gap identified:** `SalesLedgerService.reconcileOrder()` creates the `SalesEntry` with `platform_fee_amount = 0.00` and `gateway_fee_amount = 0.00` (yielding `expectedSettlementAmount = ₹500.00`). Only `ExternalOrderService` and `ExternalSalesImportService` call `setGatewayFeeAmount()` / `setPlatformFeeAmount()`. Therefore, for S5 to show **`₹490.00`**, either:
  1. Keep `gateway_fee_amount = ₹0.00` (`expectedSettlementAmount = ₹500.00`, payout `₹500.00`) for purely service-created data, **or**
  2. Explicitly set `gateway_fee_amount = ₹10.00` on the S5 `SalesEntry` and rerun `recomputeProjections(entry)` before allocating `₹490.00`.

---

## 4. Subscription, Owner Access & Authentication Requirements

Inspected [ShopAccessValidator.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/security/ShopAccessValidator.java#L29-L101), [Subscription.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/Subscription.java), [Shop.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/shop/Shop.java), [E2eAccountProvisioner.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/config/e2e/E2eAccountProvisioner.java#L229-L260), and [AuthController.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/auth/controller/AuthController.java#L32-L37):

- **Owner/Shop relationship:** Strictly **1 `Shop` per `User` (`ROLE_SHOP_OWNER`)** (`getShopByOwnerId` throws `IllegalStateException` if `shops.size() > 1`).
- **Minimum fields for `GET /api/owner/dashboard/daily` (`validateDashboardAccess`):**
  - `users`: `email` (unique), `password_hash` (BCrypt), `role = 'SHOP_OWNER'`, `status = 'ACTIVE'`, `is_deleted = false`, `full_name`, `mobile`.
  - `shops`: `owner_id`, `business_name`, `status = 'ACTIVE'` (must not be `SUSPENDED`), `verification_status = 'VERIFIED'`, `timezone = 'Asia/Kolkata'`, `is_deleted = false`, `is_owner_enabled = true`, `is_marketplace_restricted = false`.
- **Subscription & active-plan relationship (required for `getValidShopForOwner` / operational ledger endpoints):**
  - `subscription_plans`: reuse the existing synthetic E2E plan (`E2E_PLAN_NAME`, `is_active = true`, `currency = 'INR'`, `duration_days = 365`).
  - `subscriptions`: `shop_id`, `plan_id`, `status = 'ACTIVE'`, `amount = plan.price`, `auto_renew = false`, `start_date = NOW() - 1 day` (UTC), `expiry_date = NOW() + 30 days` (UTC).
- **Safe authentication procedure:** Authenticate each synthetic owner via `POST http://localhost:8082/api/auth/login` with JSON `{email, password}` (read password from environment variable/prompt — never hardcode, log, or print passwords/JWTs), then call `GET /api/owner/dashboard/daily?fromDate=...&toDate=...` with the Bearer JWT for Shop A and Shop B separately.

---

## 5. Cleanup Safety Verification

### Critical Finding: Immutable Trigger on `order_payment_transactions`
Per [V60__retail_payment_ledger_foundation.sql:220-235](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/db/migration/V60__retail_payment_ledger_foundation.sql#L220-L235):
- **`trg_opt_immutable`** (`BEFORE UPDATE OR DELETE ON order_payment_transactions`) invokes `fn_ledger_immutable()` and **raises an exception on ANY `DELETE` or `UPDATE`**.
- **`fk_opt_order_shop`** (`orders(id, shop_id) ON DELETE RESTRICT`) and **`sales_entries.source_order_id`** (default `NO ACTION`) prevent deleting any `orders` row that has an `order_payment_transactions` row.
- **Implication for S5:** Once a synthetic S5 `order_payment_transactions` row is inserted into `cake_platform_e2e`, it **cannot be deleted by normal SQL** without disabling the immutability trigger (which must **not** be done routinely). Plan for S5 either to remain permanently isolated under `UAT-M3-Shop-A` in the disposable E2E DB, or skip S5 if full zero-trace teardown via plain `DELETE` is mandatory.

### Verified FK & Cascade Rules
- **No-Cascade / Restrict on financial ledger tables** (`V64`, `V66`): `sales_settlement_allocations`, `sales_settlement_batches`, `sales_ledger_adjustments` (`ON DELETE RESTRICT` to `sales_entries`), `sales_entries` (`NO ACTION` to `shops` / `orders`).
- **Cascades to be aware of (`V1`, `V65`, `V66`):**
  - `sales_entry_collections` & `sales_entry_items` → `sales_entries` (`ON DELETE CASCADE`).
  - `orders`, `subscriptions`, `payments`, `products` → `shops` (`ON DELETE CASCADE`).
  - `shops` → `users` (`ON DELETE CASCADE`).
- **Why shops `1–6` and the `145` existing orders are protected:**
  1. Never run `DELETE` by date or status alone; **always** record exact newly created IDs (`<uat_shop_a_id>`, `<uat_shop_b_id>`, `<uat_owner_a_id>`, `<uat_owner_b_id>`) and filter by both exact ID **and** `id NOT IN (1,2,3,4,5,6)` / `owner_id NOT IN (1,2,5,52,87,88,89)`.
  2. Run a mandatory **read-only pre-cleanup count check** verifying target IDs match only `UAT-M3-` records and existing counts remain `shops (1..6) = 6`, `orders (shop_id = 1) = 145`.
- **FK-safe cleanup order (for non-immutable UAT-M3 records):**
  1. `sales_settlement_allocations` (where `shop_id IN (<A>, <B>)`)
  2. `sales_settlement_batches` (where `shop_id IN (<A>, <B>)`)
  3. `sales_ledger_adjustments` (where `shop_id IN (<A>, <B>)` and `source_transaction_id IS NULL` — or after trigger decision)
  4. `sales_entry_collections` & `sales_entry_items` (where `shop_id IN (<A>, <B>)`)
  5. `sales_entries` (where `shop_id IN (<A>, <B>)` and `source_order_id IS NULL`)
  6. `subscriptions` (where `shop_id IN (<A>, <B>)`)
  7. *(Only if S5 `order_payment_transactions` was not inserted:)* `orders` → `shops` → `users` (strictly `id IN (<A>, <B>)` and `id NOT IN (1..6)`).

---

## 6. Corrected Timezone Boundaries (`Asia/Kolkata`, UTC+05:30)

Dashboard query semantics: `[startInstant, endInstant)` — **start inclusive, next-day start exclusive**.

| IST Calendar Day | Exact UTC Query Window `[start, end)` |
| :--- | :--- |
| **`2026-12-10` (Sale Day)** | `[2026-12-09T18:30:00Z, 2026-12-10T18:30:00Z)` |
| **`2026-12-11` (Collection Day)** | `[2026-12-10T18:30:00Z, 2026-12-11T18:30:00Z)` |
| **`2026-12-12` (Payout Day 1)** | `[2026-12-11T18:30:00Z, 2026-12-12T18:30:00Z)` |
| **`2026-12-13` (Payout Day 2)** | `[2026-12-12T18:30:00Z, 2026-12-13T18:30:00Z)` |
| **`2026-12-10` to `2026-12-13` (Full)** | `[2026-12-09T18:30:00Z, 2026-12-13T18:30:00Z)` |

- **S6 boundary check:** `2026-12-10T18:45:00Z` (`2026-12-11 00:15 IST`) is `>= 2026-12-10T18:30:00Z`, so it is **excluded** from `2026-12-10` and **included** in `2026-12-11`.

---

## 7. Recalculated Expected Dashboard Results

### Shop A — Primary Service-Valid Dataset (S1–S6; S5 `gateway_fee_amount = ₹10.00`, S2 total payout = `₹760.00`)

| Metric | `Dec 10` | `Dec 11` | `Dec 12` | `Dec 13` | `Dec 10–13` |
| :--- | ---: | ---: | ---: | ---: | ---: |
| `bakeryDirectCollected` | `₹0.00` | `₹1,750.00` | `₹0.00` | `₹0.00` | `₹1,750.00` |
| `cardAcquirerCollected` *(subset)* | `₹0.00` | `₹500.00` | `₹0.00` | `₹0.00` | `₹500.00` |
| `aggregatorCollected` | `₹0.00` | `₹1,800.00` | `₹0.00` | `₹0.00` | `₹1,800.00` |
| `unknownLegacyCollected` | `₹0.00` | `₹600.00` | `₹0.00` | `₹0.00` | `₹600.00` |
| `totalCollected` *(incl. S5 ₹500 tx)* | `₹0.00` | `₹4,650.00` | `₹0.00` | `₹0.00` | `₹4,650.00` |
| `expectedAggregatorSettlement` | `₹1,480.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹1,480.00` |
| `expectedCardAcquirerSettlement` | `₹480.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹480.00` |
| `expectedSettlement` *(incl. S5 ₹490)* | `₹2,450.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹2,450.00` |
| `actualAggregatorSettlement` | `₹0.00` | `₹0.00` | `₹500.00` | `₹980.00` | `₹1,480.00` |
| `actualCardAcquirerSettlement` | `₹0.00` | `₹0.00` | `₹480.00` | `₹0.00` | `₹480.00` |
| `actualSettlement` *(incl. S5 ₹490)* | `₹0.00` | `₹0.00` | `₹980.00` | `₹1,470.00` | `₹2,450.00` |
| `outstandingAggregatorSettlement` | `₹1,480.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` |
| `overSettledAggregatorAmount` | `₹0.00` | `₹0.00` | `₹500.00` | `₹980.00` | `₹0.00` |
| `outstandingCardAcquirerSettlement` | `₹480.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` |
| `overSettledCardAcquirerAmount` | `₹0.00` | `₹0.00` | `₹480.00` | `₹0.00` | `₹0.00` |
| `totalCustomerRefunds` | `₹200.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹200.00` |
| `unresolvedLegacyFeeEntryCount` | **`1`** | `0` | `0` | `0` | **`1`** |

*(If optional Test B historical over-settlement fixture `+₹50.00` is separately included: `actualAggregatorSettlement` on `Dec 10–13` becomes `₹1,530.00`, `overSettledAggregatorAmount = ₹50.00`, `actualSettlement = ₹2,500.00`, `overSettledAmount = ₹50.00`. If S5 omits the `₹10.00` gateway fee, `expectedSettlement` and `actualSettlement` are each `+₹10.00`.)*

### Shop B — Corrected S7 Only (No Allocation)

| Metric | `Dec 10` | `Dec 11` | `Dec 12` | `Dec 13` | `Dec 10–13` |
| :--- | ---: | ---: | ---: | ---: | ---: |
| `bakeryDirectCollected` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` |
| `cardAcquirerCollected` *(subset)* | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` |
| `aggregatorCollected` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` |
| `unknownLegacyCollected` | `₹0.00` | `₹9,999.00` | `₹0.00` | `₹0.00` | `₹9,999.00` |
| `totalCollected` | `₹0.00` | `₹9,999.00` | `₹0.00` | `₹0.00` | `₹9,999.00` |
| `expectedAggregatorSettlement` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` |
| `expectedCardAcquirerSettlement` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` |
| `expectedSettlement` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` |
| `actualAggregatorSettlement` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` |
| `actualCardAcquirerSettlement` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` |
| `actualSettlement` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` |
| `unresolvedLegacyFeeEntryCount` | **`1`** | `0` | `0` | `0` | **`1`** |

*(With optional S8 `EXPLICIT` entry added: `Dec 10` adds `expectedAggregatorSettlement = +₹450.00`, `expectedSettlement = +₹450.00`; `Dec 11` adds `aggregatorCollected = +₹500.00`, `totalCollected = +₹500.00`; `Dec 12` adds `actualAggregatorSettlement = +₹450.00`, `actualSettlement = +₹450.00`; `unresolvedLegacyFeeEntryCount` remains `1`.)*

---

## 8. Remaining Risks & Unsupported Scenarios

1. **`trg_opt_immutable` prevents normal deletion of S5's `order_payment_transactions` row** — decide whether to retain `UAT-M3-Shop-A` S5 in the disposable E2E DB or omit S5 if zero-trace SQL cleanup is required.
2. **S5 `₹10.00` gateway fee** cannot be populated via `reconcileOrder()` alone; decide between `₹0.00` (pure service) or explicit `SalesEntry.gateway_fee_amount = 10.00`.
3. **Standalone services currently stopped** (`cake-platform-db` and `e2e` backend must be restarted in the next approved seeding step).
4. **Over-settlement UI banner** requires either separate Test B SQL discrepancy fixture or verification via existing `OwnerDailyDashboardServiceTest`.

---

## 9. Final Verdict

**`READY FOR SEEDING APPROVAL`**

All Step 4A inconsistencies are resolved with exact, code- and migration-verified rules. Stopping here with zero database writes, zero source changes, and no services started/stopped.
