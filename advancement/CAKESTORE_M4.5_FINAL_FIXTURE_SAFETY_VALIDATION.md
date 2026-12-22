# CakeStore M4.5 — Final Fixture Safety Validation (READ-ONLY)

**Mode:** Strictly READ-ONLY  
**Milestone:** M4.5 — Deferred Subscription E2E Scenarios  
**Final Recommendation:** **SAFE TO IMPLEMENT**

---

## 1. Files and Methods Inspected

- `backend/src/main/java/com/cakeplatform/api/modules/payment/Payment.java`
- `backend/src/main/java/com/cakeplatform/api/modules/payment/PaymentRepository.java`
- `backend/src/main/java/com/cakeplatform/api/modules/subscription/Subscription.java`
- `backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionPlan.java`
- `backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionRepository.java`
- `backend/src/main/java/com/cakeplatform/api/modules/payment/controller/OwnerPaymentController.java` (`getMyPayments`, `downloadSubscriptionInvoice`)
- `backend/src/main/java/com/cakeplatform/api/modules/order/InvoiceService.java` (`generateSubscriptionInvoice`)
- `backend/src/main/java/com/cakeplatform/api/config/e2e/E2eAccountProvisioner.java`
- `backend/src/main/java/com/cakeplatform/api/config/e2e/E2eInternalController.java`
- `backend/src/main/java/com/cakeplatform/api/config/E2eDatabaseGuard.java` (`verifyIsolatedE2eDatabase`)
- Flyway DDL migrations:
  - `V1__init_schema.sql` (`subscriptions`, `payments`)
  - `V22__add_plan_id_to_payments.sql`
  - `V47__add_marketplace_restriction_and_operational_status.sql`
  - `V51__add_unique_provider_payment_id.sql`
  - `V62__backfill_audit_composite_payment_fk.sql`

---

## 2. Payment Entity & Database Constraint Validation

### Required `payments` Columns & Constraints
From `Payment.java` and Flyway DDL (`V1`, `V22`, `V51`, `V62`):
- `shop_id` (`NOT NULL`, FK -> `shops(id) ON DELETE CASCADE`)
- `amount` (`DECIMAL(10,2) NOT NULL`)
- `currency` (`VARCHAR(10) NOT NULL`, default `"INR"`)
- `provider` (`VARCHAR(50) NOT NULL`, e.g. `"RAZORPAY"`)
- `status` (`VARCHAR(50) NOT NULL`: `"COMPLETED"` or `"FAILED"`)
- `provider_order_id` (`VARCHAR(255)`, nullable, indexed)
- `provider_payment_id` (`VARCHAR(255)`, nullable, **partial unique index `uq_payments_provider_payment_id` `WHERE provider_payment_id IS NOT NULL`** per `V51`)
- `subscription_id` (`BIGINT`, nullable, FK -> `subscriptions(id) ON DELETE SET NULL`)
- `plan_id` (`BIGINT`, nullable, FK -> `subscription_plans(id)`)
- `failure_reason` (`TEXT`, nullable)
- `paid_at` (`TIMESTAMP`, nullable)
- `created_at`, `updated_at` (`NOT NULL`, managed by `@CreationTimestamp` / `@UpdateTimestamp`)

### Validation Conclusions
- **Synthetic `provider = "RAZORPAY"` safety:** Safe in `cake_platform_e2e` because `application-e2e.yml` has blank Razorpay keys and no webhook/API call is triggered. `provider_payment_id` must be unique whenever non-null (`V51`); using deterministic `provider_order_id` lookup (find-or-create) or unique synthetic suffixes prevents unique-index collisions.
- **Associating `COMPLETED` payment with the existing `ACTIVE` subscription:** Safe and consistent with domain invariants (`Payment.subscription` -> `activeSub`, `Payment.plan` -> `activeSub.getPlan()`, `Payment.amount` -> `activeSub.getPlan().getPrice()`), ensuring `payment.getPlan().getId().equals(subscription.getPlan().getId())` and matching amounts.
- **Invoice generation (`InvoiceService.generateSubscriptionInvoice` & `OwnerPaymentController.downloadSubscriptionInvoice`):**
  - Requires `payment.getShop().getId().equals(shop.getId())`, `"COMPLETED".equalsIgnoreCase(payment.getStatus())`, and `payment.getSubscription() != null || payment.getPlan() != null`.
  - Uses `payment.getId()`, `paidAt` (or `createdAt`), `shop.getBusinessName()`, `shop.getAddress()`, `subscription.getPlan().getName()`, `providerPaymentId`, `amount`, `currency`, and `status`. All are satisfied by setting `shop`, `subscription`, `plan`, `amount`, `currency = "INR"`, `provider = "RAZORPAY"`, `providerOrderId`, `providerPaymentId`, `status = "COMPLETED"`, and `paidAt`.
  - **Failed payment:** Set `status = "FAILED"`, `failureReason = "E2E synthetic card declined"`, `providerOrderId = "e2e_sub_order_failed_..."`, `providerPaymentId = null`, `paidAt = null`, `plan = fixturePlan`, `subscription = null`, `amount = fixturePlan.getPrice()`, `currency = "INR"`. `OwnerPaymentController.getMyPayments` sets `invoiceAvailable = false` and exposes `failureReason`.

---

## 3. Safe Fixture Construction Approach

All fixture creation should live in `E2eAccountProvisioner` (`@Profile("e2e")`) and be exposed only via `E2eInternalController` (`@Profile("e2e")`):
1. Call `E2eDatabaseGuard.verifyIsolatedE2eDatabase(environment, dataSource)` at method entry.
2. Resolve `lifecycleShop` exclusively via `e2e-lifecycle-owner@e2e.cakestore.test` and its existing `ACTIVE` subscription.
3. Ensure two dedicated fixture `SubscriptionPlan`s (e.g., `"E2E Synthetic Queued Tier 1"` and `"E2E Synthetic Queued Tier 2"`, `isActive = true`, `displayOrder = 1000/1001`) idempotently by name.
4. **Queued `PENDING` subscriptions (2 chronological records):**
   - Check if a `PENDING` subscription for `(lifecycleShop.id, fixturePlan1.id)` already exists; if not, create with `startDate = activeSub.getExpiryDate()`, `expiryDate = startDate.plusDays(fixturePlan1.getDurationDays())`.
   - Check if a `PENDING` subscription for `(lifecycleShop.id, fixturePlan2.id)` already exists; if not, create with `startDate = queued1.getExpiryDate()`, `expiryDate = startDate.plusDays(fixturePlan2.getDurationDays())`.
5. **Payment records (2 records):**
   - `COMPLETED`: find by `providerOrderId = "e2e_sub_order_completed_1"` (or create once with `providerPaymentId = "e2e_sub_pay_completed_1"`), linked to `lifecycleShop`, `activeSub`, and `activeSub.getPlan()`.
   - `FAILED`: find by `providerOrderId = "e2e_sub_order_failed_1"` (or create once with `failureReason = "E2E synthetic card declined"`), linked to `lifecycleShop` and `fixturePlan1`.

---

## 4. Exact Cleanup Scope & Deletion Order

Reset must **not** delete all `PENDING` subscriptions for `lifecycleShop`. It must be narrowly scoped:

1. **First — Delete fixture `Payment` rows:**
   - Filter strictly by `shop.id == lifecycleShop.id` **AND** `providerOrderId != null && providerOrderId.startsWith("e2e_sub_")`.
   - Deleting `payments` before `subscriptions` ensures no `payments.subscription_id` references remain prior to subscription removal. (Note: `V62` `fk_bear_payment_shop` `ON DELETE RESTRICT` only applies to `backfill_execution_audit_records`, which never reference synthetic `e2e_sub_` payments.)
2. **Second — Delete fixture `Subscription` rows:**
   - Filter strictly by `shop.id == lifecycleShop.id` **AND** `status == SubscriptionStatus.PENDING` **AND** `plan.id IN (fixturePlan1.id, fixturePlan2.id)`.
   - Never touches the primary `ACTIVE` subscription, never deletes non-fixture `PENDING` subscriptions, and never touches any other shop.
3. **Plans:** Dedicated fixture `SubscriptionPlan` rows remain idempotently reusable across runs.

---

## 5. Idempotency, Authorization & Scope Confirmation

- **Idempotency:** Repeated `seed` calls look up existing records by `(lifecycleShop.id, status, fixturePlan.id)` and `providerOrderId` (`e2e_sub_order_*`), preventing duplicates and `uq_payments_provider_payment_id` violations. Repeated `reset` calls are safe no-ops when 0 matching rows exist.
- **Guards:** Both `seed` and `reset` endpoints on `E2eInternalController` require `@Profile("e2e")`, constant-time `X-E2E-Otp-Token` validation, and `E2eDatabaseGuard.verifyIsolatedE2eDatabase(environment, dataSource)`.
- **Strict File Scope Confirmed:** Only the 4 approved files need changes:
  1. `backend/src/main/java/com/cakeplatform/api/config/e2e/E2eAccountProvisioner.java`
  2. `backend/src/main/java/com/cakeplatform/api/config/e2e/E2eInternalController.java`
  3. `frontend_v2/e2e/helpers/catalog-seed.ts` (or a dedicated subscription fixture helper)
  4. `frontend_v2/e2e/specs/owner-subscription-lifecycle.spec.ts`
- **Unresolved Risks:** None for production code. Operational note: the running E2E backend on port `8082` will need to be restarted after editing the two `@Profile("e2e")` Java files so the new endpoints are active.

---

## 6. Final Recommendation

**SAFE TO IMPLEMENT**
