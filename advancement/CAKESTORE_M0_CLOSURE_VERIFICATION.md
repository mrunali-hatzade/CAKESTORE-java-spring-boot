# CakeStore — M0 Closure Verification & Documentation Reconciliation

**Date:** 10 December 2026 | **Branch:** `development` | **Status:** M0 Implementation Complete — Awaiting Final User Acceptance

---

## 1. Verified M0 Acceptance Criteria & Regression Coverage

| Criterion | Evidence | Status |
| --- | --- | --- |
| Custom cake status filtering, KPI counts, badges & converted-order links | `custom-cakes/page.tsx` + `OwnerCustomCakesAndWebsite.spec.tsx` (`PENDING`, `REVIEWED`, `ACCEPTED`, `REJECTED`, `Order #ORD-901`) | **Tested (Vitest)** |
| Website section visibility settings loading | `OwnerCustomCakesAndWebsite.spec.tsx` (`OwnerWebsitePage` loads `/api/owner/storefront/settings`) | **Tested (Vitest)** |
| Product add-on creation & payload serialization | `ProductModal.tsx` + `OwnerProducts.spec.tsx` (`14/14` passing) | **Tested (Vitest)** |
| Existing variants, stock toggle & media workflows unaffected | `OwnerProducts.spec.tsx` (`14/14` passing) | **Tested (Vitest)** |
| TypeScript & ESLint | `npx tsc --noEmit` (`0` errors), `npm run lint` (`0` errors, `4` pre-existing warnings) | **Passed** |

### Remaining Test Gaps (Honestly Reported)
- **Website banner/social-link mutation & custom cake response/convert modal triggers:** Not yet covered by dedicated Vitest interaction tests in `OwnerCustomCakesAndWebsite.spec.tsx`.
- **Playwright E2E add-on round-trip:** E2E backend (`8082`) and frontend (`3100`) were stopped after R-04.2; a live Playwright round-trip creating an add-on in `ProductModal` and selecting it on `/shop/[id]/product/[productId]` has not yet been executed.

---

## 2. Subscription Behavior Specification (Read-Only Findings)
- **Implemented:** `OwnerSubscriptionController` exposes `GET /api/owner/subscriptions/current` and `POST /api/owner/subscriptions/cancel` (accepting `CancelSubscriptionRequest.reason`). `SubscriptionScheduler` handles expiry/grace-period transitions.
- **Intended Future Behavior (M4):** End-of-paid-period cancellation where access continues until `expiryDate`, no future renewal occurs, and reactivation rules are enforced.

---

## 3. Existing Financial Architecture (Canonical Sources for M1)
- **Orders (`Order.java`):** Stores `totalAmount`, `discountAmount`, `deliveryFee` (where applicable), `paymentMethod` (`COD`, `ONLINE`), `paymentStatus`, and `status`.
- **Payment & Refund Ledger (`OrderPaymentTransaction`, `OrderRefundRequest`, `OrderPaymentLedgerService`):** Tracks `COLLECTION` and `REFUND` transactions, idempotency keys, and `@Lock(PESSIMISTIC_WRITE)` concurrency control.
- **Canonical M1 Source:** CakeStore orders (`orders.id`) and ledger transactions (`order_payment_transactions.id`, `order_refund_requests.id`) should be referenced 1:1 without duplicating `Order` rows.

---

## 4. Refined M1 Design Recommendations
- **Tax & Delivery Charges:** Keep `tax_amount` and `delivery_fee` distinct from `gross_amount` and `net_revenue` so channel comparisons remain accurate.
- **Partial/Full Refunds & Cancelled/Unpaid Orders:** Unpaid/cancelled orders must not inflate `collected_amount` or `net_revenue`; partial/full refunds map to `refund_amount` via `order_refund_requests.id`.
- **COD Collection & Aggregator Commissions:** Track `collected_amount` separately from `platform_fee_amount` (Zomato/Swiggy commissions) and `expected_settlement_amount` vs. `actual_settlement_amount`.
- **PostgreSQL Nullable Unique-Reference Behavior:** Use partial unique indexes (`WHERE external_reference IS NOT NULL`) for `(shop_id, source_channel, external_reference)` plus `idempotency_key` so multiple manual/quick entries with `NULL` external references do not collide.
- **Audit History & Tenant Isolation:** Every row scoped by `shop_id` (`NOT NULL`) via `ShopAccessValidator`, with immutable audit records for manual corrections/voids.

---

## 5. Final M0 Readiness Recommendation
**READY FOR M0 ACCEPTANCE (with minor non-blocking test gaps noted)** — M0 code changes, `OwnerProducts.spec.tsx` (`14/14`), `OwnerCustomCakesAndWebsite.spec.tsx` (`2/2`), `tsc`, `lint`, and `CAKESTORE_PROGRESS.md` reconciliation are complete. Awaiting explicit user acceptance of M0 before starting **M1 — Unified Sales Ledger**.
