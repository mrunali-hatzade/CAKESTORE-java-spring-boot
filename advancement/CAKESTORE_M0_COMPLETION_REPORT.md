# CakeStore — M0 Completion Report

**Date:** 10 December 2026 | **Branch:** `development` | **Milestone:** M0 (Existing Feature Completion & Technical Preparation)

---

## 1. Completed Tasks & Implementation Details
1. **Task 1 — Custom Cake Status Alignment:**
   - Updated [custom-cakes/page.tsx](file:///D:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/custom-cakes/page.tsx) to align KPI counters, status badges, and the status `<select>` filter with backend `CustomCakeRequest` statuses (`PENDING`, `REVIEWED`, `ACCEPTED`, `REJECTED`), removing mismatched `NEW`, `QUOTED`, and `FULFILLED` checks.
2. **Task 2 — Owner Product Add-On Authoring:**
   - Verified `ProductService.applyProductAddons` (`ProductRequest.AddonDto`: `name`, `price`, `isAvailable`) on the backend.
   - Added `addons` state, `handleAddAddon` / `handleRemoveAddon` handlers, validation, `Product Add-ons (Optional)` UI, and `addons` payload serialization to [ProductModal.tsx](file:///D:/PROJECTS/CAKE%20SAAs1/frontend_v2/components/owner/ProductModal.tsx).
3. **Task 3 — Focused Regression Tests:**
   - Extended [OwnerProducts.spec.tsx](file:///D:/PROJECTS/CAKE%20SAAs1/frontend_v2/__tests__/components/owner/OwnerProducts.spec.tsx) with `authors and submits product add-ons in ProductModal (M0 Task 2)`.
   - Created [OwnerCustomCakesAndWebsite.spec.tsx](file:///D:/PROJECTS/CAKE%20SAAs1/frontend_v2/__tests__/components/owner/OwnerCustomCakesAndWebsite.spec.tsx) covering custom cake status alignment and `OwnerWebsitePage` settings loading.
4. **Tasks 4–6 — Technical Inspections & M1 Design:**
   - Inspected `OwnerSubscriptionController` (`GET /current`, `POST /cancel`), `Order`, `OrderPaymentTransaction`, `OrderRefundRequest`, `OrderPaymentLedgerService`, and `OwnerAnalyticsController`.
   - Documented M1 Unified Sales Ledger design recommendations (below).
5. **Task 7 — Master Documentation:**
   - Updated [CAKESTORE_PROGRESS.md](file:///D:/PROJECTS/CAKE%20SAAs1/advancement/CAKESTORE_PROGRESS.md) with M0 completion evidence.

---

## 2. Changed & Created Files
- **Modified:**
  - [custom-cakes/page.tsx](file:///D:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/custom-cakes/page.tsx)
  - [ProductModal.tsx](file:///D:/PROJECTS/CAKE%20SAAs1/frontend_v2/components/owner/ProductModal.tsx)
  - [OwnerProducts.spec.tsx](file:///D:/PROJECTS/CAKE%20SAAs1/frontend_v2/__tests__/components/owner/OwnerProducts.spec.tsx)
  - [CAKESTORE_PROGRESS.md](file:///D:/PROJECTS/CAKE%20SAAs1/advancement/CAKESTORE_PROGRESS.md)
- **Created:**
  - [OwnerCustomCakesAndWebsite.spec.tsx](file:///D:/PROJECTS/CAKE%20SAAs1/frontend_v2/__tests__/components/owner/OwnerCustomCakesAndWebsite.spec.tsx)
  - [CAKESTORE_M0_COMPLETION_REPORT.md](file:///D:/PROJECTS/CAKE%20SAAs1/advancement/CAKESTORE_M0_COMPLETION_REPORT.md)

---

## 3. Test Results
- `npx vitest run __tests__/components/owner/OwnerProducts.spec.tsx`: **1 file passed, 14 tests passed** (`0` failures).
- `npx vitest run __tests__/components/owner/OwnerCustomCakesAndWebsite.spec.tsx`: **1 file passed, 2 tests passed** (`0` failures).
- `npx tsc --noEmit`: **Passed** (`0` errors).
- `npm run lint`: **Passed** (`0` errors, `4` pre-existing warnings).

---

## 4. M1 Unified Sales Ledger Design Recommendations
- **Canonical Ledger Without Duplicating Orders:** Map CakeStore orders 1:1 via `source_order_id` (`orders.id`) and link refunds via `order_refund_requests.id` / `order_payment_transactions.id` so CakeStore orders are never double-counted.
- **Distinct Financial Fields:** Keep `gross_amount`, `discount_amount`, `refund_amount`, `platform_fee_amount`, `net_revenue` (`gross - discount - refund`), `collected_amount`, and `settlement_amount` strictly separate.
- **Channels & Idempotency:** Support `CAKESTORE_ONLINE`, `CAKESTORE_COD`, `WALK_IN`, `WHATSAPP`, `PHONE`, `ZOMATO`, `SWIGGY`, `OTHER` with unique constraints on `(shop_id, source_channel, external_reference)` and `idempotency_key`, scoped by `shop_id` via `ShopAccessValidator`.

---

## 5. Remaining Issues & Next Step
- **Deferred (Unchanged):** Customer profile/address pages, owner/admin chat UI, inventory, manual POS, unified sales ledger implementation, and subscription cancellation implementation remain deferred.
- **Next Step:** Stopped after M0; awaiting explicit approval to begin **M1 — Unified Sales Ledger**.
