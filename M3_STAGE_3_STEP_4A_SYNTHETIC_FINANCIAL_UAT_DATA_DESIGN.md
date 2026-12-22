# M3 Stage 3 — Step 4A: Synthetic Financial UAT Data Design & Pre-Seeding Audit

**Mode:** Strictly Read-Only Audit & Planning (zero DB writes performed)  
**Target Database:** `cake_platform_e2e` on `localhost:5434` (Flyway **V68**)  
**Final Verdict:** **`READY FOR SEEDING PLAN APPROVAL`**

---

## 1. Existing E2E Account & Shop Inventory (Non-Sensitive IDs & Roles Only)

Read-only inventory from `cake_platform_e2e`:

| User ID | Role | Status | Shop ID | Shop Status | Timezone | Orders | Financial Ledger Rows |
| ---: | :--- | :--- | ---: | :--- | :--- | ---: | ---: |
| `1` | `ADMIN` | `ACTIVE` | — | — | — | — | — |
| `2` | `SHOP_OWNER` | `ACTIVE` | `1` | `ACTIVE` | `Asia/Kolkata` | `145` | `0` |
| `5` | `SHOP_OWNER` | `ACTIVE` | `2` | `ACTIVE` | `Asia/Kolkata` | `0` | `0` |
| `52` | `SHOP_OWNER` | `ACTIVE` | `3` | `EXPIRED` | `Asia/Kolkata` | `0` | `0` |
| `87` | `SHOP_OWNER` | `ACTIVE` | `4` | `PENDING` | `Asia/Kolkata` | `0` | `0` |
| `88` | `SHOP_OWNER` | `ACTIVE` | `5` | `ACTIVE` | `Asia/Kolkata` | `0` | `0` |
| `89` | `SHOP_OWNER` | `ACTIVE` | `6` | `INACTIVE` | `Asia/Kolkata` | `0` | `0` |

- `sales_entries`, `sales_entry_collections`, `sales_settlement_batches`, `sales_settlement_allocations`, and `sales_ledger_adjustments` all currently contain **`0` rows**.
- Shop `1`'s `145` existing orders are all `COD` (`PAID`/`PENDING`/`REFUNDED`/`CANCELLED`).

---

## 2. Recommended Isolated Test Owner / Shop Strategy

- **Recommended:** Create **2 dedicated new synthetic UAT owners/shops** tagged with `uat-m3-` prefixes (`UAT-M3-Shop-A` and `UAT-M3-Shop-B`, both `ACTIVE`, `Asia/Kolkata`, with active synthetic subscriptions so `validateDashboardAccess` passes), leaving all `6` existing E2E shops (`1–6`) and `145` existing orders **completely untouched**.
- *(Alternative if avoiding new user/shop rows is preferred: reuse `shop_id = 2` (`owner_id = 5`, `0` orders) as Shop A alongside one new Shop B; avoid `shop_id = 1` because of its `145` existing `COD` orders and avoid `shop_id = 5` because it is reserved for M4.5 subscription lifecycle tests.)*
- **Tagging convention:** Every seeded record carries an `idempotency_key` / `external_reference` / `payout_reference` prefixed with `UAT-M3-` for surgical, non-destructive cleanup.

---

## 3. Proposed Scenario Matrix (Exact Amounts & Dates, `Asia/Kolkata`)

- **Day 1 (Sale Date):** `2026-12-10` (`2026-12-09T18:30:00Z` – `2026-12-10T18:29:59Z`)
- **Day 2 (Collection Date):** `2026-12-11` (`2026-12-10T18:30:00Z` – `2026-12-11T18:29:59Z`)
- **Day 3 (Payout Date 1 — Partial + Card):** `2026-12-12`
- **Day 4 (Payout Date 2 — Full/Over-Settled + Native):** `2026-12-13`

| ID | Shop | Channel / Type | Sale Date (IST) | Collections (`collectedAt` IST) | Fees / Adjustments | Fee Attribution | Payout Allocations (`payoutDate` IST) |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **S1** | A | `WALK_IN` (`QUICK_TOTAL`) | `2026-12-10 10:00` | `2026-12-11 11:00`: `BAKERY_DIRECT`/`CASH` `₹400`, `BAKERY_DIRECT`/`UPI` `₹600`, `BAKERY_DIRECT`/`CARD` `₹500` | `card_acquirer_fee_amount = ₹20.00` | `EXPLICIT` | `2026-12-12`: `CARD_ACQUIRER` `₹480.00` (full) |
| **S2** | A | `ZOMATO` (`QUICK_TOTAL`) | `2026-12-10 10:30` | `2026-12-11 12:00`: `ZOMATO`/`OTHER` `₹1,000.00` | `agg_platform_fee = ₹150`, `agg_gateway_fee = ₹30`, `SETTLEMENT_DEDUCTION` `₹100`, `SETTLEMENT_RECOVERY` `₹40`, `REFUND` (`BAKERY_DIRECT`/`OWNER`/`UPI`) `₹200` | `EXPLICIT` | `2026-12-12`: `AGGREGATOR` `₹500.00` (partial); `2026-12-13`: `AGGREGATOR` `₹310.00` (total `₹810` → `₹50` over-settled) |
| **S3** | A | `SWIGGY` (`QUICK_TOTAL`) | `2026-12-10 11:00` | `2026-12-11 13:00`: `SWIGGY`/`OTHER` `₹800.00` | `agg_platform_fee = ₹80` | `EXPLICIT` | `2026-12-13`: `AGGREGATOR` `₹720.00` (full) |
| **S4** | A | `ZOMATO` (`QUICK_TOTAL`) | `2026-12-10 11:30` | `2026-12-11 14:00`: `UNKNOWN_LEGACY`/`OTHER` `₹600.00` | `platform_fee_amount = ₹60`, `gateway_fee_amount = ₹15` | `UNKNOWN_LEGACY` | *(None — blocked by Stage 1.2 guard)* |
| **S5** | A | `CAKESTORE_ONLINE` (`source_order_id` linked) | `2026-12-10 12:00` | `2026-12-11 10:00`: `OrderPaymentTransaction` `COLLECTION`/`ONLINE_GATEWAY` `₹500.00` | `gateway_fee_amount = ₹10.00` | `EXPLICIT` | `2026-12-13`: `NATIVE_GATEWAY` `₹490.00` |
| **S6** | A | `WALK_IN` (`QUICK_TOTAL`, IST midnight boundary) | `2026-12-11 00:15` (`2026-12-10T18:45:00Z`) | `2026-12-11 00:15`: `BAKERY_DIRECT`/`CASH` `₹250.00` | None | `EXPLICIT` | None |
| **S7** | B | `ZOMATO` (`QUICK_TOTAL`, tenant isolation) | `2026-12-10 10:00` | `2026-12-11 12:00`: `ZOMATO`/`OTHER` `₹9,999.00` | `platform_fee_amount = ₹99.00` | `UNKNOWN_LEGACY` | `2026-12-12`: `AGGREGATOR` `₹9,999.00` |

---

## 4. Expected Financial Calculations (Shop A Dashboard)

| Window (IST) | `bakeryDirectCollected` | `cardAcquirerCollected` *(subset)* | `aggregatorCollected` | `unknownLegacyCollected` | `totalCollected` | `expectedAggregatorSettlement` | `expectedCardAcquirerSettlement` | `expectedSettlement` | `actualAggregatorSettlement` | `actualCardAcquirerSettlement` | `actualSettlement` | `unresolvedLegacyFeeEntryCount` |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **Sale Day (`Dec 10`)** | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹1,480.00` *(S2:760 + S3:720)* | `₹480.00` *(S1)* | `₹2,450.00` *(+S5:490)* | `₹0.00` | `₹0.00` | `₹0.00` | **`1`** *(S4 only)* |
| **Collection Day (`Dec 11`)** | `₹1,750.00` *(S1:1500 + S6:250)* | `₹500.00` *(S1 CARD)* | `₹1,800.00` *(S2:1000 + S3:800)* | `₹600.00` *(S4)* | `₹4,650.00` *(+S5:500)* | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `0` |
| **Payout Day 1 (`Dec 12`)** | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹0.00` | `₹500.00` *(S2)* | `₹480.00` *(S1)* | `₹980.00` | `0` |
| **Full Window (`Dec 10–13`)** | `₹1,750.00` | `₹500.00` | `₹1,800.00` | `₹600.00` | `₹4,650.00` | `₹1,480.00` | `₹480.00` | `₹2,450.00` | `₹1,530.00` *(S2:810 + S3:720)* | `₹480.00` *(S1)* | `₹2,500.00` *(+S5:490)* | **`1`** |

- **Reconciliation on Full Window (`Dec 10–13`):**
  - `outstandingAggregatorSettlement` = `₹0.00`, `overSettledAggregatorAmount` = **`₹50.00`**
  - `outstandingCardAcquirerSettlement` = `₹0.00`, `overSettledCardAcquirerAmount` = **`₹0.00`**
  - `totalCustomerRefunds` = **`₹200.00`** (reduces S2 `netRevenue` from `₹1,000` to `₹800`; does **not** reduce `expectedAggregatorSettlement`)
  - **S6 timezone check:** Appears on `Dec 11`, **excluded** from `Dec 10` despite sharing UTC date `2026-12-10`.
  - **S7 tenant isolation check:** Shop B's `₹9,999.00` sales, collections, payouts, and `UNKNOWN_LEGACY` entry are **never** included in Shop A.

---

## 5. Required Database Entities & Relationships

1. `users` → `shops` (owner/shop pair, plus active `subscriptions` row for `ShopAccessValidator`).
2. `orders` → `order_payment_transactions` (for S5 native CakeStore order only).
3. `sales_entries` (S1–S7; `source_order_id` NULL except S5).
4. `sales_entry_collections` (linked via `(sales_entry_id, shop_id)` composite FK).
5. `sales_ledger_adjustments` (S2 `SETTLEMENT_DEDUCTION`, `SETTLEMENT_RECOVERY`, `REFUND`).
6. `sales_settlement_batches` → `sales_settlement_allocations` (separate batch per payout date & category; `uq_settlement_allocation_batch_entry` enforces unique `(settlement_batch_id, sales_entry_id)`).

---

## 6. Relevant Constraints & Validation Rules (Verified in V68 DB)

1. **`sales_entry_collections_payment_method_check`:** Allows **only** `'CASH'`, `'UPI'`, `'CARD'`, `'OTHER'` (do **not** insert `'CARD_POS'` or `'ONLINE_GATEWAY'` as `payment_method` on `sales_entry_collections`).
2. **`chk_sec_collection_source`:** Allows `'BAKERY_DIRECT'`, `'ZOMATO'`, `'SWIGGY'`, `'ONLINE_GATEWAY'`, `'AGGREGATOR'`, `'OTHER_AGGREGATOR'`, `'UNKNOWN_LEGACY'`.
3. **`chk_sales_entries_source_channel`:** Allows `'CAKESTORE_ONLINE'`, `'CAKESTORE_COD'`, `'ZOMATO'`, `'SWIGGY'`, `'WHATSAPP'`, `'PHONE'`, `'WALK_IN'`, `'OTHER'`.
4. **`chk_sla_refund_required_metadata`:** New `REFUND` rows must have `refund_responsibility = 'BAKERY_DIRECT'`, `issued_by = 'OWNER'`, `refund_payment_method IN ('CASH','UPI','CARD','OTHER')`, and `refunded_at IS NOT NULL`.
5. **`chk_sla_settlement_adj_metadata`:** New `SETTLEMENT_DEDUCTION` / `SETTLEMENT_RECOVERY` rows must have `settlement_category IN ('AGGREGATOR','CARD_ACQUIRER')`, non-blank `settlement_provider`, and non-blank `reason`.
6. **`chk_ssb_settlement_category` / `chk_ssa_settlement_category`:** Allow `NULL`, `'AGGREGATOR'`, `'CARD_ACQUIRER'`, `'NATIVE_GATEWAY'`, `'LEGACY_UNSPECIFIED'`.
7. **`uq_settlement_allocation_batch_entry`:** Unique `(settlement_batch_id, sales_entry_id)`.

---

## 7. Cleanup Strategy (Test-Generated Records Only)

Delete strictly in FK-safe reverse order, scoped exclusively to `UAT-M3-` shops/IDs:
1. `sales_settlement_allocations` → `sales_settlement_batches`
2. `sales_ledger_adjustments` → `sales_entry_collections` → `sales_entries`
3. `order_payment_transactions` → `orders`
4. `subscriptions` → `shops` → `users` (only the dedicated `UAT-M3-` rows)

Never touch existing shops `1–6` or their `145` orders.

---

## 8. Risks, Dependencies & Unsupported Scenarios

1. **Over-settlement fixture (S2 `₹810` vs `₹760`):** `SalesSettlementService.allocateToSale()` intentionally prevents allocating more than remaining `expectedAggregatorSettlement`. Therefore, the `₹50.00` over-settlement payout fixture must be seeded directly in SQL as a UAT discrepancy record (not through `allocateToSale()`), and documented as such.
2. **Recovery cap:** `SETTLEMENT_RECOVERY` (`₹40`) is `<=` cumulative `SETTLEMENT_DEDUCTION` (`₹100`).
3. **Frontend currency/API alignment:** Before starting frontend UAT (later step), confirm the standalone frontend on port `3100` is built against `http://localhost:8082`.

---

## 9. Proposed Execution Sequence (Awaiting Approval)

1. Confirm `E2eDatabaseGuard` / `current_database() = cake_platform_e2e` before executing seeding SQL in a single transaction.
2. Seed `UAT-M3-Shop-A` & `UAT-M3-Shop-B` (with active synthetic subscriptions) and Scenarios S1–S7.
3. Run read-only SQL verification of all seeded rows and `SalesEntry` projection values.
4. Call `GET /api/owner/dashboard/daily` for each window (`Dec 10`, `Dec 11`, `Dec 12`, `Dec 10–13`) and assert exact match against Section 4.
5. Start the standalone frontend on port `3100` targeting `http://localhost:8082` in a separate approved step for live UI UAT.

---

## 10. Final Verdict

**`READY FOR SEEDING PLAN APPROVAL`**

All constraints, entities, and arithmetic are verified against live `cake_platform_e2e` at Flyway V68. No database writes were executed. Stopping here and awaiting approval before seeding any data.
