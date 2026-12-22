# CakeStore M4.5 — Deferred Subscription E2E Scenarios: Safe Provisioning Audit

**Mode:** READ-ONLY Audit  
**Milestone:** M4.5 — Closure Preparation  
**Baseline:** Playwright suite passing 42/42 (`owner-subscription-lifecycle.spec.ts` 5/5 + 37 existing)

---

## 1. Executive Summary

All three deferred subscription E2E scenarios—(1) queued subscription display, (2) multiple queued subscriptions with chronological chaining, and (3) populated payment history (`COMPLETED` & `FAILED` with `failureReason`) plus PDF invoice download—**can be safely provisioned and tested** using CakeStore's existing `@Profile("e2e")` internal infrastructure **without** enabling `"e2e"` in `OwnerPaymentController.isAllowedMockEnvironment()`, **without** invoking Razorpay, and **without** altering any production business logic, payment/webhook security, or database schemas.

---

## 2. Existing Endpoint & Provisioning Architecture

1. **Guarded Internal Controller (`E2eInternalController.java`):**
   - Annotated with `@RestController`, `@RequestMapping("/__e2e__")`, and `@Profile("e2e")`.
   - Exposes `GET /__e2e__/otp`, `POST /__e2e__/accounts/provision`, and `POST /__e2e__/catalog/seed`.
   - Every endpoint validates the `X-E2E-Otp-Token` request header via constant-time `MessageDigest.isEqual(...)` against `e2e.otp-capture.token`, returning `401 Unauthorized` when missing, blank, or mismatched.

2. **Database Isolation Guard (`E2eDatabaseGuard.java`):**
   - `@Configuration` + `@Profile("e2e")`.
   - `verifyIsolatedE2eDatabase(environment, dataSource)` is fail-closed and verifies:
     1. `"e2e"` is present in `environment.getActiveProfiles()`.
     2. `spring.datasource.url` targets database `cake_platform_e2e`.
     3. `SELECT current_database()` on the live JDBC `DataSource` returns `"cake_platform_e2e"`.
   - Invoked on startup (`@PostConstruct`), before Flyway migration, and at the entry of `E2eAccountProvisioner.ensureSyntheticAccounts()`.

3. **Synthetic Account Provisioner (`E2eAccountProvisioner.java`):**
   - `@Service` + `@Profile("e2e")`.
   - Deterministically provisions synthetic accounts (`e2e-admin`, `e2e-owner`, `e2e-owner2`, `e2e-expired-owner`, `e2e-pending-kyc-owner`, `e2e-lifecycle-owner`, `e2e-deleted-owner`) and `E2E Synthetic Plan` (`SubscriptionPlan`), plus `ACTIVE`/`EXPIRED` `Subscription` rows.
   - Currently does **not** inject `PaymentRepository` and does **not** seed `Payment` rows or `SubscriptionStatus.PENDING` queued `Subscription` rows.

---

## 3. Security Analysis (Answering Audit Questions 5, 6 & 8)

- **Profile & Bean Isolation:** Both `E2eInternalController` and `E2eAccountProvisioner` carry `@Profile("e2e")`. They are never registered in `prod`, `staging`, `dev`, or `local` Spring contexts.
- **Database Guard:** Calling `E2eDatabaseGuard.verifyIsolatedE2eDatabase(environment, dataSource)` at the start of any new provisioning/cleanup method guarantees it aborts if the database is anything other than `cake_platform_e2e`.
- **Header Authorization:** Existing `isAuthorized(suppliedToken)` in `E2eInternalController` prevents unauthenticated calls even within the `e2e` profile.
- **Strict Tenant Scoping:** Provisioning and cleanup can be pinned exclusively to the synthetic `lifecycleShop` (`e2e-lifecycle-owner@e2e.cakestore.test`), refusing to touch any non-synthetic shop or any other E2E shop.
- **Zero Impact on Payment/Webhook Security:** `OwnerPaymentController.isAllowedMockEnvironment()` (`test`, `dev`, `local`) remains untouched, Razorpay keys in `application-e2e.yml` remain blank, and no webhook or payment-verification bypass is introduced.

---

## 4. Feasibility for Each Deferred Scenario

### Scenario 1 & 2 — Queued Subscription Display & Multiple Queued Subscriptions
- **Feasible:** **Yes.**
- **Evidence:**
  - `SubscriptionService.java:71-92` (`getQueuedSubscriptions`) queries `subscriptionRepository.findByShopIdAndStatusOrderByStartDateAscIdAsc(shop.getId(), SubscriptionStatus.PENDING)` and maps each to `QueuedSubscriptionResponse`.
  - `SubscriptionService.java:273-295` chains multiple queued `PENDING` subscriptions chronologically by setting each new queued plan's `startDate = max(activeSub.expiryDate, max(existingQueued.expiryDate))` and `expiryDate = startDate.plusDays(plan.durationDays)`.
  - `frontend_v2/app/dashboard/owner/subscription/page.tsx:696-740` renders `queuedPlans` under `Upcoming Scheduled Plan(s)` with `Queued` / `Scheduled` badges, `Effective Start`, and `Expected Expiry` in chronological order.
- **How E2E Provisioning Works:**
  - Ensure `lifecycleShop` has an `ACTIVE` subscription (already provisioned) and a secondary active `SubscriptionPlan` (e.g., `"E2E Synthetic Plus Plan"`, or two synthetic plans).
  - Create 1 or 2 `Subscription` records with `status = SubscriptionStatus.PENDING`, `shop = lifecycleShop`, `startDate = prevExpiry`, `expiryDate = prevExpiry.plusDays(plan.getDurationDays())`.

### Scenario 3 — Populated Payment History, Failure Reasons & Invoice PDF Access
- **Feasible:** **Yes.**
- **Evidence:**
  - `OwnerPaymentController.getMyPayments` (`GET /api/owner/payments`, lines 84–115) queries `paymentRepository.findSubscriptionPaymentsByShopId(shop.getId(), pageable)` (`p.shop.id = :shopId AND (p.subscription IS NOT NULL OR p.plan IS NOT NULL) ORDER BY p.createdAt DESC`), returning `status`, `failureReason`, `paidAt`, `providerOrderId`, `providerPaymentId`, `subscriptionPlanName`, and `invoiceAvailable = "COMPLETED".equalsIgnoreCase(p.getStatus())`.
  - `OwnerPaymentController.downloadSubscriptionInvoice` (`GET /api/owner/payments/{paymentId}/invoice`, lines 124–148) checks ownership (`findByIdAndShopId`), `"COMPLETED".equalsIgnoreCase(payment.getStatus())`, and `payment.getSubscription() != null || payment.getPlan() != null`, then calls `InvoiceService.generateSubscriptionInvoice(payment)` (`InvoiceService.java:132-177`) to generate a real OpenPDF `application/pdf` byte stream (`%PDF-`).
  - `frontend_v2/app/dashboard/owner/subscription/page.tsx:965-1035` renders `Completed` / `Failed` badges, `p.failureReason`, and the `PDF Invoice` button only when `p.invoiceAvailable` is true.
- **How E2E Provisioning Works:**
  - Persist one `Payment` (`status = "COMPLETED"`, `provider = "RAZORPAY"`, `providerOrderId = "e2e_sub_order_completed_..."`, `providerPaymentId = "e2e_sub_pay_completed_..."`, `paidAt = now`, `plan = syntheticPlan`, `subscription = activeSub`, `shop = lifecycleShop`) and one `Payment` (`status = "FAILED"`, `provider = "RAZORPAY"`, `providerOrderId = "e2e_sub_order_failed_..."`, `failureReason = "E2E synthetic card declined"`, `plan = syntheticPlan`, `shop = lifecycleShop`).

---

## 5. Exact Files That Would Need Modification (If Approved)

1. `backend/src/main/java/com/cakeplatform/api/config/e2e/E2eAccountProvisioner.java`
   - Inject `PaymentRepository` (already injects `SubscriptionRepository`, `SubscriptionPlanRepository`, `ShopRepository`).
   - Add two `@Transactional` methods guarded by `E2eDatabaseGuard.verifyIsolatedE2eDatabase(environment, dataSource)`:
     - `provisionLifecycleSubscriptionFixtures()`: idempotently ensures 2 chained `PENDING` queued subscriptions (using a dedicated `"E2E Synthetic Pro Plan"` / `E2E Synthetic Plan`) and 2 synthetic `Payment` rows (`COMPLETED` + `FAILED`) exclusively for `lifecycleShop` (`e2e-lifecycle-owner`).
     - `resetLifecycleSubscriptionFixtures()`: deletes only `PENDING` `Subscription`s and `e2e_sub_%` `Payment`s belonging to `lifecycleShop` (preserving the primary `ACTIVE` subscription and all other shops).
2. `backend/src/main/java/com/cakeplatform/api/config/e2e/E2eInternalController.java`
   - Add `POST /__e2e__/subscription-fixtures/seed` and `POST /__e2e__/subscription-fixtures/reset` protected by `isAuthorized(suppliedToken)`.
3. `frontend_v2/e2e/helpers/catalog-seed.ts` (or a small helper in `owner-subscription-lifecycle.spec.ts`)
   - Add typed wrappers calling `POST /__e2e__/subscription-fixtures/seed` and `POST /__e2e__/subscription-fixtures/reset` with `X-E2E-Otp-Token`.
4. `frontend_v2/e2e/specs/owner-subscription-lifecycle.spec.ts`
   - Add tests for Scenarios D (queued plan display), E (multiple queued plans in chronological order), and H (completed + failed payment history, `failureReason`, no invoice button on failed, valid `%PDF-` download on completed, plus cross-tenant `403`/`404` invoice isolation against a real completed payment ID).

No production controllers, services, repositories, entities, Flyway migrations, or frontend components need any changes.

---

## 6. Recommended Implementation & Cleanup Strategy

- **Minimum-Risk Approach:** Keep all fixture creation and teardown inside `@Profile("e2e")` (`E2eInternalController` + `E2eAccountProvisioner`) scoped strictly to `lifecycleShop`.
- **Deterministic Cleanup:**
  - Every queued/payment E2E test calls `POST /__e2e__/subscription-fixtures/reset` in a `finally` block (and before seeding) so `e2e-lifecycle-owner` always returns to a clean single-`ACTIVE`-subscription, zero-extra-fixture state.
  - Because `E2eAccountProvisioner` tags synthetic payment `providerOrderId`s with `e2e_sub_` and restricts deletions to `lifecycleShop.getId()`, unrelated records in `cake_platform_e2e` cannot be affected.

---

## 7. Remaining Blockers

- **Requires Explicit Approval + Backend E2E Restart:** Because the running E2E backend (`localhost:8082`) is compiled from the current codebase, implementing the new `/__e2e__/subscription-fixtures/*` endpoints requires authorization to edit the two `@Profile("e2e")` Java files above and restart the E2E backend process so the new endpoints are loaded.
- **No Production Blockers:** Production code, `OwnerPaymentController`, `SubscriptionService`, and Flyway migrations require zero changes.
