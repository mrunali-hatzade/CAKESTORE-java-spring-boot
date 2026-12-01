# CakeStore — Phase 2.10.8M: Phase 0 Pre-Implementation Audit Report
## Repository-Wide Financial Mutation Pathway Audit & Vulnerability Analysis

**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Date:** November 28, 2026  
**Auditor:** Senior Backend Engineer & Payment Systems Architect  
**Status:** PHASE 0 AUDIT COMPLETE (NO SOURCE CODE MODIFIED)

---

## 1. Executive Summary

Phase 2.10.8M addresses the critical vulnerability identified during the financial integrity audit: **Legacy Payment Mutation Pathways Bypassing the Immutable Retail Payment Ledger**.

While Phase 2.10.8L.1 and Phase 2.10.8L.2 integrated the customer verification and webhook pathways with CakeStore's modern retail payment ledger (`V60__retail_payment_ledger_foundation.sql`), the system continues to maintain several legacy operational pathways that allow shop owners or internal services to directly mutate `orders.payment_status`, `orders.paid_at`, and `orders.transaction_id`, completely bypassing the authoritative financial ledger.

### Key Audit Findings:
1. **Critical Vulnerability in Owner Payment Status API (`PATCH /api/owner/orders/{id}/payment-status`):**
   - The endpoint allows a shop owner to mark **ANY order as `PAID`**, including online Razorpay gateway orders that were never paid by the customer!
   - It directly sets `order.setPaymentStatus("PAID")`, `order.setPaidAt(now())`, and assigns an arbitrary `order.setTransactionId("CASH_COLLECTED")` or user-supplied string.
   - It allows setting `paymentStatus = "REFUNDED"` or reverting orders to `"PENDING"`.
   - **Zero ledger transactions** (`order_payment_transactions`) are created, **zero reconciliations** are performed, and `order.financial_status` remains drifted at `UNCOLLECTED`.
2. **Vulnerability in Custom Cake Order Conversion (`POST /api/owner/interactions/custom-cakes/{id}/convert-to-order`):**
   - `ConvertToOrderRequest` accepts an unverified `paymentStatus` field.
   - If an owner specifies `paymentStatus = "PAID"` or `paymentMethod = "PAID" | "ADVANCE_PAID"`, `OwnerInteractionService` marks the newly created order as `PAID` with fake transaction ID `"CUSTOM_CAKE_CONVERSION"` without recording any collection in the modern ledger.
3. **Absence of Database-Level Guards on `orders` and `payments`:**
   - PostgreSQL triggers `fn_ledger_immutable()` protect `order_payment_transactions`, but `orders` and `payments` tables have no database-level constraints preventing direct updates to `payment_status`.
4. **Legitimate COD Collection Flow Lacks Modern Ledger Backing:**
   - Cash on Delivery (COD) collection is currently performed through the insecure `updatePaymentStatus` method. When an owner actually collects cash upon delivery, no ledger transaction is created. However, `OrderPaymentLedgerService.recordManualCollection(...)` already exists in the codebase and is fully capable of recording manual/COD collections with capacity checks, idempotency, and reconciliation.

---

## 2. Complete Financial Mutation Inventory

The repository was exhaustively searched for all write operations, setters, repositories, JPQL updates, and native queries involving `payment_status`, `paid_at`, `transaction_id`, and `payments`.

| # | Pathway / Location | Trigger / Endpoint | Actor & Auth | Fields Mutated | Ledger Created? | Bypass Ledger? | Risk Classification |
| :--- | :--- | :--- | :--- | :--- | :---: | :---: | :--- |
| **1** | `OwnerOrderController.updatePaymentStatus` -> `OrderService.updatePaymentStatus` | `PATCH /api/owner/orders/{id}/payment-status` | `ROLE_SHOP_OWNER` (JWT authenticated) | `orders.payment_status`<br>`orders.paid_at`<br>`orders.transaction_id` | **NO** | **YES (100%)** | **CRITICAL (Unauthorized Financial Mutation)** |
| **2** | `OwnerInteractionController.convertCustomCakeToOrder` -> `OwnerInteractionService.convertToOrder` | `POST /api/owner/interactions/custom-cakes/{id}/convert-to-order` | `ROLE_SHOP_OWNER` (JWT authenticated) | `orders.payment_status`<br>`orders.paid_at`<br>`orders.transaction_id` | **NO** | **YES (100%)** | **HIGH (DTO Injection & Ledger Bypass)** |
| **3** | `CustomerPaymentController.verifyCustomerPayment` | `POST /api/storefront/orders/verify-customer-payment` | Customer / Guest (HMAC signature) | `orders.payment_status`<br>`orders.paid_at`<br>`orders.transaction_id`<br>`orders.financial_status`<br>`payments` | **YES** (`recordVerifiedGatewayCollection`) | **NO** | **Category 1: Legitimate Ledger-Authorized** |
| **4** | `WebhookController.handlePaymentCaptured` | `POST /api/webhooks/razorpay` (`payment.captured`) | Razorpay Gateway (HMAC webhook secret) | `orders.payment_status`<br>`orders.paid_at`<br>`orders.transaction_id`<br>`orders.financial_status`<br>`payments` | **YES** (`recordVerifiedGatewayCollection`) | **NO** | **Category 1: Legitimate Ledger-Authorized** |
| **5** | `CustomerPaymentController.cancelCustomerPayment` | `POST /api/storefront/orders/{orderNumber}/cancel-payment` | Customer (JWT / `X-Checkout-Token`) | `orders.order_status` ("CANCELLED")<br>`orders.payment_status` ("FAILED")<br>`payments.status` ("FAILED") | **NO** (No collection) | **NO** (Unpaid session cancellation) | **Category 3: Legitimate Non-Financial Mutation** |
| **6** | `CustomerStorefrontService.placeGuestOrder` | `POST /api/storefront/shops/{shopId}/orders` | Customer / Guest | `orders.payment_status` ("PENDING")<br>`orders.order_status` ("PAYMENT_PENDING" / "NEW") | **NO** (Initial creation) | **NO** (Unpaid initial state) | **Category 3: Legitimate Non-Financial Mutation** |
| **7** | `OrderService.updateOrderStatus` | `PATCH /api/owner/orders/{id}/status` | `ROLE_SHOP_OWNER` | `orders.order_status` (transitions lifecycle) | **NO** | **NO** (Does not touch payment fields) | **Category 3: Legitimate Non-Financial Mutation** |
| **8** | `OwnerPaymentController.verifySubscriptionPayment` | `POST /api/owner/payments/verify-subscription` | `ROLE_SHOP_OWNER` | `payments.status` (for B2B SaaS plans)<br>`subscriptions` table | **N/A** (B2B SaaS platform subscription) | **NO** (Not a retail order) | **Category 3: Legitimate B2B SaaS Operation** |
| **9** | `AdminOrderController` / `AdminPaymentController` | `GET /api/admin/orders`<br>`GET /api/admin/payments` | `ROLE_ADMIN` | **NONE** (Read-only GET endpoints) | **NO** | **NO** (No mutations) | **Category 3: Read-Only Admin Operation** |

---

## 3. Deep-Dive: Owner Payment-Status API (`PATCH /api/owner/orders/{id}/payment-status`)

### 3.1 Backend Implementation Flaws
In `OwnerOrderController.java`:
```java
@PatchMapping("/{id}/payment-status")
public ResponseEntity<Order> updatePaymentStatus(
        @PathVariable Long id,
        @AuthenticationPrincipal CustomUserDetails userDetails,
        @RequestBody(required = false) Map<String, String> payload) {
    String newStatus = payload != null && payload.get("paymentStatus") != null ? payload.get("paymentStatus") : "PAID";
    String paymentNote = payload != null ? payload.get("paymentNote") : null;
    Order updated = orderService.updatePaymentStatus(userDetails.getId(), id, newStatus, paymentNote);
    return ResponseEntity.ok(updated);
}
```
In `OrderService.java` (lines 154–195):
1. **No Order Lock:** Retrieves order via `orderRepository.findByIdAndShopId` without pessimistic write lock.
2. **Allows Manual Gateway Payment Completion:** If a customer initiated an online Razorpay order but abandoned checkout, the owner can call this endpoint with `paymentStatus = "PAID"`. The order becomes `PAID` with fake transaction ID `"CASH_COLLECTED"` without any money ever being collected or verified!
3. **Bypasses Ledger Completely:** Zero calls to `OrderPaymentLedgerService`. Zero rows in `order_payment_transactions`.
4. **Allows Setting `REFUNDED`:** Allows an owner to set `paymentStatus = "REFUNDED"` and sets transaction ID to `"REFUND_ISSUED"`. Refunds cannot be fabricated without a corresponding refund transaction in the ledger.
5. **Allows Reverting to `PENDING`:** Reverts `paidAt` and `transactionId` to null for non-gateway orders.
6. **Financial Status Drift:** The modern ledger field `orders.financial_status` remains `UNCOLLECTED`, while legacy `orders.payment_status` shows `PAID`.

### 3.2 Frontend Usage Audit
Inspection of `frontend_v2` revealed that:
1. `frontend_v2/lib/api/orders.ts` exposes `updatePaymentStatus(orderId, paymentStatus, paymentNote)`.
2. `frontend_v2/components/dashboard/DailyFulfillmentList.tsx`:
   - For **COD orders**: Shows a dropdown with `PENDING` and `PAID` allowing the baker to mark cash received upon pickup/delivery.
   - For **Online orders**: Dropdown is hidden; displays static badge `"Paid Online"` or `"Online Pending"`.
3. `frontend_v2/components/owner/OrderDetailsModal.tsx`:
   - For **COD orders**: Shows a dropdown with `PENDING`, `PAID`, `REFUNDED`.
   - For **Cancelled + Paid orders**: Shows a button `"Record Manual Refund"`.

**Conclusion:** The legitimate operational intent of this endpoint is **COD and offline collection confirmation**. The flaw is that it was implemented as a generic status mutator rather than a ledger-backed collection command.

---

## 4. Deep-Dive: Custom Cake Order Conversion (`ConvertToOrderRequest`)

### 4.1 Backend Implementation Flaws
In `OwnerInteractionService.java` (lines 296–346):
```java
String paymentStatus = (request != null && request.getPaymentStatus() != null && !request.getPaymentStatus().isBlank())
        ? request.getPaymentStatus().trim().toUpperCase()
        : ("PAID".equalsIgnoreCase(paymentMethod) || "ADVANCE_PAID".equalsIgnoreCase(paymentMethod) ? "PAID" : "PENDING");
...
order.setPaymentStatus(paymentStatus);
order.setOrderStatus("CONFIRMED");

if ("PAID".equalsIgnoreCase(paymentStatus)) {
    order.setPaidAt(LocalDateTime.now());
    order.setTransactionId("CUSTOM_CAKE_CONVERSION");
}
```
1. `ConvertToOrderRequest` accepts `paymentStatus` directly from the client.
2. The owner can inject `paymentStatus: "PAID"`.
3. The order is created as `PAID` with `transactionId = "CUSTOM_CAKE_CONVERSION"`, but no ledger transaction is created in `order_payment_transactions`.
4. `financial_status` defaults to `"UNCOLLECTED"`, causing an immediate contradiction between `payment_status = "PAID"` and `financial_status = "UNCOLLECTED"`.

---

## 5. Audit of Order Management Operations

Normal order lifecycle operations in `OrderService.java`:
- `updateOrderStatus`: Modifies `orders.order_status` across state transitions (`NEW`, `CONFIRMED`, `PREPARING`, `READY`, `DELIVERED`, `COMPLETED`, `CANCELLED`).
  - **Audit Finding:** `updateOrderStatus` does **not** mutate `paymentStatus`, `paidAt`, or `transactionId`.
  - Marking an order as `DELIVERED` or `COMPLETED` does **not** mark an unpaid COD order as `PAID`.
  - Cancelling an order via `updateOrderStatus` sets `order_status = "CANCELLED"`, but does not wipe or reset payment records.
  - **Verdict:** Safe and compliant. Non-financial order operations do not inadvertently mutate payment state.

---

## 6. Audit of Legacy `payments` Table Usage

The legacy `payments` table (`Payment` entity) is used as follows:
1. **Retail Online Payments (`CustomerPaymentController` & `WebhookController`):**
   - Inserted in `PENDING` status upon Razorpay order creation (`createPaymentOrder`).
   - Updated to `COMPLETED` upon verification or webhook capture (`verifyCustomerPayment`, `handlePaymentCaptured`).
   - Updated to `FAILED` upon checkout cancellation or payment failure.
2. **Shop SaaS Subscriptions (`OwnerPaymentController` & `SubscriptionService`):**
   - Stores bakery subscription payments for platform tiers (`Pro Baker Studio`).
3. **Admin Queries (`AdminPaymentService`):**
   - Cross-shop payment queries display both subscription and retail records.
4. **Mutations Bypassing Ledger:**
   - Neither `OrderService.updatePaymentStatus` nor `OwnerInteractionService.convertToOrder` creates or touches `payments` records! They solely modified `orders` table fields.
5. **Verdict:**
   - The legacy `payments` table does not create independent financial authority for modern retail orders.
   - It serves as a backward-compatible projection for online checkout sessions.
   - No historical records will be deleted, truncated, or migrated in this phase.

---

## 7. Audit of All Payment-Related DTOs

| DTO Class | Location | Financial Fields Present | Client Injectable? | Risk Assessment |
| :--- | :--- | :--- | :---: | :--- |
| `ConvertToOrderRequest` | `interaction.dto` | `paymentStatus`, `paymentMethod`, `agreedPrice`, `deliveryCharge` | **YES** | **Vulnerable:** Allows setting unverified `PAID` status. |
| `GuestOrderRequest` | `storefront.dto` | `paymentMethod` (validated via `@Pattern("^(COD\|ONLINE_PAYMENT)$")`), `expectedTotal`, `expectedDeliveryFee` | **NO** | **Secure:** Payment status is hardcoded server-side to `"PENDING"`. Prices validated against DB. |
| `PaymentVerificationResponse` | `payment.dto` | `status`, `message`, `orderNumber`, `paymentId` | **NO** | **Secure:** Output response DTO only. |
| `OwnerPaymentResponse` | `payment.dto` | `amount`, `status`, `paidAt`, `providerPaymentId` | **NO** | **Secure:** Output response DTO only. |
| `AdminOrderDetailResponse` | `admin.dto` | `paymentStatus`, `paymentMethod`, `totalAmount` | **NO** | **Secure:** Read-only admin view DTO. |
| `AdminPaymentDetailResponse` | `admin.dto` | `amount`, `status`, `paidAt`, `paymentStatus` | **NO** | **Secure:** Read-only admin view DTO. |

---

## 8. Proposed Remediation Strategy

### 8.1 Refactor `OwnerOrderController.updatePaymentStatus` & `OrderService.updatePaymentStatus`
1. **Refactor into a Ledger-Backed Collection Flow:**
   - Transition the operation from arbitrary status setting to authoritative manual/COD collection confirmation.
   - Enforce pessimistic order locking: `orderRepository.findByIdAndShopIdWithLock(orderId, shop.getId())`.
2. **Strict Pre-Condition Checks:**
   - **Payment Method Verification:** The order's payment method must be a legitimate offline/COD method (`COD`, `CASH_ON_DELIVERY`, `CASH`, `MANUAL_UPI`, `CARD_POS`). If the order is an online gateway order (`ONLINE_PAYMENT`, `RAZORPAY`), **immediately reject with HTTP 400 Bad Request**:
     `"Online gateway orders cannot be manually marked as PAID. Payments must be verified through the online gateway."`
   - **Order State Verification:** Order must not be `CANCELLED`.
   - **Outstanding Balance Verification:** If the order is already fully paid (`summary.getOutstandingBalance() <= 0` or already `PAID`), reject duplicate collection idempotently or return existing state.
   - **No Arbitrary `REFUNDED`:** Reject requests attempting to set `paymentStatus = "REFUNDED"`:
     `"Manual refund status mutation is not permitted through this endpoint. Refunds must be processed through the financial refund workflow."`
   - **No Reversion to `PENDING`:** Reject requests attempting to revert settled payments back to `PENDING`.
3. **Authoritative Ledger Execution:**
   - Invoke `OrderPaymentLedgerService.recordManualCollection(...)`:
     ```java
     OrderPaymentTransaction tx = ledgerService.recordManualCollection(
             shop.getId(),
             order.getId(),
             order.getTotalAmount(),
             order.getPaymentMethod() != null ? order.getPaymentMethod() : "COD",
             "FULL_OR_BALANCE",
             paymentNote != null && !paymentNote.isBlank() ? paymentNote : "COD_CASH_COLLECTED",
             "MANUAL_COLLECTION_ORDER_" + order.getId(),
             ownerUser,
             Instant.now(),
             paymentNote
     );
     ```
   - This records an immutable `COLLECTION` entry with `provenance = "MANUAL_RECORDED"`, creates a `MATCHED` reconciliation record, and sets `financial_status = "SETTLED"`.
4. **Synchronize Legacy Projections:**
   - Set `order.setPaymentStatus("PAID")`.
   - Set `order.setPaidAt(LocalDateTime.now())`.
   - Set `order.setTransactionId(tx.getTransactionRef())`.
   - Set `order.setFinancialStatus("SETTLED")`.
   - Save order to ensure legacy reads remain consistent with the ledger.

### 8.2 Contain Custom Cake Conversion (`OwnerInteractionService.convertToOrder`)
1. **Eliminate Client-Controlled Payment Status:**
   - Ignore or sanitize `request.getPaymentStatus()`.
   - Newly converted custom cake orders must always be created with:
     - `order.setPaymentStatus("PENDING")`
     - `order.setFinancialStatus("UNCOLLECTED")`
     - `order.setPaidAt(null)`
     - `order.setTransactionId(null)`
2. **Explicit Ledger Collection for In-Person Advance Cash:**
   - If the baker collected an advance cash/manual deposit from the customer in-person and specifies `paymentMethod = "CASH"` or `"MANUAL_UPI"`, the advance collection must NOT be recorded as a fake string. It must either:
     - Be created as a pending order and collected via the ledger collection API, OR
     - If marked advance-collected, invoke `ledgerService.recordManualCollection(...)` to create an immutable ledger entry.
   - Default all custom cake conversions to `PENDING` / `UNCOLLECTED`.

### 8.3 Legacy Projections and Immutability Safeguards
- Projections on `orders` (`payment_status`, `paid_at`, `transaction_id`, `financial_status`) will strictly mirror authoritative ledger events (`recordVerifiedGatewayCollection`, `recordManualCollection`).
- No ordinary order service will update payment fields without ledger backing.

---

## 9. Test Strategy for Phase 1 & 2 Verification

1. **Unit Tests (`OrderServiceTest` / `OwnerOrderControllerTest`):**
   - Verify online orders cannot be manually marked `PAID`.
   - Verify online orders cannot be marked `REFUNDED` via owner endpoint.
   - Verify COD orders marked `PAID` invoke `recordManualCollection`.
   - Verify overcollection and duplicate collection are blocked.
   - Verify tenant boundary enforcement (Owner A cannot update Owner B's order).
2. **Controller Tests (`OwnerOrderControllerTest` / `OwnerInteractionControllerTest`):**
   - `PATCH /api/owner/orders/{id}/payment-status` with online order returns HTTP 400.
   - `PATCH /api/owner/orders/{id}/payment-status` with `REFUNDED` returns HTTP 400.
   - `PATCH /api/owner/orders/{id}/payment-status` with COD order succeeds and returns updated order.
   - `POST /api/owner/interactions/custom-cakes/{id}/convert-to-order` initializes order with `PENDING` / `UNCOLLECTED`.
3. **PostgreSQL Testcontainers Integration Tests:**
   - Run genuine PostgreSQL 16 Testcontainers with migrations V1–V62.
   - Verify COD manual collection creates an immutable row in `order_payment_transactions`.
   - Verify `fn_ledger_immutable()` blocks tampering.
   - Verify `reconciliationRepository` creates a `MATCHED` reconciliation record.
   - Verify concurrent collection attempts on the same COD order are serialized and idempotent.
4. **Regression Tests:**
   - Run `CustomerPaymentControllerTest` (31 tests).
   - Run `WebhookControllerIntegrationTest` (11 tests).
   - Run `RetailPaymentLedgerPostgresIntegrationTest` (6 tests).
   - Run `OrderPaymentLedgerServiceTest` (13 tests).

---

## 10. Audit Sign-Off

Phase 0 pre-implementation audit is complete. Zero lines of code were modified during Phase 0.  
We are now ready to proceed to **Phase 1: Implementation of Legacy Financial Mutation Containment**.
