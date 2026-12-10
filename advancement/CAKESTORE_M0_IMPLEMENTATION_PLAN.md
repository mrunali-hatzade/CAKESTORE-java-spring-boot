# CakeStore — M0 Final Implementation Plan

**Date:** 10 December 2026 | **Branch:** `development` | **Status:** Draft Plan — Awaiting Explicit Approval

---

## Approved M0 Scope Summary
1. Fix Custom Cake frontend/backend status mismatch.
2. Implement owner-side product add-on authoring in `ProductModal.tsx` / `products/page.tsx`.
3. Add focused regression tests for custom cake, website, and add-on workflows.
4. Inspect and document existing subscription cancellation & renewal behavior (no implementation).
5. Inspect existing orders, payments, refunds, and analytics architecture.
6. Design the M1 Unified Sales Ledger (financial definitions, schema/relationships, tenant isolation, idempotency, acceptance criteria).
7. Update `CAKESTORE_PROGRESS.md` and relevant master documentation.

**Deferred Scope (Out of Scope for M0):** Customer profile/address pages, owner/admin chat UI, inventory management, manual POS entry, unified sales ledger implementation, subscription cancellation implementation, new payment gateway features.

---

## Task-by-Task Implementation Plan

### Task 1 — Fix Custom Cake Frontend/Backend Status Mismatch
- **Existing Files:** `frontend_v2/app/dashboard/owner/custom-cakes/page.tsx`, `backend/.../modules/interaction/CustomCakeRequest.java`.
- **Required Changes:** Align `custom-cakes/page.tsx` status filters, KPI counters, and badges with backend statuses (`PENDING`, `REVIEWED`, `ACCEPTED`, `REJECTED`), removing/mapping mismatched `NEW`, `QUOTED`, and `FULFILLED` checks.
- **Dependencies:** None.
- **Database Impact:** None (no migration).
- **Security & Tenant Isolation:** Preserves existing `OwnerInteractionController` `shopId` scoping.
- **Regression Risks:** Low; ensure converted orders (`convertedOrderId != null`) still display order links.
- **Tests:** New Vitest spec for `custom-cakes/page.tsx` covering status filtering, counts, and badge rendering.
- **Acceptance Criteria:** UI filters and counts match `PENDING`, `REVIEWED`, `ACCEPTED`, `REJECTED` 1:1.

### Task 2 — Owner-Side Product Add-On Authoring
- **Existing Files:** `frontend_v2/components/owner/ProductModal.tsx`, `frontend_v2/app/dashboard/owner/products/page.tsx`, `frontend_v2/types/owner.ts`, `OwnerProductController.java`, `ProductService.java` (already supports add-ons), `ProductAddon.java`.
- **Required Changes:** Add an add-ons section in `ProductModal.tsx` (name, price, availability/isAvailable) wired to `productsApi.createProduct` / `updateProduct` payloads, preserving existing variants and media flows.
- **Dependencies:** Verify `ProductRequest` DTO field names in `ProductService.java` before wiring frontend payload.
- **Database Impact:** None (`product_addons` table already exists).
- **Security & Tenant Isolation:** `OwnerProductController` enforces authenticated owner `shopId`.
- **Regression Risks:** Medium; ensure products without add-ons continue submitting `addons: []` or existing behavior without breaking variant-only products.
- **Tests:** Extend `OwnerProducts.spec.tsx` (create/edit/validate add-ons) + Playwright `owner-products.spec.ts` -> customer `customer-product-details.spec.ts` round-trip.
- **Acceptance Criteria:** Owner can create, edit, and remove product add-ons in `ProductModal.tsx`; saved add-ons appear on `/shop/[id]/product/[productId]`.

### Task 3 — Focused Regression Tests (Custom Cake, Website, Add-Ons)
- **Existing Files:** `frontend_v2/app/dashboard/owner/website/page.tsx`, `frontend_v2/app/dashboard/owner/custom-cakes/page.tsx`, `frontend_v2/__tests__/components/owner/OwnerProducts.spec.tsx`.
- **Required Changes:** Add Vitest + RTL component specs for `website/page.tsx` (section toggles, banners/social links) and `custom-cakes/page.tsx` (status filters, response/convert modal triggers), plus add-on assertions in `OwnerProducts.spec.tsx`.
- **Dependencies:** Tasks 1 & 2.
- **Database Impact:** None.
- **Tests:** `npm run test:unit -- --no-file-parallelism`, `npx tsc --noEmit`, `npm run lint`.
- **Acceptance Criteria:** All new and existing Vitest specs pass with zero mocked-bypass regressions.

### Task 4 — Inspect & Document Subscription Cancellation & Renewal Behavior
- **Existing Files:** `OwnerSubscriptionController.java` (`GET /current`, `POST /cancel`), `SubscriptionScheduler.java`, `SubscriptionDecouplingTest.java`, `frontend_v2/app/dashboard/owner/subscription/page.tsx`.
- **Required Changes:** Read-only inspection and documentation of current `/cancel` behavior, expiry/grace-period transitions, and renewal rules for M4.
- **Database Impact / Risks:** None; official plan IDs `2` and `3` untouched.
- **Acceptance Criteria:** Written behavioral specification ready for M4.

### Task 5 — Inspect Orders, Payments, Refunds & Analytics Architecture
- **Existing Files:** `Order.java`, `OrderPaymentTransaction.java`, `OrderRefundRequest.java`, `OrderPaymentLedgerService.java`, `OwnerAnalyticsController.java`.
- **Required Changes:** Read-only mapping of order totals, discounts, refunds, and analytics queries to inform M1 without duplicating `Order` or `OrderPaymentTransaction`.
- **Acceptance Criteria:** Architecture mapping documented in M0 completion notes.

### Task 6 — M1 Unified Sales Ledger Design Proposal (Design Only)
- **Financial Definitions:**
  - **Gross Sales:** Sum of item/order selling prices before discounts, fees, or refunds (`grossAmount`).
  - **Discounts:** Shop/coupon/manual price reductions (`discountAmount`).
  - **Refunds:** Approved/settled refund amounts (`refundAmount`), tracked separately from gross sales.
  - **Platform / Channel Fees:** Aggregator commissions or gateway fees where known (`platformFeeAmount`).
  - **Net Revenue:** `Gross Sales - Discounts - Refunds` (channel-specific fees/commissions shown distinctly and never conflated with customer discounts).
  - **Collected Amount:** Actual cash/UPI/online amount collected from customer/channel (`collectedAmount`).
  - **Settlement Amount:** Net payout received/expected from external channel/gateway (`settlementAmount`), distinct from order value.
- **Sales Channels:** `CAKESTORE_ONLINE`, `CAKESTORE_COD`, `WALK_IN`, `WHATSAPP`, `PHONE`, `ZOMATO`, `SWIGGY`, `OTHER`.
- **Duplicate Prevention & Reconciliation:**
  - Unique constraint on `(shop_id, source_channel, external_reference)` (plus `idempotency_key` for manual/import entries).
  - CakeStore orders map 1:1 via `source_order_id` (`orders.id`) without creating duplicate `Order` rows or triggering customer notifications.
  - Refunds link to `order_refund_requests.id` / `order_payment_transactions.id` for reconciliation.
- **Tenant Isolation:** Every ledger row is scoped by `shop_id` (`NOT NULL`) and enforced via `ShopAccessValidator`.

### Task 7 — Update Master Documentation
- Update `advancement/CAKESTORE_PROGRESS.md` with M0 completion evidence, changed files, and exact test counts after M0 execution.

---

## Suggested Implementation Sequence
1. **Task 1** (Custom cake status mismatch fix) -> **Task 2** (Owner add-on authoring) -> **Task 3** (Vitest + Playwright regression tests).
2. **Task 4** (Subscription inspection) & **Task 5** (Order/Payment/Analytics inspection) -> **Task 6** (Finalize M1 design).
3. **Task 7** (Update `CAKESTORE_PROGRESS.md`) + run full regression gates.

---

**STOPPED FOR APPROVAL:** No code, migrations, or database records were modified. Awaiting explicit approval to begin M0 implementation.
