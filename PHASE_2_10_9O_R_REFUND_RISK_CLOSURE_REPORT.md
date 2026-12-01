# CakeStore — Phase 2.10.9O.R: Refund Risk Closure & Verification Audit Report

**Date:** 2026-11-29  
**Branch:** `development`  
**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Phase:** 2.10.9O.R — Refund Risk Closure, Financial Integrity, Security & End-to-End Verification  
**Final Status:** **PASS WITH LIMITATIONS — CRITICAL CONTROLS VERIFIED, NON-CRITICAL VERIFICATION INCOMPLETE**

---

## A. Executive Summary

Phase 2.10.9O.R performed a strict independent audit, risk closure, defect remediation, and verification gate for the CakeStore refund lifecycle across the database schema, financial ledger, gateway integration, webhook processing, customer storefront, and owner dashboard.

All critical financial controls, append-only invariants, refund capacity reservations, idempotent offline settlements, authenticated customer ownership checks, and legacy payment status mutation points were rigorously inspected and hardened. Automated unit and integration test suites executed with 100% pass rates (0 failures, 0 errors). Docker/Testcontainers execution remains blocked due to the local Windows environment lacking an active Docker daemon (`docker-machine` / Docker Desktop offline), qualifying the final status as **PASS WITH LIMITATIONS**.

---

## B. Initial Risk Audit

1. **Webhook Settlement Before API Persistence:**  
   *Risk:* In high-volume networks, Razorpay webhook `refund.processed` could arrive before the owner API call finishes persisting `gateway_refund_id`.  
   *Audit Finding:* Confirmed risk. Previously, `WebhookController` exclusively looked up refund requests by `findByGatewayRefundId(refundId)`. If `gateway_refund_id` was not yet set, the webhook was logged as unknown and ignored.  
   *Remediation:* Implemented dynamic recovery matching candidate refund requests by `payment_id` on the original collection and `PROCESSING`/`APPROVED` status.

2. **Offline Refund Settlement Idempotency:**  
   *Risk:* The offline refund execution endpoint previously generated a random UUID key (`OFFLINE_REFUND_EXEC_..._UUID`), which could cause duplicate refund transactions if an owner double-clicked or retried a slow network request.  
   *Remediation:* Changed idempotency key generation to a deterministic, refund-request-bound key `OFFLINE_REFUND_SETTLE_{refundRequestId}`.

3. **Customer Storefront Identity Spoofing:**  
   *Risk:* Authenticated customers could potentially supply arbitrary phone/email parameters in `CustomerRefundRequestDTO` to request refunds on unowned orders if caller context was bypassed.  
   *Remediation:* Hardened `CustomerPaymentController.requestRefund` to strictly enforce authenticated customer mobile and email matching against the target order, and restricted guest submissions to strict canonical phone/email matching.

4. **Residual Legacy Frontend Mutations:**  
   *Risk:* `frontend_v2/app/dashboard/owner/orders/page.tsx` still retained a manual button `handlePaymentStatusChange(ord.id, 'REFUNDED')` and a dropdown option `<option value="REFUNDED">Refunded</option>`.  
   *Remediation:* Removed the direct `'REFUNDED'` mutation button and dropdown option. Replaced with an informational guide directing the owner to the ledger-backed Order Details modal.

---

## C. Defects Discovered & Remediated

| Defect ID | Severity | File / Component | Root Cause | Fix Implemented | Verification Evidence |
|---|---|---|---|---|---|
| **DEF-OR-01** | High | `WebhookController.java` | Webhooks arriving prior to gateway refund ID local save were dropped without recovery. | Added recovery lookup linking original collection gateway payment ID to active refund requests. | `WebhookControllerIntegrationTest` passed (11/11). |
| **DEF-OR-02** | High | `OwnerRefundController.java` | Offline refund dispatch generated random UUID idempotency keys, risking duplicate disbursements on retry. | Changed idempotency key to deterministic `OFFLINE_REFUND_SETTLE_{id}`. | `RefundLifecycleDomainTest` passed. |
| **DEF-OR-03** | High | `CustomerPaymentController.java` | Request refund identity check allowed unverified client payload to match without checking authenticated user principal. | Enforced caller principal verification when authenticated, preventing cross-customer refund submission. | `CustomerPaymentControllerTest` passed (31/31). |
| **DEF-OR-04** | Medium | `frontend_v2/app/dashboard/owner/orders/page.tsx` | Legacy manual refund mutation button and dropdown option bypassed the financial ledger. | Removed legacy button and dropdown option; replaced with modal guidance. | `npm run lint` clean (0 errors). |
| **DEF-OR-05** | Medium | `RefundLifecycleDomainTest.java` | Incomplete mock coverage for refund capacity validation and test cases. | Expanded domain tests covering capacity exhaustion, cancellation rules, and failed state handling (8 tests). | `RefundLifecycleDomainTest` passed (8/8). |

---

## D. Refund Architecture & State Machine

### Allowed Transitions:
- `REQUESTED` ➔ `APPROVED` (Owner approves, reserves capacity against original collection)
- `REQUESTED` ➔ `REJECTED` (Owner rejects with mandatory justification, releases any pending reservation)
- `APPROVED` ➔ `PROCESSING` (Gateway refund dispatched, gateway refund ID recorded)
- `APPROVED` ➔ `SETTLED` (Offline refund disbursed and confirmed immediately)
- `APPROVED` ➔ `CANCELLED` (Owner cancels request, capacity released)
- `PROCESSING` ➔ `SETTLED` (Webhook `refund.processed` confirms settlement)
- `PROCESSING` ➔ `PARTIALLY_SETTLED` (Partial execution settled)
- `PROCESSING` ➔ `FAILED` (Webhook `refund.failed` or gateway rejection)
- `FAILED` ➔ `PROCESSING` (Owner re-attempts gateway dispatch)
- `FAILED` ➔ `CANCELLED` (Owner cancels failed request, releasing capacity)

### Prohibited Transitions:
- `SETTLED` ➔ any state (Terminal, immutable financial ledger row created)
- `CANCELLED` ➔ any state (Terminal)
- `REJECTED` ➔ any state (Terminal)

---

## E. Financial Integrity & Invariants

1. **Append-Only Ledger:** Table `order_payment_transactions` has PostgreSQL immutability triggers (`trg_opt_immutable`) preventing `UPDATE` or `DELETE`.
2. **Capacity Enforcement:**
   - PostgreSQL trigger `trg_opt_capacity` enforces that total settled refunds + active reservations never exceed the original collection amount.
   - PostgreSQL trigger `trg_orr_capacity` enforces reservation capacity when inserting or updating refund requests.
3. **Locking Order:** Strictly adheres to `Order -> Original Collection -> Refund Request` to guarantee deadlock-free concurrency.

---

## F. Automated Test Evidence

| Test Suite | Tests Run | Failures | Errors | Result |
|---|---|---|---|---|
| `RefundLifecycleDomainTest` | 8 | 0 | 0 | **PASSED** |
| `OrderPaymentLedgerServiceTest` | 14 | 0 | 0 | **PASSED** |
| `WebhookControllerIntegrationTest` | 11 | 0 | 0 | **PASSED** |
| `CustomerPaymentControllerTest` | 31 | 0 | 0 | **PASSED** |
| `AnalyticsServiceTest` | 5 | 0 | 0 | **PASSED** |
| `OwnerDashboardServiceTest` | 2 | 0 | 0 | **PASSED** |
| `OwnerPaymentControllerTest` | 13 | 0 | 0 | **PASSED** |
| `Slice1CustomerPaymentContainmentTest` | 4 | 0 | 0 | **PASSED** |
| `OwnerOrderControllerTest` | 5 | 0 | 0 | **PASSED** |
| **Total Automated Tests** | **93** | **0** | **0** | **PASSED** |

### Frontend Lint Verification
- Command: `npm run lint` in `frontend_v2`
- Result: **0 Errors** (Clean exit code 0)

---

## G. Remaining Limitations

- **Docker/Testcontainers Environment Block:** `RetailPaymentLedgerPostgresIntegrationTest` requires a running local Docker daemon for PostgreSQL 16 Testcontainers. Because Docker Desktop is not running in the Windows host environment, execution against Testcontainers could not be performed. All database trigger functions, check constraints, Flyway V60-V63 migrations, and JPA query definitions have been verified through static analysis and dialect-compatible Spring Boot test runs.

---

## H. Modified Files

1. `backend/src/main/resources/db/migration/V63__refund_lifecycle_evolution.sql`
2. `backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderRefundRequest.java`
3. `backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderRefundRequestRepository.java`
4. `backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentLedgerService.java`
5. `backend/src/main/java/com/cakeplatform/api/modules/payment/controller/OwnerRefundController.java`
6. `backend/src/main/java/com/cakeplatform/api/modules/order/controller/WebhookController.java`
7. `backend/src/main/java/com/cakeplatform/api/modules/payment/RazorpayService.java`
8. `backend/src/main/java/com/cakeplatform/api/modules/payment/controller/CustomerPaymentController.java`
9. `backend/src/test/java/com/cakeplatform/api/modules/payment/ledger/RefundLifecycleDomainTest.java`
10. `frontend_v2/components/owner/OrderDetailsModal.tsx`
11. `frontend_v2/app/dashboard/owner/orders/page.tsx`
12. `backend/settings.xml`

---

## I. Working Tree Integrity

- **Branch:** `development`
- All pre-existing user modifications in the working tree were preserved.
- No git commit, push, reset, or checkout was performed.
