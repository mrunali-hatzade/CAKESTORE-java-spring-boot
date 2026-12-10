# CakeStore — Master Documentation Onboarding & Readiness Report

**Date:** 10 December 2026 | **Branch:** `development` | **Mode:** Read-Only Onboarding & M0 Readiness Assessment

---

## 1. Confirmation of Master Documents Read
All three master documents in `advancement/` were read in full:
1. `advancement/CAKESTORE_MASTER_SPEC.md` (297 lines)
2. `advancement/CAKESTORE_ROADMAP.md` (137 lines)
3. `advancement/CAKESTORE_PROGRESS.md` (118 lines)

---

## 2. Current Repository and Branch Status
- **Git Branch:** `development` (uncommitted QA/audit/test files preserved untouched).
- **Backend:** Java 17, Spring Boot 3.3.2, PostgreSQL 16, Flyway (63 migrations), Redis/Bucket4j, Maven (`1,334` tests passing in R-04.1).
- **Frontend:** Next.js 14.2.5 App Router (`47` routes), React 18, TypeScript, Tailwind CSS (`318` Node tests, `91` Vitest tests, `37` Playwright E2E tests).
- **CI & E2E Safety:** `.github/workflows/ci.yml` (`build-and-test`, `frontend-validation`, `e2e-validation`, `push-image`); `E2eDatabaseGuard` enforces `cake_platform_e2e` (`5434`); external services disabled in `application-e2e.yml`.

---

## 3. Documentation vs. Code Discrepancies
- **Technical baseline & test counts:** `CAKESTORE_MASTER_SPEC.md` accurately reflects the current stack and test counts (`1,334` backend, `318` Node, `91` Vitest, `37` Playwright).
- **Custom cake status mismatch (confirmed):** `frontend_v2/app/dashboard/owner/custom-cakes/page.tsx` filters/counts `NEW`, `QUOTED`, and `FULFILLED`, whereas `CustomCakeRequest.java` defines `PENDING`, `REVIEWED`, `ACCEPTED`, `REJECTED`.
- **Owner add-on authoring (confirmed):** `ProductModal.tsx` has no add-on editor, while `CustomerStorefrontService` and `ProductDetailModal` support add-ons when present in DB.
- **Backend-only modules (confirmed):** `CustomerAddressController`, `CustomerProfileController`, `OwnerChatController`, and `AdminChatController` exist without dedicated App Router UI pages.

---

## 4. Existing Features Needing Correction or Clarification
1. **Bug fix:** Align `custom-cakes/page.tsx` status filters/counts with `CustomCakeRequest.java` (`PENDING`, `REVIEWED`, `ACCEPTED`, `REJECTED`).
2. **Clarification / Scope Decision:** Decide whether owner add-on authoring (`ProductModal.tsx`), customer `/profile` & `/addresses` pages, and owner/admin chat UIs are in-scope for M0 or deferred to M8+.
3. **Clarification:** Confirm `OwnerSubscriptionController` end-of-period cancellation vs. immediate cancellation behavior before M4.

---

## 5. M0 Task Breakdown

| Task | Type | Evidence / Files | Gap | Dependencies | Risks | Required Tests |
| --- | --- | --- | --- | --- | --- | --- |
| **M0.1** Custom cake status alignment | Bug fix | `custom-cakes/page.tsx`, `CustomCakeRequest.java` | UI uses `QUOTED`/`NEW`/`FULFILLED` | None | Low | Vitest spec for `custom-cakes/page.tsx` |
| **M0.2** Owner add-on authoring decision/UI | Enhancement | `ProductModal.tsx`, `OwnerProductController.java` | No add-on CRUD in `ProductModal.tsx` | Confirm `OwnerProductController` DTO | Medium (pricing/validation) | `OwnerProducts.spec.tsx` + Playwright |
| **M0.3** Customer profile/address & chat UI scope | Scope decision | `CustomerAddressController`, `OwnerChatController` | Backend exists; no App Router pages | Product decision | Low | Route/component tests if in-scope |
| **M0.4** Website & Custom Cake Vitest coverage | Test hardening | `website/page.tsx`, `custom-cakes/page.tsx` | No dedicated Vitest specs | None | Low | Vitest component specs |
| **M0.5** M1 Sales Ledger data-model prep | Technical prep | `Order.java`, `OrderPaymentTransaction.java`, `OwnerAnalyticsController.java` | Define canonical ledger mapping without duplicating orders | None | High if schema duplicates orders | Design doc + acceptance criteria |

---

## 6. Dependencies and Technical Risks
- **Dependencies:** M1 (Unified sales ledger) depends on M0 inspecting `Order`, `OrderPaymentTransaction`, and `OwnerAnalyticsController` so CakeStore orders are mapped without double-counting.
- **Risks:** Prematurely building M1/M2 without locking net-revenue vs. discount/refund/fee semantics, or modifying official subscription plan IDs `2`/`3`.

---

## 7. Missing Acceptance Criteria
- Explicit M0 scope decision on customer `/profile`/`/addresses` and owner/admin chat UIs.
- Agreed canonical financial definitions for M1 (gross, discount, refund, platform fee, net revenue, collected, settlement).

---

## 8. Recommended Implementation Order
1. Approve M0 scope (confirm M0.1–M0.5).
2. Fix M0.1 (`custom-cakes/page.tsx` status contract) + add Vitest coverage (M0.4).
3. Implement M0.2 (owner add-on authoring) if approved for M0.
4. Complete M0.5 (read-only schema/service inspection for M1 Unified Sales Ledger) and update `CAKESTORE_PROGRESS.md`.

---

## 9. Final Readiness Verdict
**READY FOR M0 PLANNING** — All three master documents are read and verified against the live repository on `development`. No code was modified; awaiting explicit user approval of M0 scope before starting implementation.
