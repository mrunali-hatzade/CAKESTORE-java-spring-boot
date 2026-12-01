# CakeStore — Phase 2.10.9O.1: Refund Lifecycle Architecture Discovery & Policy Definition Report

---

## 1. Executive Summary

CakeStore SaaS has completed its financial integrity foundation and verification phases (Migrations V60–V62, Phases 2.10.8L–2.10.8N.2R), achieving **`PASSED — VERIFIED`** status. The platform features an immutable retail payment ledger where collections, correction reversals, and price adjustments are strictly audited, pessimistic order locking prevents concurrent race conditions, and negative period collections are accurately preserved in revenue analytics without artificial zero-clamping.

This phase—**Phase 2.10.9O.1**—is a **strictly read-only architectural discovery and policy definition exercise**. Its mandate is to rigorously inspect CakeStore's existing backend, database constraints, Razorpay gateway integration, webhook architecture, and frontend interfaces to establish an implementation-ready refund architecture prior to executing any code or database schema modifications.

### Key Discovery Findings
1. **Database & Ledger Foundation is Already Robust**: The database schema in migration `V60__retail_payment_ledger_foundation.sql` already created the authoritative table `order_refund_requests` and established append-only `REFUND` transaction support in `order_payment_transactions`. Triggers `trg_opt_capacity` and `trg_orr_capacity` enforce mathematical refund reservation limits at the database engine level, preventing cumulative refunds and unexecuted reservations from exceeding the original collection amount.
2. **Core Ledger Service Methods Exist but Lack External Gateway Orchestration**: `OrderPaymentLedgerService` provides working methods for `createRefundRequest`, `executeRefund`, `markRefundFailed`, `cancelRefundRequest`, and `computeAvailableCollectionCapacity`. However, these are strictly domain/ledger primitives. There is **no Razorpay refund API client integration**, no refund webhook event listeners (`refund.created`, `refund.processed`, `refund.failed`), no refund authorization API endpoints, and no dedicated customer or owner refund management workflows.
3. **Legacy Mutation Leak in Frontend**: In `frontend_v2/components/owner/OrderDetailsModal.tsx`, the UI allows owners to select "Record Manual Refund" via `PATCH /api/owner/orders/{id}/payment-status` with `paymentStatus: "REFUNDED"`. In Phase 2.10.8M, `OrderService.updatePaymentStatus` was secured to explicitly reject `paymentStatus: "REFUNDED"` (`IllegalArgumentException: Manual refund status mutation is not permitted`), causing owner clicks on this frontend button to fail with a runtime exception.
4. **Order Cancellation Does Not Trigger Automatic Refunds**: In `OrderService.updateOrderStatus` and `WebhookController`, cancelling an order does not disburse funds or create refund requests automatically. Furthermore, if a customer payment captures on an already-cancelled order, the payment is recorded in the ledger with `reconciliations.status = 'DISCREPANCY'` and `financial_status = 'RECONCILIATION_REQUIRED'`, leaving refunding to manual administrative resolution.

---

## 2. Repository & Environment Confirmation

- **Repository Root**: `D:\PROJECTS\CAKE SAAs1`
- **Active Branch**: `development`
- **Git State**: Clean working tree safety confirmed; all pre-existing uncommitted changes across backend services and tests preserved untouched.
- **Safety Boundaries Observed**:
  - No database migrations created.
  - No backend or frontend code modified.
  - No git commits or branches created.
  - Zero live Razorpay API calls or network requests initiated.
  - Zero destructive SQL statements executed.

---

## 3. Existing Refund Infrastructure Discovery

### 3.1 Backend Discovery

#### A. Ledger Domain Entities & Repositories
- **`OrderRefundRequest`** ([OrderRefundRequest.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderRefundRequest.java)):
  - Entity mapped to table `order_refund_requests`.
  - Fields: `id`, `refundRef` (unique `RFD-...`), `order` (ManyToOne, lazy), `shop` (ManyToOne, lazy), `originalCollectionId` (Long), `currency` (default INR), `requestedAmount` (BigDecimal 12,2), `refundMethod` (`GATEWAY_REFUND`, `CASH`, `MANUAL_UPI`), `status` (`REQUESTED`, `APPROVED`, `PROCESSING`, `PARTIALLY_SETTLED`, `SETTLED`, `FAILED`, `CANCELLED`), `reason`, `failureMessage`, `approvedByUser` (ManyToOne User), `idempotencyKey` (unique), timestamps.
- **`OrderRefundRequestRepository`** ([OrderRefundRequestRepository.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderRefundRequestRepository.java)):
  - Contains `findByIdAndOrderIdAndShopIdWithLock(Long id, Long orderId, Long shopId)` with `LockModeType.PESSIMISTIC_WRITE`.
  - Queries active requests by collection (`findByOriginalCollectionIdAndStatusIn`) and order (`findByOrderIdAndShopIdAndStatusIn`).
- **`OrderPaymentTransaction`** ([OrderPaymentTransaction.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentTransaction.java)):
  - Immutable append-only ledger transaction entity.
  - Supports `entryType = 'REFUND'`. Requires `originalCollectionId` and optional `refundRequestId`.
  - Captures `gatewayRefundId`, `externalReference`, `provenance` (`VERIFIED_GATEWAY` or `MANUAL_RECORDED`), `collectionPurpose = 'REFUND_DISBURSAL'`.
- **`OrderPaymentLedgerService`** ([OrderPaymentLedgerService.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentLedgerService.java)):
  - **`createRefundRequest`** (lines 188–242): Locks order and original collection. Validates `entryType == 'COLLECTION'`. If `autoApprove = true`, validates requested amount against `computeAvailableCollectionCapacity`. Persists request in `APPROVED` or `REQUESTED` status. Recomputes order `financial_status`.
  - **`executeRefund`** (lines 250–323): Follows canonical lock order: `1. Order -> 2. Original Collection -> 3. Refund Request`. Verifies request is in `APPROVED`, `PROCESSING`, `PARTIALLY_SETTLED`, or `FAILED`. Enforces remaining approved request capacity (`remainingOnReq`). Appends immutable `REFUND` transaction row to `order_payment_transactions`. Updates request status to `SETTLED` or `PARTIALLY_SETTLED`. Recomputes order `financial_status`.
  - **`markRefundFailed`** (lines 329–341): Updates request status to `FAILED` with `failureMessage`. Does not append financial ledger entry. Recomputes `financial_status`.
  - **`cancelRefundRequest`** (lines 348–360): Updates status to `CANCELLED`, releasing capacity reservation. Forbids cancelling if any partial executions already settled.
  - **`computeAvailableCollectionCapacity`** (lines 435–452): Calculates `collection.amount - (settledUsed + activeReserved)`.

#### B. Gateway & Webhook Infrastructure
- **`RazorpayService`** ([RazorpayService.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/RazorpayService.java)):
  - Handles customer order signature verification, subscription orders, and webhook signature verification (`verifyWebhookSignature`).
  - **Missing**: No method exists to initiate refunds with Razorpay API (e.g. `razorpayClient.payments.refund(...)` or `razorpayClient.refunds.fetch(...)`).
- **`WebhookController`** ([WebhookController.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/order/controller/WebhookController.java)):
  - Validates webhook signatures and stores event IDs in `webhook_events` for replay protection.
  - Handles `payment.captured` and `payment.failed`.
  - **Missing**: No handling for refund webhooks (`refund.created`, `refund.processed`, `refund.failed`, `refund.speed_changed`).
- **`RazorpayWebhookController`** ([RazorpayWebhookController.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/controller/RazorpayWebhookController.java)):
  - Returns `410 GONE` for legacy v2 route.

#### C. Order Management & Authorization
- **`OrderService`** ([OrderService.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/order/service/OrderService.java)):
  - `updateOrderStatus`: Manages state machine transitions (`NEW -> CONFIRMED -> PREPARING -> READY -> COMPLETED / CANCELLED`). Does not trigger financial refund on cancellation.
  - `updatePaymentStatus`: Strictly contained in Phase 2.10.8M. Forbids manual transition to `REFUNDED` (`IllegalArgumentException`).
- **`OwnerPaymentController`** ([OwnerPaymentController.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/controller/OwnerPaymentController.java)):
  - Handles SaaS platform subscription payments and billing history. Does not expose customer order payment or refund operations.
- **`CustomerPaymentController`** ([CustomerPaymentController.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/controller/CustomerPaymentController.java)):
  - Contains verified gateway collection verification and customer order initiation. Does not expose customer refund requests or refund tracking.

### 3.2 Database Discovery (Migrations V60–V62)

1. **Table `order_refund_requests`** (V60, lines 115–141):
   - Fully indexed and constrained with foreign keys referencing `orders(id, shop_id)` and composite FK referencing `order_payment_transactions(id, order_id, shop_id, currency, expected_orig_entry_type)`.
   - Check constraint `chk_orr_method`: `IN ('GATEWAY_REFUND', 'CASH', 'MANUAL_UPI')`.
   - Check constraint `chk_orr_status`: `IN ('REQUESTED', 'APPROVED', 'PROCESSING', 'PARTIALLY_SETTLED', 'SETTLED', 'FAILED', 'CANCELLED')`.
2. **Table `order_payment_transactions`** (V60, lines 59–112):
   - Check constraint `chk_opt_entry_type`: `IN ('COLLECTION', 'REFUND', 'CORRECTION_REVERSAL')`.
   - Check constraint `chk_opt_refund_req_type`: `refund_request_id IS NULL OR entry_type = 'REFUND'`.
   - Check constraint `chk_opt_linkage`: `(entry_type IN ('REFUND', 'CORRECTION_REVERSAL') AND original_collection_id IS NOT NULL) OR (entry_type = 'COLLECTION' AND original_collection_id IS NULL)`.
   - Partial unique index `uq_opt_provider_refund` on `(gateway_provider, gateway_refund_id)` where `gateway_refund_id IS NOT NULL AND entry_type = 'REFUND'`.
3. **Immutability & Database Triggers** (V60, lines 219–363):
   - `trg_opt_immutable`: Blocks `UPDATE` or `DELETE` on `order_payment_transactions`.
   - `trg_opt_capacity` (`fn_enforce_collection_capacity`): Enforces that on insertion of `REFUND` or `CORRECTION_REVERSAL`, cumulative consumed capacity + active reservations on other refund requests cannot exceed `original_collection.amount`.
   - `trg_orr_capacity` (`fn_enforce_refund_request_capacity`): Enforces that reserving capacity on `order_refund_requests` (`INSERT` or `UPDATE` of `requested_amount`, `status`) cannot exceed original collection capacity.

### 3.3 Frontend Discovery

- **`frontend_v2/components/owner/OrderDetailsModal.tsx`**:
  - Contains a legacy action button: `Record Manual Refund (₹...)` which calls `onUpdatePaymentStatus(order.id, 'REFUNDED')`.
  - Also contains a status dropdown for COD orders including option `REFUNDED`.
  - **Issue Identified**: Both actions invoke `PATCH /api/owner/orders/{id}/payment-status` with `paymentStatus: "REFUNDED"`, which is intentionally rejected by the backend with HTTP 400 (`IllegalArgumentException`).
- **`frontend_v2/types/order.ts`**:
  - `Order.paymentStatus` includes `'REFUNDED'`. `Order.financialStatus` is currently missing from the TypeScript interface.
- **Customer Storefront**:
  - `StorefrontTrackOrderTab.tsx` displays order tracking and status badges but has no refund request or refund status tracking components.

---

## 4. Existing Refund Capability Matrix

| Capability | Existing Implementation | Source Location | Status | Gap |
|---|---|---|---|---|
| **Refund request persistence** | JPA entity `OrderRefundRequest` & table `order_refund_requests` | `OrderRefundRequest.java`, `V60__retail_payment_ledger_foundation.sql:115` | **IMPLEMENTED** | Schema and entity complete; needs API wiring. |
| **Refund amount validation** | Scale normalization, positive check, capacity ceiling | `OrderPaymentLedgerService.java:208,220` | **IMPLEMENTED** | Core validation complete. |
| **Refund eligibility calculation** | `computeAvailableCollectionCapacity` and `computeSummaryInternal` | `OrderPaymentLedgerService.java:435,454` | **IMPLEMENTED** | Computes available collection capacity minus active reservations. |
| **Partial refunds** | Supported by execution against request and original collection | `OrderPaymentLedgerService.java:246-323` | **IMPLEMENTED** | Database and ledger handle partial amounts cleanly. |
| **Multiple refunds per payment** | Supported up to original collection amount | `OrderPaymentLedgerService.java:280-285` | **IMPLEMENTED** | Supported; triggers prevent cumulative over-refunds. |
| **Refund capacity enforcement** | PostgreSQL triggers + Java pre-checks | `V60:238-363`, `OrderPaymentLedgerService.java:220,282` | **IMPLEMENTED** | Dual enforcement (Java application layer + DB trigger). |
| **Online refund initiation** | None | `RazorpayService.java` | **NOT IMPLEMENTED** | No gateway call to `razorpayClient.payments.refund`. |
| **Razorpay refund API integration** | None | `RazorpayService.java` | **NOT IMPLEMENTED** | Gateway client method missing. |
| **Refund gateway identifiers** | Column `gateway_refund_id` and unique index | `V60:81,161`, `OrderPaymentTransaction.java:78` | **IMPLEMENTED** | Supported in schema and ledger entity; needs gateway populator. |
| **Refund webhook processing** | None | `WebhookController.java` | **NOT IMPLEMENTED** | Webhook handles only `payment.captured` and `payment.failed`. |
| **Refund idempotency** | Unique `idempotency_key` on both requests and transactions | `V60:83,129`, `OrderPaymentLedgerService.java:199,260` | **IMPLEMENTED** | Enforced at DB and application layer. |
| **Duplicate refund prevention** | Unique index `uq_opt_provider_refund` + idempotency keys | `V60:161`, `OrderPaymentTransactionRepository.java` | **IMPLEMENTED** | Unique constraints prevent duplicate gateway refund entries. |
| **Refund failure handling** | `markRefundFailed` updates request status to `FAILED` | `OrderPaymentLedgerService.java:329-341` | **PARTIAL** | Primitive exists; no webhook or gateway failure mapping. |
| **Refund retries** | State `FAILED` can be re-executed | `OrderPaymentLedgerService.java:276` | **PARTIAL** | Method accepts `FAILED` requests, but no retry policy/API exists. |
| **Owner refund authorization** | `ShopAccessValidator` tenant checks | `ShopAccessValidator.java` | **PARTIAL** | Tenant validator exists, but no owner refund endpoints exist. |
| **Customer refund requests** | Status `REQUESTED` in request table | `V60:140`, `OrderRefundRequest.java:54` | **PARTIAL** | Schema allows `REQUESTED`, but no customer endpoint exists. |
| **Owner refund approval** | Method accepts `autoApprove = false` | `OrderPaymentLedgerService.java:197,234` | **PARTIAL** | Primitive supports approval, but no dedicated `approveRefundRequest` method or endpoint exists. |
| **Offline refunds** | Method `executeRefund` supports `CASH` and `MANUAL_UPI` | `OrderPaymentLedgerService.java:287-289` | **PARTIAL** | Ledger supports offline execution, but no owner workflow API exists. |
| **Refund audit history** | `ActivityLoggerService` | `ActivityLoggerService.java` | **PARTIAL** | Logger exists, but no refund event types currently logged. |
| **Refund reconciliation** | Table `order_payment_reconciliations` | `V60:166-181` | **PARTIAL** | Reconciliation table exists; no automated refund discrepancy checks. |
| **Refund notifications** | `NotificationService`, `EmailService`, `SmsService` | `WebhookController.java:534` | **PARTIAL** | Notification services exist; no refund notification templates. |
| **Ledger refund entries** | Append-only `REFUND` transaction recording | `OrderPaymentLedgerService.java:290-310` | **IMPLEMENTED** | Tested and verified in Phase 2.10.8N.2R. |
| **Analytics treatment of refunds** | Deducted in Net Collections; negative period flow preserved | `AnalyticsService.java`, `OwnerDashboardService.java` | **IMPLEMENTED** | Verified in Phase 2.10.8N.2R (117/117 tests passing). |
| **Tenant isolation** | Composite keys `(order_id, shop_id)` and lock checks | `V60:133`, `OrderPaymentLedgerService.java:211,270` | **IMPLEMENTED** | Rigid multi-tenant isolation enforced in DB and JPA. |
| **Concurrent refund protection** | Pessimistic locking: `Order -> Collection -> RefundRequest` | `OrderPaymentLedgerService.java:211,269-274` | **IMPLEMENTED** | Canonical lock order eliminates deadlocks and race conditions. |

---

## 5. Refund Business Policy Proposal

### 5.1 Confirmed Existing Policies (from Code)
1. **Ledger Immutability**: Historical collection transactions are never modified or deleted when a refund occurs. Refunds are recorded as separate, append-only `REFUND` transactions linked to the original collection via `original_collection_id` (`V60:220`).
2. **Capacity Reservation**: When a refund request is in `APPROVED`, `PROCESSING`, or `PARTIALLY_SETTLED`, its unexecuted amount is reserved against the original collection, reducing the refundable capacity available to other requests (`V60:268,337`).
3. **Pessimistic Hierarchical Locking**: Every refund write operation must acquire locks in canonical order:
   $$\text{Order (PESSIMISTIC\_WRITE)} \longrightarrow \text{Original Collection (PESSIMISTIC\_WRITE)} \longrightarrow \text{Refund Request (PESSIMISTIC\_WRITE)}$$
   This prevents concurrent double-spend and database deadlocks ([OrderPaymentLedgerService.java:268-275](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentLedgerService.java#L268-L275)).
4. **No Direct Mutation of Payment Status**: Changing an order's payment status to `REFUNDED` via generic order update endpoints is strictly forbidden ([OrderService.java:176](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/order/service/OrderService.java#L176)).
5. **No Refund Without Captured Collection**: A refund request or transaction cannot be created against an uncollected balance or pending intent. It must reference an existing `COLLECTION` transaction ([OrderPaymentLedgerService.java:214](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentLedgerService.java#L214)).

### 5.2 Proposed Policies

#### Policy 1: Refund Eligibility by Payment Method
* **Online Gateway Payments (`ONLINE_GATEWAY`)**:
  * Default refund route must be `GATEWAY_REFUND` through the same Razorpay payment ID.
  * In edge cases where gateway refund is impossible (e.g. gateway window expired, customer bank account closed), the owner may initiate an offline refund (`CASH` or `MANUAL_UPI`) only with an explicit override reason and administrative audit logging.
* **Offline Payments (`CASH`, `MANUAL_UPI`, `CARD_POS`)**:
  * Must only be refunded via offline methods (`CASH` or `MANUAL_UPI`). Gateway refund is prohibited.
* **COD Orders**:
  * Refund is strictly prohibited if the order is uncollected (`financial_status = 'UNCOLLECTED'`).
  * If COD was collected and recorded as `PAID` / `SETTLED`, refund is permitted up to the collected amount via `CASH` or `MANUAL_UPI`.

#### Policy 2: Refund Types & Boundaries
* **Full Refund**: Refund amount equals the total remaining refundable capacity of the collection(s).
* **Partial Refund**: Refund amount is strictly less than the available refundable capacity. Multiple partial refunds are permitted until capacity reaches zero.
* **Orders with Price Adjustments**:
  * If price was reduced downwards (e.g. discount applied after payment, item removed), the difference forms an `excessAmount` (`settledCollections - payable`). A refund of this excess amount is permitted without cancelling the order.
  * If price was adjusted upwards, refundable balance remains strictly bounded by actual collections, not the new higher payable amount.
* **Cancelled Orders**:
  * If an order is `CANCELLED` and has captured collections (`settledCollections > 0`), the entire collected balance is eligible for refund.

#### Policy 3: Separation of Lifecycle States (Order Status vs. Financial Status)
* Cancelling an order updates `orderStatus = 'CANCELLED'`. It **does not automatically disburse funds or record a refund transaction**.
* The financial state transitions to:
  * `FINANCIALLY_VOID` if no funds were ever collected.
  * `REFUND_PENDING` if an approved refund request is awaiting execution.
  * `REFUNDED` if settled refunds equal settled collections.
  * `RECONCILIATION_REQUIRED` if a payment was captured after cancellation without an approved refund.

### 5.3 Open Policy Decisions Requiring Approval

1. **Customer Self-Service Refund Requests**:
   * *Option A (Recommended)*: Customer can submit a refund request from the storefront order tracking page only while the order is in `NEW` or `PENDING_PAYMENT` (or if cancelled by the store). Requests require Owner approval.
   * *Option B*: Customer cannot request refunds online; all refund discussions happen offline/via WhatsApp, and only the Owner can initiate a refund.
2. **Auto-Refund on Store-Initiated Cancellation**:
   * *Option A*: When a bakery owner cancels a `PAID` order before preparation begins (`NEW` or `CONFIRMED`), the system automatically initiates a full gateway refund.
   * *Option B (Recommended for Financial Safety)*: Cancellation marks the order as `CANCELLED` and flags it as "Refund Required", requiring the owner to explicitly review and click "Initiate Gateway Refund". This protects against unintended automated disbursements if custom preparation costs were already incurred.
3. **Super Admin Financial Intervention**:
   * *Option A (Recommended)*: Super Admin has read-only audit visibility across all tenant refunds. Only the Shop Owner has authority to disburse funds from their bakery account.
   * *Option B*: Super Admin can force-initiate refunds in dispute resolution cases.

---

## 6. Refund Lifecycle State Machine

```mermaid
stateDiagram-v2
    [*] --> REQUESTED: Customer requests refund\n(or Owner drafts)
    [*] --> APPROVED: Owner initiates direct refund
    REQUESTED --> APPROVED: Owner approves request
    REQUESTED --> REJECTED: Owner rejects request
    REQUESTED --> CANCELLED: Customer cancels request
    
    APPROVED --> PROCESSING: Online refund initiated with Razorpay\n(or Offline payout started)
    APPROVED --> CANCELLED: Owner cancels before dispatch
    
    PROCESSING --> SUCCEEDED: Gateway webhook: refund.processed\n(or Owner confirms cash receipt)
    PROCESSING --> FAILED: Gateway webhook: refund.failed\n(or Gateway API rejects call)
    
    FAILED --> PROCESSING: Retry initiated (new idempotency key)
    FAILED --> CANCELLED: Abandoned by owner
    
    SUCCEEDED --> [*]: Immutable REFUND transaction\nrecorded in ledger
    REJECTED --> [*]: Capacity reservation released
    CANCELLED --> [*]: Capacity reservation released
```

### State Transition Matrix

| Current State | Target State | Permitted Actor | Trigger / Condition | Ledger / Capacity Effect |
|---|---|---|---|---|
| *None* | `REQUESTED` | Customer / Owner | Customer requests cancellation/refund via tracking page | No capacity reserved yet; flagged for owner review. |
| *None* | `APPROVED` | Owner | Owner initiates refund with reason | Capacity **reserved** against original collection (`trg_orr_capacity`). |
| `REQUESTED` | `APPROVED` | Owner | Owner reviews and accepts customer request | Capacity **reserved** against original collection. |
| `REQUESTED` | `REJECTED` | Owner | Owner rejects customer request with explanation | No financial impact. Request closed. |
| `REQUESTED` | `CANCELLED` | Customer | Customer withdraws request before owner approval | No financial impact. Request closed. |
| `APPROVED` | `PROCESSING` | System / Gateway | Gateway refund call accepted by Razorpay API | Capacity remains reserved. Status reflects in-flight payout. |
| `APPROVED` | `CANCELLED` | Owner | Owner cancels before dispatching refund | Capacity **reservation released**. |
| `PROCESSING` | `SUCCEEDED` | System (Webhook) | Webhook `refund.processed` verified | Appends immutable `REFUND` transaction (`trg_opt_capacity`). Request marked `SETTLED`. |
| `PROCESSING` | `FAILED` | System (Webhook/API) | Gateway returns error or webhook `refund.failed` | Capacity remains reserved until retried or cancelled. Failure recorded in `failure_message`. |
| `FAILED` | `PROCESSING` | Owner / System | Owner triggers retry after correcting bank/account issue | Re-dispatches to gateway. |
| `FAILED` | `CANCELLED` | Owner | Owner abandons gateway route (e.g. settles offline instead) | Capacity reservation released. |

---

## 7. Online Refund Architecture (Razorpay Integration)

### 7.1 Two-Phase Execution Model: Initiation vs. Settlement
A fundamental flaw in naive refund implementations is treating an HTTP 200 from a gateway refund API as proof that the refund settled. In reality, Razorpay processes refunds asynchronously through banking rails (which may take minutes to several business days, or fail if the customer's account is closed/frozen).

**Architectural Principle**:
1. **Phase 1 (Initiation)**: Calling Razorpay Refund API only transitions `OrderRefundRequest` to `PROCESSING` and stores `gateway_refund_id` (e.g. `rfnd_xxx`). **No financial transaction is added to `order_payment_transactions` at this stage.**
2. **Phase 2 (Settlement)**: Only when Razorpay delivers a cryptographically verified webhook `refund.processed` does `OrderPaymentLedgerService.executeRefund` record the immutable `REFUND` transaction in the ledger.

### 7.2 Webhook Processing & Replay Protection
- **Events to Support**:
  - `refund.processed`: Confirms settlement. Invokes `executeRefund`, appending immutable `REFUND` transaction and updating request status to `SETTLED`.
  - `refund.failed`: Invokes `markRefundFailed`. Records gateway error reason. Emits alerts to owner.
  - `refund.created`: (Optional audit) Confirms gateway awareness.
- **Security & Replay Guard**:
  - Webhook signature checked via `razorpayService.verifyWebhookSignature(rawPayload, signatureHeader)`.
  - Event ID stored in `webhook_events` table within the same transaction to guarantee deduplication.
  - Gateway refund ID deduplication enforced by DB unique index `uq_opt_provider_refund` on `(gateway_provider, gateway_refund_id)`.

---

## 8. Offline Refund Architecture

For cash, POS, or manual UPI payments (and gateway override scenarios):
1. **Initiation**: Owner clicks "Record Offline Refund" in Owner Dashboard, entering:
   - Original Collection ID
   - Refund Amount (bounded by available collection capacity)
   - Method (`CASH` or `MANUAL_UPI`)
   - Mandatory Reason and optional External Reference (e.g. UPI UTR number or cash voucher ID)
2. **Execution & Settlement**:
   - Because offline transactions do not rely on asynchronous webhooks, the owner's confirmation immediately records the immutable `REFUND` transaction in `order_payment_transactions` with `provenance = 'MANUAL_RECORDED'`, `paymentMethod = 'CASH' | 'MANUAL_UPI'`, and `collectionPurpose = 'REFUND_DISBURSAL'`.
   - The associated `OrderRefundRequest` is atomically created and marked `SETTLED`.
   - Action is logged in `activity_log` with the owner's user ID.

---

## 9. Ledger Integrity & Financial Semantics

### 9.1 Mathematical Formulation of Refundable Balance
For any given order $i$ belonging to shop $s$:
$$\text{Settled Collections } (C_{\text{settled}}) = \sum \text{COLLECTION} - \sum \text{CORRECTION\_REVERSAL}$$
$$\text{Settled Refunds } (R_{\text{settled}}) = \sum \text{REFUND}$$
$$\text{Net Collections } (C_{\text{net}}) = C_{\text{settled}} - R_{\text{settled}}$$
$$\text{Active Reserved Obligations } (R_{\text{reserved}}) = \sum_{r \in \text{ActiveReqs}} \max(0, \text{requestedAmount}_r - \text{settledAmount}_r)$$
$$\text{Available Refund Capacity on Collection } j = \text{Amount}_j - \text{ConsumedSettled}_j - \text{ActiveReserved}_j$$

### 9.2 Analytics Interaction
- **Gross Collections**: Unchanged by refunds.
- **Settled Refunds**: Aggregated as a distinct financial line item in dashboards.
- **Net Collections**: Computed as $\text{Gross} - \text{Reversals} - \text{Settled Refunds}$.
- **Negative Net Period Flow**: Fully supported. If refunds in a period exceed collections, period net revenue legitimately reflects a negative number, as verified in Phase 2.10.8N.2R.
- **GMV**: Not decreased by post-fulfillment refunds (GMV reflects gross order volume); cancellation refunds before fulfillment reduce realized GMV.

---

## 10. Failure, Security & Concurrency Analysis

| Failure Scenario | Risk Description | Proposed Prevention Strategy | Recovery / Remediation |
|---|---|---|---|
| **Duplicate refund request** | Owner double-clicks refund button; two identical requests sent | Client passes UUID `idempotencyKey`. Unique constraint on `order_refund_requests.idempotency_key` drops duplicate | Return existing refund request entity. |
| **Concurrent partial refunds** | Two owners or owner + webhook attempt to refund the same collection simultaneously | Hierarchical pessimistic locking (`Order` $\to$ `Collection` $\to$ `RefundRequest`). PostgreSQL trigger `trg_opt_capacity` | Second transaction blocks, then sees reduced capacity and fails cleanly if capacity exceeded. |
| **Webhook arrives before API response** | Fast gateway webhook delivers `refund.processed` before initiation HTTP response returns | Webhook handler checks if request exists. If not found, stores webhook event or loads by `gateway_refund_id` with pessimistic lock | Webhook idempotency ensures both paths safely converge on `SETTLED`. |
| **Gateway timeout on refund call** | Network drops while calling Razorpay; unknown if refund created | Query Razorpay API with idempotency key / `payment_id` to inspect status before retrying | If created at gateway, attach `gateway_refund_id` and transition to `PROCESSING`; if not, allow retry. |
| **Customer requests excessive refund** | Malicious client submits refund amount higher than paid amount | Server-side validation against `computeAvailableCollectionCapacity`; DB trigger `trg_orr_capacity` | Rejects with HTTP 400 (`Requested refund exceeds available collection capacity`). |
| **Refund on uncollected COD order** | User attempts to refund order that was delivered but never paid | Check `settledCollections > 0` and `entryType == 'COLLECTION'`. Reject if no collection exists | Blocked by `IllegalArgumentException: Original collection not found`. |
| **Cross-tenant refund access** | Owner of Shop A attempts to approve or view refund of Shop B | `ShopAccessValidator.getShopByOwnerId` + composite query `findByIdAndShopId` on all repositories | Throws `AccessDeniedException` or 404. |
| **Forged refund webhook** | Attacker posts fake `refund.processed` webhook to drain ledger | Cryptographic HMAC-SHA256 signature verification in `RazorpayService.verifyWebhookSignature` | Rejects with HTTP 400; event dropped. |

---

## 11. Proposed API Design (for Phase O.3 / O.7)

### 11.1 Owner Refund Management APIs (`/api/owner/orders/{orderId}/refunds`)
1. **`GET /api/owner/orders/{orderId}/refunds`**
   - **Actor**: `ROLE_SHOP_OWNER`
   - **Purpose**: List all refund requests, status, and settled refund transactions for an order.
   - **Response**: List of `RefundResponseDTO` (id, refundRef, amount, method, status, reason, gatewayRefundId, createdAt, settledAt).
2. **`POST /api/owner/orders/{orderId}/refunds`**
   - **Actor**: `ROLE_SHOP_OWNER`
   - **Purpose**: Initiate a direct refund (online gateway or offline).
   - **Request**: `InitiateRefundRequestDTO` (`originalCollectionId`, `amount`, `refundMethod`, `reason`, `idempotencyKey`).
   - **Response**: `RefundResponseDTO` in status `PROCESSING` (gateway) or `SETTLED` (offline).
3. **`POST /api/owner/orders/{orderId}/refunds/{refundId}/approve`**
   - **Actor**: `ROLE_SHOP_OWNER`
   - **Purpose**: Approve a customer-submitted refund request.
4. **`POST /api/owner/orders/{orderId}/refunds/{refundId}/reject`**
   - **Actor**: `ROLE_SHOP_OWNER`
   - **Request**: `{ "rejectionReason": "..." }`
   - **Purpose**: Reject a customer-submitted refund request.

### 11.2 Customer Storefront Refund APIs (`/api/storefront/orders/{orderNumber}/refund-requests`)
1. **`POST /api/storefront/orders/{orderNumber}/refund-requests`**
   - **Actor**: Customer (authenticated or order token / email match)
   - **Purpose**: Submit a refund request for an eligible order.
   - **Request**: `CustomerRefundRequestDTO` (`amount`, `reason`, `idempotencyKey`).
   - **Response**: `CustomerRefundStatusDTO` in status `REQUESTED`.
2. **`GET /api/storefront/orders/{orderNumber}/refund-status`**
   - **Actor**: Customer
   - **Purpose**: Track status of requested/processed refunds.

---

## 12. Proposed Database Schema Evolution (Flyway V63)

The existing V60 schema is remarkably comprehensive. Only minimal non-breaking augmentations are recommended:

1. **Rejection Tracking in `order_refund_requests`**:
   - `ALTER TABLE order_refund_requests ADD COLUMN IF NOT EXISTS rejection_reason VARCHAR(255);`
   - `ALTER TABLE order_refund_requests ADD COLUMN IF NOT EXISTS rejected_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT;`
2. **Add `REJECTED` to `chk_orr_status`**:
   - Update `chk_orr_status` to include `'REJECTED'` (`REQUESTED, APPROVED, PROCESSING, PARTIALLY_SETTLED, SETTLED, FAILED, CANCELLED, REJECTED`).
3. **Gateway Refund ID on `order_refund_requests`**:
   - `ALTER TABLE order_refund_requests ADD COLUMN IF NOT EXISTS gateway_refund_id VARCHAR(100);`
   - Enables fast lookup when Razorpay refund webhooks arrive referencing `rfnd_xxx`.

---

## 13. Implementation Roadmap (Phase O.2 Onwards)

```mermaid
flowchart TD
    O2[Phase O.2: Domain Foundation & V63 Migration] --> O3[Phase O.3: Owner Refund APIs & Validation]
    O3 --> O4[Phase O.4: Razorpay Gateway Refund Integration]
    O4 --> O5[Phase O.5: Refund Webhooks & Settlement Engine]
    O5 --> O6[Phase O.6: Offline Refund Lifecycle]
    O6 --> O7[Phase O.7: Customer Refund Experience]
    O7 --> O8[Phase O.8: Owner Refund Management UI]
    O8 --> O9[Phase O.9: Refund Analytics & Notifications]
    O9 --> O10[Phase O.10: PostgreSQL Verification Gate]
```

### Detailed Subphase Breakdown

* **Phase O.2 — Refund Domain Foundation & State Machine Enhancement**:
  * Flyway migration V63 (add `rejection_reason`, `gateway_refund_id`, `'REJECTED'` check status).
  * Update `OrderRefundRequest` entity and repository.
  * Implement `approveRefundRequest` and `rejectRefundRequest` in `OrderPaymentLedgerService`.
* **Phase O.3 — Owner Refund Workflow & Validation APIs**:
  * Create `OwnerRefundController` with endpoints for listing, initiating, approving, and rejecting refunds.
  * Enforce `ShopAccessValidator` tenant isolation and canonical pessimistic locking.
* **Phase O.4 — Razorpay Refund Initiation & Gateway Client**:
  * Implement `initiateGatewayRefund` in `RazorpayService`.
  * Handle gateway error mappings, network timeouts, and currency verification.
* **Phase O.5 — Refund Webhooks, Settlement & Ledger Recording**:
  * Extend `WebhookController` to handle `refund.processed` and `refund.failed`.
  * Ensure idempotency via `webhook_events` and DB unique constraints.
  * Wire settlement to `ledgerService.executeRefund`.
* **Phase O.6 — Offline Refund Lifecycle**:
  * Dedicated workflow for `CASH` and `MANUAL_UPI` refunds.
  * Real-time ledger recording with `MANUAL_RECORDED` provenance and audit logging.
* **Phase O.7 — Customer Storefront Refund Experience**:
  * Storefront customer refund request API and status tracking.
* **Phase O.8 — Owner Dashboard Refund UI**:
  * Remediate `OrderDetailsModal.tsx` to remove broken legacy `paymentStatus = 'REFUNDED'` calls.
  * Build dedicated Refund Action Panel with partial refund amount input, reason selector, and live ledger capacity badge.
* **Phase O.9 — Refund Analytics & Notifications**:
  * Add customer email/SMS notifications for refund initiation and settlement.
  * Verify owner dashboard and admin analytics reflect settled refunds.
* **Phase O.10 — PostgreSQL Testcontainers Verification Gate**:
  * Full end-to-end integration test suite on PostgreSQL 16 Testcontainers (`RefundLifecyclePostgresIntegrationTest`).

---

## 14. Risk Assessment & Mitigations

| Risk Level | Risk Description | Failure Impact | Mitigation Strategy |
|---|---|---|---|
| **CRITICAL** | **Over-refund beyond collection capacity** | Financial loss; funds drained from merchant | Database triggers `trg_opt_capacity` and `trg_orr_capacity` strictly enforce collection limits. |
| **CRITICAL** | **Duplicate refund execution from webhook replays** | Double-disbursal of funds to customer | Idempotency keys + unique index `uq_opt_provider_refund` on `(gateway_provider, gateway_refund_id)`. |
| **HIGH** | **Premature ledger settlement on gateway initiation** | Ledger reports funds refunded when bank payout actually failed | Two-phase lifecycle: initiation sets `PROCESSING`; only `refund.processed` webhook records `REFUND` ledger entry. |
| **HIGH** | **Concurrent refund race condition** | Simultaneous requests exceed collection balance | Hierarchical pessimistic locking order: `Order -> Collection -> RefundRequest`. |
| **MEDIUM** | **Broken frontend UI calls legacy mutation endpoint** | Owner clicks "Record Manual Refund" and receives an unhandled error | Phase O.8 UI remediation replacing legacy patch with dedicated refund API. |
| **LOW** | **Customer email notification failure** | Customer unaware of refund progress | Asynchronous non-blocking notification dispatch; never rolls back financial transaction. |

---

## 15. Phase O.2 Readiness & Entry Criteria

- **Gate Status**: **`READY WITH OPEN POLICY DECISIONS`**
- **Architecture Readiness**: The existing database and ledger service primitives provide >75% of the backend domain foundation needed for refunds.
- **Entry Criteria for Phase O.2**:
  1. User/Stakeholder sign-off on the 3 open policy decisions in Section 5.3 (Customer self-service vs. Owner-only, Auto-refund on cancellation vs. Manual review, and Super Admin intervention).
  2. Maintain `development` branch with zero uncommitted code discarded.
  3. All 117 backend tests currently passing must continue to pass throughout Phase O.2.
