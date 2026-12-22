# CakeStore — M3 Stage 3 Step 5: Synthetic UAT Seed Manifest

**Target Database:** `cake_platform_e2e` (`localhost:5434`, Flyway **V68**)  
**S5 Status:** **OMITTED** (`0` synthetic `orders` or `order_payment_transactions` created)  
**Cleanup Rule:** Use **only** the exact IDs listed below (never wildcard-only `DELETE`). Protected IDs: users `1, 2, 5, 52, 87, 88, 89`; shops `1–6`; `orders` (`shop_id = 1`, `145` rows).

---

## 1. Synthetic Owners, Shops & Subscriptions
| Entity | ID | Identifier | Relationship | Status / Config |
| :--- | ---: | :--- | :--- | :--- |
| `users` (Owner A) | **`255`** | `uat-m3-owner-a@e2e.cakestore.test` | Owns Shop `7` | `SHOP_OWNER`, `ACTIVE` |
| `users` (Owner B) | **`256`** | `uat-m3-owner-b@e2e.cakestore.test` | Owns Shop `8` | `SHOP_OWNER`, `ACTIVE` |
| `shops` (Shop A) | **`7`** | `UAT-M3-Shop-A` | `owner_id = 255` | `ACTIVE`, `VERIFIED`, `Asia/Kolkata` |
| `shops` (Shop B) | **`8`** | `UAT-M3-Shop-B` | `owner_id = 256` | `ACTIVE`, `VERIFIED`, `Asia/Kolkata` |
| `subscriptions` (Sub A) | **`22`** | `shop_id = 7`, `plan_id = 3` (`E2E Synthetic Plan`) | Active subscription | `ACTIVE`, `₹999.00` |
| `subscriptions` (Sub B) | **`23`** | `shop_id = 8`, `plan_id = 3` (`E2E Synthetic Plan`) | Active subscription | `ACTIVE`, `₹999.00` |

---

## 2. `sales_entries` (`7` rows)

| ID | Shop ID | Scenario / `external_reference` | Channel | Attribution | Gross | Refund | Net | Exp Agg | Exp Card | Exp Comb | Actual | `sale_date` (UTC) |
| ---: | ---: | :--- | :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | :--- |
| **`1`** | `7` | `UAT-M3-S1` | `WALK_IN` | `EXPLICIT` | `1500.00` | `0.00` | `1500.00` | `0.00` | `480.00` | `480.00` | `480.00` | `2026-12-10 04:30:00+00` |
| **`2`** | `7` | `UAT-M3-S2` | `ZOMATO` | `EXPLICIT` | `1000.00` | `200.00` | `800.00` | `760.00` | `0.00` | `760.00` | `760.00` | `2026-12-10 05:00:00+00` |
| **`3`** | `7` | `UAT-M3-S3` | `SWIGGY` | `EXPLICIT` | `800.00` | `0.00` | `800.00` | `720.00` | `0.00` | `720.00` | `720.00` | `2026-12-10 05:30:00+00` |
| **`4`** | `7` | `UAT-M3-S4` | `ZOMATO` | `UNKNOWN_LEGACY` | `600.00` | `0.00` | `600.00` | `0.00` | `0.00` | `0.00` | `0.00` | `2026-12-10 06:00:00+00` |
| **`5`** | `7` | `UAT-M3-S6` | `WALK_IN` | `EXPLICIT` | `250.00` | `0.00` | `250.00` | `0.00` | `0.00` | `0.00` | `0.00` | `2026-12-10 18:45:00+00` |
| **`6`** | `8` | `UAT-M3-S7` | `ZOMATO` | `UNKNOWN_LEGACY` | `9999.00` | `0.00` | `9999.00` | `0.00` | `0.00` | `0.00` | `0.00` | `2026-12-10 04:30:00+00` |
| **`7`** | `8` | `UAT-M3-S8` | `SWIGGY` | `EXPLICIT` | `500.00` | `0.00` | `500.00` | `450.00` | `0.00` | `450.00` | `450.00` | `2026-12-10 05:30:00+00` |

---

## 3. `sales_entry_collections` (`9` rows)

| ID | Shop ID | `sales_entry_id` | Method | Source | Amount | `collected_at` (UTC) | `idempotency_key` |
| ---: | ---: | ---: | :--- | :--- | ---: | :--- | :--- |
| **`1`** | `7` | `1` | `CASH` | `BAKERY_DIRECT` | `400.00` | `2026-12-11 05:30:00+00` | `UAT-M3-S1-COL-CASH` |
| **`2`** | `7` | `1` | `UPI` | `BAKERY_DIRECT` | `600.00` | `2026-12-11 05:30:00+00` | `UAT-M3-S1-COL-UPI` |
| **`3`** | `7` | `1` | `CARD` | `BAKERY_DIRECT` | `500.00` | `2026-12-11 05:30:00+00` | `UAT-M3-S1-COL-CARD` |
| **`4`** | `7` | `2` | `OTHER` | `ZOMATO` | `1000.00` | `2026-12-11 06:30:00+00` | `UAT-M3-S2-COL` |
| **`5`** | `7` | `3` | `OTHER` | `SWIGGY` | `800.00` | `2026-12-11 07:30:00+00` | `UAT-M3-S3-COL` |
| **`6`** | `7` | `4` | `OTHER` | `UNKNOWN_LEGACY` | `600.00` | `2026-12-11 08:30:00+00` | `UAT-M3-S4-COL` |
| **`7`** | `7` | `5` | `CASH` | `BAKERY_DIRECT` | `250.00` | `2026-12-10 18:45:00+00` | `UAT-M3-S6-COL` |
| **`8`** | `8` | `6` | `OTHER` | `UNKNOWN_LEGACY` | `9999.00` | `2026-12-11 06:30:00+00` | `UAT-M3-S7-COL` |
| **`9`** | `8` | `7` | `OTHER` | `SWIGGY` | `500.00` | `2026-12-11 07:00:00+00` | `UAT-M3-S8-COL` |

---

## 4. `sales_ledger_adjustments` (`3` rows)

| ID | Shop ID | `sales_entry_id` | Type | Amount | Metadata | `idempotency_key` |
| ---: | ---: | ---: | :--- | ---: | :--- | :--- |
| **`1`** | `7` | `2` | `SETTLEMENT_DEDUCTION` | `100.00` | `AGGREGATOR` / `ZOMATO` | `UAT-M3-S2-DED` |
| **`2`** | `7` | `2` | `SETTLEMENT_RECOVERY` | `40.00` | `AGGREGATOR` / `ZOMATO` | `UAT-M3-S2-REC` |
| **`3`** | `7` | `2` | `REFUND` | `200.00` | `BAKERY_DIRECT` / `OWNER` / `UPI` | `UAT-M3-S2-REF` |

---

## 5. `sales_settlement_batches` (`5` rows) & `sales_settlement_allocations` (`5` rows)

| Batch ID | Shop ID | Channel | Category | `payout_reference` | Net Amount | `payout_date` (UTC) | Alloc ID | `sales_entry_id` | Alloc Amount | `idempotency_key` |
| ---: | ---: | :--- | :--- | :--- | ---: | :--- | ---: | ---: | ---: | :--- |
| **`1`** | `7` | `CARD_POS` | `CARD_ACQUIRER` | `UAT-M3-BATCH-S1` | `480.00` | `2026-12-12 08:30:00+00` | **`1`** | `1` | `480.00` | `UAT-M3-ALLOC-S1` |
| **`2`** | `7` | `ZOMATO` | `AGGREGATOR` | `UAT-M3-BATCH-S2-1` | `500.00` | `2026-12-12 08:30:00+00` | **`2`** | `2` | `500.00` | `UAT-M3-ALLOC-S2-1` |
| **`3`** | `7` | `ZOMATO` | `AGGREGATOR` | `UAT-M3-BATCH-S2-2` | `260.00` | `2026-12-13 08:30:00+00` | **`3`** | `2` | `260.00` | `UAT-M3-ALLOC-S2-2` |
| **`4`** | `7` | `SWIGGY` | `AGGREGATOR` | `UAT-M3-BATCH-S3` | `720.00` | `2026-12-13 08:30:00+00` | **`4`** | `3` | `720.00` | `UAT-M3-ALLOC-S3` |
| **`5`** | `8` | `SWIGGY` | `AGGREGATOR` | `UAT-M3-BATCH-S8` | `450.00` | `2026-12-12 09:30:00+00` | **`5`** | `7` | `450.00` | `UAT-M3-ALLOC-S8` |

---

## 6. Exact Teardown IDs Summary

- `sales_settlement_allocations`: `(1, 2, 3, 4, 5)`
- `sales_settlement_batches`: `(1, 2, 3, 4, 5)`
- `sales_ledger_adjustments`: `(1, 2, 3)`
- `sales_entry_collections`: `(1, 2, 3, 4, 5, 6, 7, 8, 9)`
- `sales_entries`: `(1, 2, 3, 4, 5, 6, 7)`
- `subscriptions`: `(22, 23)`
- `shops`: `(7, 8)`
- `users`: `(255, 256)`
