# CakeStore — Phase 2.10.8B — Slice 2B
## Schema, Immutable Payment Ledger Core & PostgreSQL Integration Report

**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Previous Phase:** Slice 2A.2 — Final Financial Integrity Amendment  
**Database Baseline:** Flyway V59 → **Migrated to V60 (Local PostgreSQL 18.4)**  
**Status:** **IMPLEMENTED & VERIFIED** *(with Testcontainers container run documented as requiring Docker Desktop)*  
**Date:** 2026-11-26  

---

## 1. FILES INSPECTED
- [Order.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/order/Order.java)
- [OrderRepository.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/order/OrderRepository.java)
- [pom.xml](file:///D:/PROJECTS/CAKE%20SAAs1/backend/pom.xml)
- [application.yml](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/application.yml)
- [application-test.properties](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/resources/application-test.properties)
- [AdminProvisioningPostgresIntegrationTest.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/admin/provisioning/AdminProvisioningPostgresIntegrationTest.java)
- [WebhookControllerIntegrationTest.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/order/controller/WebhookControllerIntegrationTest.java)

---

## 2. FILES CREATED
- **Flyway Migration:**
  - [V60__retail_payment_ledger_foundation.sql](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/db/migration/V60__retail_payment_ledger_foundation.sql)
- **Ledger Entities, DTOs, Repositories & Service (`modules/payment/ledger/`):**
  - [OrderPaymentIntent.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentIntent.java)
  - [OrderPaymentTransaction.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentTransaction.java)
  - [OrderRefundRequest.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderRefundRequest.java)
  - [OrderPaymentReconciliation.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentReconciliation.java)
  - [OrderPriceAdjustment.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPriceAdjustment.java)
  - [OrderFinancialSummary.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderFinancialSummary.java)
  - [OrderPaymentIntentRepository.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentIntentRepository.java)
  - [OrderPaymentTransactionRepository.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentTransactionRepository.java)
  - [OrderRefundRequestRepository.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderRefundRequestRepository.java)
  - [OrderPaymentReconciliationRepository.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentReconciliationRepository.java)
  - [OrderPriceAdjustmentRepository.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPriceAdjustmentRepository.java)
  - [OrderPaymentLedgerService.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentLedgerService.java)
- **Tests:**
  - [OrderPaymentLedgerServiceTest.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentLedgerServiceTest.java)
  - [RetailPaymentLedgerPostgresIntegrationTest.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/payment/ledger/RetailPaymentLedgerPostgresIntegrationTest.java)

---

## 3. FILES MODIFIED
- [Order.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/order/Order.java): Added `@Version private Long version;` (kept `null` pre-persist so Spring Data JPA `isNew()` uses `persist` instead of `merge`) and `financialStatus` (`UNCOLLECTED` default).
- [OrderRepository.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/order/OrderRepository.java): Added `findByIdAndShopIdWithLock(id, shopId)` with `@Lock(LockModeType.PESSIMISTIC_WRITE)`.

---

## 4. MIGRATION DETAILS (`V60__retail_payment_ledger_foundation.sql`)
- **Implemented:**
  - `orders`: `version`, `financial_status`, `uq_orders_id_shop_id UNIQUE (id, shop_id)`, `chk_orders_total_non_neg`, `chk_orders_financial_status`.
  - 5 core tables: `order_payment_intents`, `order_payment_transactions`, `order_refund_requests`, `order_payment_reconciliations`, `order_price_adjustments`.
  - Partial unique indexes: `uq_opt_intent_collection`, `uq_opt_provider_payment`, `uq_opt_provider_refund`.
  - Composite FKs enforcing same-order, same-shop, same-currency, and `COLLECTION`-only origin linkage (`expected_orig_entry_type GENERATED ALWAYS AS (...) STORED`).
  - `shop_payment_configs` intentionally **omitted** (deferred to Slice 3).

---

## 5. ENTITY / REPOSITORY DETAILS
- All 5 entities under `com.cakeplatform.api.modules.payment.ledger` map monetary amounts with `precision = 12, scale = 2` (`BigDecimal`), UTC `Instant` timestamps, and `FetchType.LAZY` associations without cascade deletes.
- Immutable entities (`OrderPaymentTransaction`, `OrderPriceAdjustment`) mark columns `updatable = false`.

---

## 6. SERVICE IMPLEMENTATION (`OrderPaymentLedgerService`)
- **Implemented (internal transactional core, no HTTP controllers exposed):**
  - `recordManualCollection` (`CASH`, `MANUAL_UPI`, `CARD_POS`)
  - `recordCorrectionReversal` (cashier mistake contra-entry)
  - `createRefundRequest` (obligation/approval with capacity reservation)
  - `executeRefund` (full or partial execution against `order_refund_requests`)
  - `markRefundFailed` & `cancelRefundRequest`
  - `recordPriceAdjustment` (sequential payable modification + open intent cancellation)
  - `getOrderFinancialSummary`, `computeAvailableCollectionCapacity`, `recomputeAndPersistFinancialStatus`

---

## 7. FINANCIAL FORMULAS IMPLEMENTED
- $C_{\text{settled}} = C_{\text{gross}} - C_{\text{reversed}}$
- $C_{\text{net}} = C_{\text{settled}} - R_{\text{settled}}$
- $B_{\text{due}} = \max(0, A_{\text{payable}} - C_{\text{settled}})$ (never includes pending intents)
- $O_{\text{refund}} = \sum \text{requested\_amount}$ on `order_refund_requests` (`APPROVED`, `PROCESSING`, `PARTIALLY_SETTLED`, `SETTLED`)
- $R_{\text{pending}} = \sum \max(0, r.\text{requested\_amount} - \text{settled\_on\_}r)$ for active requests (`APPROVED`, `PROCESSING`, `PARTIALLY_SETTLED`)
- Financial status projection supports all 9 states (`UNCOLLECTED`, `PARTIALLY_COLLECTED`, `SETTLED`, `REFUND_PENDING`, `PARTIALLY_REFUNDED`, `REFUNDED`, `FINANCIALLY_VOID`, `FINANCIALLY_CLOSED`, `RECONCILIATION_REQUIRED`), preserving `RECONCILIATION_REQUIRED` whenever unresolved discrepancies or excess amounts exist.

---

## 8. REFUND / REVERSAL CAPACITY & ORDER-LEVEL CONTROLS
- Enforced without double counting:
  `settled_reversals + settled_refunds + remaining_active_reservations <= original_collection.amount`
- Manual collections are strictly rejected when `amount > B_due` or when `orderStatus == CANCELLED`.
- Excess collections (e.g., from future gateway captures or downward price adjustments) trigger `hasDiscrepancy = true` and `financialStatus = RECONCILIATION_REQUIRED`.

---

## 9. PRICE ADJUSTMENT IMPLEMENTATION
- Sequential `sequence_no` (`UNIQUE (order_id, sequence_no)`), `net_change = adjusted_payable - previous_payable`, `adjusted_payable >= 0`.
- Rejects `COMPLETED` or `FINANCIALLY_CLOSED` orders; restricts `CANCELLED` orders to `CANCELLATION_SETTLEMENT`.
- Saves `OrderPriceAdjustment` before mutating `order.totalAmount` so PostgreSQL trigger `trg_opa_chain` validates `previous_payable == orders.total_amount` before `@Version` increments.

---

## 10. LOCKING & IDEMPOTENCY
- Canonical lock order: `orders` (`findByIdAndShopIdWithLock`) → `order_payment_transactions` (`findByIdAndOrderIdAndShopIdWithLock`) → `order_refund_requests` (`findByIdAndOrderIdAndShopIdWithLock`).
- Required `idempotency_key` (`UNIQUE`) on manual collections, correction reversals, refund requests, and refund executions.

---

## 11. POSTGRESQL TRIGGERS (`V60`)
- `fn_ledger_immutable` (`trg_opt_immutable`, `trg_opa_immutable`): blocks `UPDATE` and `DELETE` on `order_payment_transactions` and `order_price_adjustments`.
- `fn_enforce_collection_capacity` (`trg_opt_capacity`): enforces collection & refund-request ceilings on `BEFORE INSERT` without double-counting `NEW.refund_request_id`.
- `fn_enforce_refund_request_capacity` (`trg_orr_capacity`): enforces reservation ceiling on `order_refund_requests` `INSERT`/`UPDATE`.
- `fn_enforce_price_adjustment_chain` (`trg_opa_chain`): validates `previous_payable` and consecutive `sequence_no`.

---

## 12. TEST & BUILD RESULTS (EXACT OBSERVED OUTPUTS)

### Executed & Passed (`BUILD SUCCESS`):
- **`mvn test "-Dtest=OrderPaymentLedgerServiceTest,Slice1CustomerPaymentContainmentTest,CustomerPaymentControllerTest,StageCPaymentAndSubscriptionTest,WebhookControllerIntegrationTest"`**:
  - **Tests run: 72, Failures: 0, Errors: 0, Skipped: 0**
  - Includes **6/6** unit tests in `OrderPaymentLedgerServiceTest` (partial advance, overpayment rejection, idempotency replay, correction reversal vs refund formulas, partial refund capacity without double counting, price adjustment + open intent cancellation).
  - Executed **Flyway V60** cleanly against local PostgreSQL (`jdbc:postgresql://localhost:5432/cake_platform`) and passed **Hibernate `ddl-auto: validate`** across all 5 new ledger entities and `Order.java`.
- **Backend Compilation**: 385 main source files and 131 test source files compiled cleanly with 0 errors.

### Implemented but Blocked on Docker Daemon (`Not Executed`):
- **`RetailPaymentLedgerPostgresIntegrationTest`** (Testcontainers `postgres:16-alpine` integration & `CountDownLatch` concurrency suite):
  - **Status:** Implemented and compiled (`test-compile` passed), **NOT EXECUTED** because Docker Desktop daemon is currently stopped (`open //./pipe/dockerDesktopLinuxEngine: The system cannot find the file specified`).
  - **Action Required:** Start Docker Desktop and run `mvn test "-Dtest=RetailPaymentLedgerPostgresIntegrationTest"` to verify the PostgreSQL trigger rejection and `CountDownLatch` concurrency assertions in an isolated disposable container.

---

## 13. DEFERRED FUNCTIONALITY (OUT OF SCOPE FOR SLICE 2B)
- Legacy payment backfill & dry-run reconciliation (Slice 2C).
- Owner-facing HTTP payment APIs (`OwnerOrderPaymentController`) & Daily Operations KPI activation (Slice 2C).
- Frontend ledger UI (`OrderDetailsModal`, `DailyKpiGrid`) (Slice 2D).
- Bakery-owned gateway credentials (`shop_payment_configs`) & direct storefront checkout (Slice 3).

---

## 14. CONFIRMATION
- **No frontend files** were modified.
- **No subscription billing** or **customer online-payment containment** behavior was altered.
- **No production / Supabase database** was touched.
- **No deployment, git commit, or git push** was performed.
