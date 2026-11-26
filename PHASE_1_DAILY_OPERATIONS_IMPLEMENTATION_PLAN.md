# CAKESTORE — PHASE 1: DAILY OPERATIONS & SALES FOUNDATION
## Implementation Readiness & Detailed Execution Plan

**Project:** CakeStore SaaS  
**Phase:** Phase 1 — Daily Operations & Sales Foundation  
**Branch:** `development`  
**Stack:** Next.js 14 (App Router), React, TypeScript, Tailwind CSS, Spring Boot 3.3.2, Java 17, PostgreSQL, Flyway  
**Document Classification:** Execution Plan & Architectural Specification (READ-ONLY)  
**Database Schema Baseline:** Flyway V58 (`V58__fix_owner_interaction_constraints.sql`)  
**Proposed Migration Target:** Flyway V59 (`V59__daily_operations_and_pos_foundation.sql`)  

---

## EXECUTIVE SUMMARY

This document establishes the technical, operational, and architectural blueprint to transform the CakeStore Owner Dashboard from a generic statistical summary into an authoritative, real-time **Daily Business Operations Dashboard**. 

Bakery operations in India and global retail operate on two distinct timelines:
1. **Financial Placement Timeline:** The day a customer places and pays for/books an order (often days or weeks ahead for birthday/wedding cakes).
2. **Operational Fulfillment Timeline:** The day the cake must be baked, decorated, packed, dispatched, picked up, and balance payments settled.

Currently, the CakeStore Owner Dashboard collapses these concepts into a single `todayRevenue` and `todayOrders` KPI calculated via database server system clock (`ZoneId.systemDefault()`), creating major UTC-vs-IST timezone shifts on cloud servers (e.g., Azure App Service running UTC), conflating uncollected COD orders with realized sales, and forcing the frontend to fetch 1,000 raw order records into client memory to filter today's deliveries.

This execution plan provides the complete, production-grade specification to resolve these discrepancies, introduce rigorous daily metric definitions, preserve complete tenant isolation, ensure 100% compatibility with the Bakery-Owned Payment Gateway Architecture (Phase 2.10.8B), and lay the data foundation for both the upcoming Quick Sale (Walk-in POS) feature and future AI Business Growth Assistant algorithms.

**Constraint Adherence:** As mandated, this phase is strictly read-only planning. No application code, schema migrations, or configurations have been altered.

---

## 1. VERIFIED CURRENT ARCHITECTURE BASELINE

Every finding below has been verified through direct source code inspection of the CakeStore repository on branch `development`.

### 1.1 Backend Architecture
- **Framework & Runtime:** Spring Boot 3.3.2, Java 17, Spring Data JPA, Spring Security with stateless JWT filter (`JwtAuthenticationFilter`).
- **Tenant Context Resolution:** Shop ownership is validated via `ShopRepository.findByOwnerId(currentUser.getId())` and `shopOwnerGuard.checkOwnership(shopId)`.
- **Existing Dashboard Service:** `backend/src/main/java/com/cakestore/service/OwnerDashboardService.java`
  - Calculates dashboard overview metrics via `getDashboardStats(Shop shop)`.
  - Line 69 uses `LocalDateTime.now(ZoneId.systemDefault())` to determine midnight bounds (`startOfToday`, `startOfYesterday`, `startOfMonth`).
- **Existing Analytics Service:** `backend/src/main/java/com/cakestore/service/AnalyticsService.java`
  - Injects `@Value("${app.business.default-timezone:Asia/Kolkata}") private String defaultTimezone;`.
  - Does **not** read individual shop timezone from `Shop.getTimezone()`.
- **Existing Operating Hours & Timezone Engine:** `backend/src/main/java/com/cakestore/service/OperatingHoursService.java`
  - Implements a resilient helper `resolveZoneId(String timezoneStr)` that parses IANA timezone strings, validates them with `ZoneId.of()`, and gracefully falls back to `ZoneId.of("Asia/Kolkata")`.
- **Order Model & Line Items:** 
  - `Order.java`: Contains `deliveryDate` (`LocalDate`), `deliveryTimeSlot` (`String`), `createdAt` (`Instant`), `totalAmount` (`BigDecimal`), `deliveryFee` (`BigDecimal`), `status` (`OrderStatus`), `paymentStatus` (`PaymentStatus`), `paymentMethod` (`PaymentMethod`).
  - `OrderItem.java`: Contains `product` (`@ManyToOne Product`, `nullable = true` at JPA level), `productNameSnapshot` (`String`, non-null), `unitPrice` (`BigDecimal`), `quantity` (`Integer`), `totalPrice` (`BigDecimal`), `customizations` (`String`).
- **Existing Interaction to Order Conversion:** `OwnerInteractionService.java` (`convertToOrder`) proves that `Order` and `OrderItem` can already be instantiated programmatically for custom offline cake quotes without requiring a catalog `product_id`.

### 1.2 Frontend Architecture
- **Framework:** Next.js 14 with App Router, TypeScript, Tailwind CSS, Lucide icons, Sonner toast notifications.
- **Owner Dashboard Entrypoint:** `frontend_v2/app/dashboard/owner/page.tsx`
  - Calls `ownerApi.getDashboardStats()` to render KPI cards (`Today's Revenue`, `Total Orders`, `Pending Orders`, `Completed Today`).
  - Calls `ownerApi.getOrders({ page: 0, size: 1000 })` to fetch all shop orders into memory.
  - Client-side filters for today's deliveries via:
    ```typescript
    const todayDateStr = new Date().toLocaleDateString('en-CA'); // YYYY-MM-DD
    const todayOrders = orders.filter(o => o.deliveryDate === todayDateStr);
    ```
  - Splits `todayOrders` into `deliveries` (`o.deliveryAddress`) and `pickups` (`!o.deliveryAddress`).
- **API Client:** `frontend_v2/lib/api/owner.ts` wrapping Axios with JWT bearer tokens.

### 1.3 Database Architecture & Migrations
- **Database Engine:** PostgreSQL 15+ (Supabase compatible).
- **Migration Engine:** Flyway, currently at baseline `V58`.
- **Shop Timezone Support:** Introduced in `V55__add_timezone_to_shops.sql` (`ALTER TABLE shops ADD COLUMN timezone VARCHAR(50) DEFAULT 'Asia/Kolkata' NOT NULL;`).
- **Shop Entity:** `Shop.java` contains `@Column(name = "timezone") private String timezone = "Asia/Kolkata";`.

---

## 2. DETAILED ANALYSIS OF CURRENT DEFECTS AND GAPS

| Finding / Defect | Current Code Location | Root Cause | Impact on Daily Operations | Status |
| :--- | :--- | :--- | :--- | :--- |
| **Server System Default Timezone Drift** | `OwnerDashboardService.java` (Line 69) | Uses `ZoneId.systemDefault()`. When deployed on cloud containers running in UTC, midnight occurs at 05:30 AM IST. | For the first 5.5 hours of every Indian business day (12:00 AM to 05:30 AM IST), all morning orders are classified as yesterday's sales. At 05:30 AM, metrics abruptly reset. | **REQUIRES CORRECTION** |
| **Shop-Configured Timezone Ignored** | `OwnerDashboardService.java`, `AnalyticsService.java` | Does not read `shop.getTimezone()`. Hardcodes system clock or static property. | Multi-region bakeries or shops in different time zones experience shifted calendar reporting. | **REQUIRES CORRECTION** |
| **Creation Date vs. Fulfillment Date Conflation** | `OrderRepository.java` (`sumRevenueForShopByDateRange`), `frontend_v2/app/dashboard/owner/page.tsx` | `todayRevenue` queries `o.createdAt BETWEEN :start AND :end`. Meanwhile, owner fulfillment relies on `o.deliveryDate`. | An order placed today for delivery next Sunday is counted in today's revenue. An order placed last week for delivery today is omitted from today's revenue, creating total operational blind spots. | **REQUIRES CORRECTION** |
| **Uncollected COD Counted as Realized Revenue** | `OwnerDashboardService.java` (Line 75) | `sumRevenueForShopByDateRange` includes all orders where `status != CANCELLED`. It includes `paymentStatus = PENDING` (uncollected COD). | Owners see inflated revenue figures on their dashboard that do not represent actual cash or bank collections. | **REQUIRES CORRECTION** |
| **Client-Side In-Memory Filtering (O(N) Scaling Bug)** | `frontend_v2/app/dashboard/owner/page.tsx` | Fetches `size: 1000` orders via REST and filters `deliveryDate === todayDateStr` in browser JavaScript. | High network payload, severe latency as order history grows, high memory consumption on mobile devices, and inevitable data truncation once a shop exceeds 1,000 lifetime orders. | **REQUIRES CORRECTION** |
| **No Visibility into Outstanding Daily Balances** | `OwnerDashboardService.java`, `DashboardOverviewResponse.java` | No DTO fields or queries calculate the balance due on today's fulfillment schedule. | Delivery drivers and counter staff have no aggregated view of how much cash/COD must be collected from today's deliveries. | **MISSING** |
| **Lack of POS / Walk-in Distinction** | `Order.java`, `orders` table | Orders lack an `order_source` column (`ONLINE_STOREFRONT` vs `POS_WALK_IN`). | The system cannot differentiate between customer ecommerce orders and direct counter walk-in sales. | **MISSING** |
| **Subscription Cancellation Incompletion** | `frontend_v2/app/dashboard/owner/subscription/page.tsx`, `SubscriptionService.java` | Backend has `cancelSubscription` with soft-cancellation fields (`cancelled_at`, `cancellation_reason`), but lacks "Undo Cancellation" / `reactivateSubscription` API and Admin visibility. | Owners who accidentally cancel cannot restore their subscription before end of period. | **PARTIALLY IMPLEMENTED** |

---

## 3. BUSINESS METRIC DEFINITIONS (ACCURATE & CONFLICT-FREE)

To eliminate financial and operational ambiguity, the CakeStore platform must strictly separate **Booked Sales**, **Fulfilled Sales**, **Cash Flow**, and **Outstanding Receivables**.

```mermaid
flowchart TD
    subgraph Placement ["1. Financial Placement (Order Date)"]
        A["Customer / Walk-in Places Order"] --> B["Orders Booked Today (Gross Booked Value)"]
        B --> C{"Payment Received Now?"}
        C -- "Online Gateway / Counter Cash" --> D["Payments Received Today (Cash In Hand)"]
        C -- "COD / Pay On Delivery" --> E["Uncollected Receivables"]
    end

    subgraph Fulfillment ["2. Operational Fulfillment (Delivery Date)"]
        F["Today's Scheduled Deliveries & Pickups"] --> G{"Fulfilled / Completed?"}
        G -- "Delivered / Handed Over" --> H["Fulfilled Sales Today (Realized Revenue)"]
        G -- "Pending / Out for Delivery" --> I["Today's Outstanding Balance Due"]
    end

    E -.-> I
    I -- "Driver Collects Payment" --> D
```

### 3.1 The Four Core Daily Metrics

#### 1. Orders Booked Today (`bookedToday`)
- **Definition:** Total orders placed and registered by the shop on the selected calendar date (defaulting to the shop's local today), based on `order.createdAt`.
- **Formula:**
  $$\text{Count} = \sum [1] \quad \text{where} \quad \text{shop\_id} = S \land \text{created\_at} \in [\text{startOfDay}, \text{endOfDay}) \land \text{status} \neq \text{'CANCELLED'}$$
  $$\text{Gross Value} = \sum [\text{total\_amount}] \quad \text{where} \quad \text{shop\_id} = S \land \text{created\_at} \in [\text{startOfDay}, \text{endOfDay}) \land \text{status} \neq \text{'CANCELLED'}$$
- **Operational Purpose:** Measures current commercial demand, website conversion, and sales staff booking volume.

#### 2. Today's Fulfillment Schedule (`fulfillmentToday`)
- **Definition:** All orders with scheduled fulfillment on the shop's local today, based on `order.deliveryDate = :shopLocalDate`.
- **Breakdown:**
  - `scheduledDeliveriesCount`: Orders with non-null `deliveryAddress`.
  - `scheduledPickupsCount`: Orders with null `deliveryAddress` (self-pickup).
  - `pendingFulfillmentCount`: Orders in status `PLACED`, `CONFIRMED`, `PREPARING`, `OUT_FOR_DELIVERY`.
  - `completedFulfillmentCount`: Orders in status `DELIVERED`, `COMPLETED`.
- **Operational Purpose:** The bakery kitchen and delivery logistics command center for today's physical workflow.

#### 3. Fulfilled Sales Today (`fulfilledSalesToday`)
- **Definition:** The realized revenue value of cakes that were physically delivered to customers or picked up from the counter on the selected calendar date.
- **Formula:**
  $$\text{Fulfilled Sales} = \sum [\text{total\_amount}] \quad \text{where} \quad \text{shop\_id} = S \land \text{delivery\_date} = \text{shopLocalDate} \land \text{status} \in (\text{'DELIVERED'}, \text{'COMPLETED'})$$
- **Operational Purpose:** Authoritative realized accounting revenue for business performance reporting.

#### 4. Payments Received Today (`paymentsReceivedToday`)
- **Definition:** Actual cash, UPI, card, or gateway funds collected into the business during the shop's local today.
- **Components:**
  1. Instant online gateway captures for orders placed today.
  2. Walk-in counter cash/UPI received for quick sales today.
  3. Advance payments collected today for future orders.
  4. Balance payments/COD collected by drivers or counter staff upon delivering orders today.
- **Operational Purpose:** True cash flow representation. Distinguishes between money in the bank vs. promised money.

#### 5. Outstanding Customer Balances Due Today (`outstandingBalanceToday`)
- **Definition:** Total unpaid balance on orders scheduled for fulfillment today.
- **Formula:**
  $$\text{Outstanding Balance} = \sum [\text{total\_amount}] \quad \text{where} \quad \text{shop\_id} = S \land \text{delivery\_date} = \text{shopLocalDate} \land \text{status} \neq \text{'CANCELLED'} \land \text{payment\_status} = \text{'PENDING'}$$
- **Operational Purpose:** Exactly tells drivers and shop staff how much money must be collected before the close of business.

---

## 4. TIMEZONE & DATE ARCHITECTURE (ZERO DRIFT SPECIFICATION)

### 4.1 Shop Timezone Resolution Strategy
The system must never rely on `ZoneId.systemDefault()`. All date boundaries must be calculated using the bakery's configured timezone stored in `shops.timezone`.

```
DB Column: shops.timezone (VARCHAR(50), default 'Asia/Kolkata')
Entity: Shop.java -> String timezone
Resolver: OperatingHoursService.resolveZoneId(shop.getTimezone())
```

### 4.2 Exact Date-Time Boundary Conversion Algorithm
When querying timestamp columns (`createdAt`, `updatedAt`, `payments.created_at`), the shop's local calendar day must be converted into UTC Instant bounds:

```java
public class DateTimeZoneUtil {
    public static DateRange computeUtcBounds(LocalDate localDate, ZoneId shopZoneId) {
        // Start of local day (00:00:00.000)
        ZonedDateTime localStart = localDate.atStartOfDay(shopZoneId);
        // End of local day (start of next day 00:00:00.000)
        ZonedDateTime localEnd = localDate.plusDays(1).atStartOfDay(shopZoneId);
        
        // Convert to UTC Instant for PostgreSQL TIMESTAMPTZ comparison
        Instant utcStart = localStart.toInstant();
        Instant utcEnd = localEnd.toInstant();
        
        return new DateRange(utcStart, utcEnd);
    }
}
```

### 4.3 Why Date Columns are Immune to Timezone Drift
For scheduled fulfillment, `orders.delivery_date` is stored as `DATE` (`LocalDate` in Java, formatted as `YYYY-MM-DD`). 
- Because `LocalDate` has no time component, querying `WHERE o.shop = :shop AND o.deliveryDate = :shopLocalDate` is exact, index-friendly, and completely immune to server clock shifts.

---

## 5. PAYMENT ARCHITECTURE COMPATIBILITY (PHASE 2.10.8B)

This execution plan strictly adheres to the **Bakery-Owned Payment Gateway Architecture** established in Phase 2.10.8B:

1. **Merchant Independence:** CakeStore corporate credentials are never used for customer orders. Retail collections belong directly to the bakery.
2. **0% Commission Isolation:** The daily operations dashboard displays the bakery's gross retail sales without deducting marketplace commissions.
3. **Capture vs. Settlement Separation:** 
   - When an online payment succeeds, it is marked `paymentStatus = PAID`.
   - The dashboard reports this as **Payment Captured**.
   - The UI displays an explicit badge: `Settlement Pending (Provider T+1/T+2)` to ensure owners understand funds are clearing through their bank and have not been settled by CakeStore.
4. **COD & Counter Payments:** Cash-on-delivery and walk-in counter cash remain first-class payment methods with immediate local marking.

---

## 6. QUICK SALE / WALK-IN POS COMPATIBILITY SPECIFICATION

To prevent duplicate code, redundant entities, or broken reporting, Walk-in POS sales will integrate directly into the existing `Order` and `OrderItem` architecture.

### 6.1 Entity Extension: `OrderSource`
Introduce an enumeration and column to distinguish order origination:

```java
public enum OrderSource {
    ONLINE_STOREFRONT,
    POS_WALK_IN,
    CUSTOM_INQUIRY
}
```

### 6.2 Quick Sale Lifecycle Rules
When a shop owner or cashier completes a Quick Sale:
1. `order_source` is set to `POS_WALK_IN`.
2. `order_status` is immediately set to `COMPLETED`.
3. `payment_status` is immediately set to `PAID`.
4. `payment_method` is set to `CASH`, `UPI_QR`, or `CARD`.
5. `delivery_date` is set to the shop's local `today`.
6. `delivery_address` is `null` (Self-pickup / over-the-counter).
7. `customer_name` defaults to `"Walk-in Customer"` if not provided.
8. `customer_phone` is optional (captured only if customer wants SMS/WhatsApp receipt).

### 6.3 Unlisted & Custom Items Support
Because `OrderItem.java` already allows `product_id` to be null (validated in `OwnerInteractionService.java`), quick sales can sell unlisted bakery items (e.g., custom candle, urgent snack, custom decor):
- `product_id`: `null`
- `product_name_snapshot`: `"Custom Candle / Box"`
- `unit_price`: Entered manually by owner.
- `quantity`: Entered manually.
- `total_price`: `unit_price * quantity`.

### 6.4 Reporting Invariance
Because POS sales populate standard `Order` and `OrderItem` tables with `COMPLETED` and `PAID` statuses, all existing monthly analytics, revenue charts, and tax invoices immediately incorporate POS sales without requiring separate reporting pipelines.

---

## 7. BACKEND IMPLEMENTATION PLAN

### 7.1 New Data Transfer Objects (DTOs)

#### `DailyOperationsSummaryResponse.java`
```java
package com.cakestore.dto.response;

import lombok.Builder;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Data
@Builder
public class DailyOperationsSummaryResponse {
    private LocalDate selectedDate;
    private String shopTimezone;
    
    // 1. Orders Booked Today
    private int bookedOrdersCount;
    private BigDecimal bookedOrdersGrossValue;
    
    // 2. Today's Fulfillment Schedule
    private int scheduledFulfillmentCount;
    private int scheduledDeliveriesCount;
    private int scheduledPickupsCount;
    private int pendingFulfillmentCount;
    private int completedFulfillmentCount;
    
    // 3. Fulfilled Sales Today
    private BigDecimal fulfilledSalesAmount;
    
    // 4. Payments Received Today (Cash In Flow)
    private BigDecimal paymentsReceivedToday;
    private BigDecimal onlinePaymentsReceived;
    private BigDecimal codCashCollected;
    
    // 5. Outstanding Customer Balances Due Today
    private BigDecimal outstandingBalanceDueToday;
    private int unpaidOrdersCount;
}
```

#### `DailyFulfillmentItemResponse.java`
```java
package com.cakestore.dto.response;

import com.cakestore.entity.OrderStatus;
import com.cakestore.entity.PaymentMethod;
import com.cakestore.entity.PaymentStatus;
import lombok.Builder;
import lombok.Data;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Data
@Builder
public class DailyFulfillmentItemResponse {
    private UUID orderId;
    private String orderNumber;
    private String customerName;
    private String customerPhone;
    private boolean isDelivery;
    private String deliveryAddress;
    private String deliveryTimeSlot;
    private LocalDate deliveryDate;
    private OrderStatus orderStatus;
    private PaymentStatus paymentStatus;
    private PaymentMethod paymentMethod;
    private BigDecimal totalAmount;
    private BigDecimal balanceDue;
    private int itemCount;
    private String summaryText; // e.g. "1x Chocolate Truffle (1kg)"
    private Instant createdAt;
}
```

### 7.2 Dedicated Service: `DailyOperationsService.java`
Create a new service `com.cakestore.service.DailyOperationsService` to keep `OwnerDashboardService` clean and focused:

- **Responsibilities:**
  - Validates shop ownership and resolves `ZoneId`.
  - Computes exact local date bounds.
  - Executes dedicated, indexed repository aggregation queries.
  - Builds `DailyOperationsSummaryResponse`.
  - Fetches paginated/sorted fulfillment list (`GET /api/owner/operations/fulfillment`).

### 7.3 Repository Queries (`OrderRepository.java`)
Add optimized, parameterized queries:

```java
// 1. Scheduled Orders for a specific date
@Query("SELECT o FROM Order o WHERE o.shop = :shop AND o.deliveryDate = :date AND o.status != 'CANCELLED' ORDER BY o.deliveryTimeSlot ASC, o.createdAt ASC")
List<Order> findDailyFulfillmentOrders(@Param("shop") Shop shop, @Param("date") LocalDate date);

// 2. Count scheduled orders by fulfillment method
@Query("SELECT COUNT(o) FROM Order o WHERE o.shop = :shop AND o.deliveryDate = :date AND o.status != 'CANCELLED' AND o.deliveryAddress IS NOT NULL")
long countScheduledDeliveries(@Param("shop") Shop shop, @Param("date") LocalDate date);

@Query("SELECT COUNT(o) FROM Order o WHERE o.shop = :shop AND o.deliveryDate = :date AND o.status != 'CANCELLED' AND o.deliveryAddress IS NULL")
long countScheduledPickups(@Param("shop") Shop shop, @Param("date") LocalDate date);

// 3. Outstanding Balance on scheduled deliveries
@Query("SELECT COALESCE(SUM(o.totalAmount), 0) FROM Order o WHERE o.shop = :shop AND o.deliveryDate = :date AND o.status != 'CANCELLED' AND o.paymentStatus = 'PENDING'")
BigDecimal sumOutstandingBalanceForDate(@Param("shop") Shop shop, @Param("date") LocalDate date);

// 4. Fulfilled Sales for a specific date
@Query("SELECT COALESCE(SUM(o.totalAmount), 0) FROM Order o WHERE o.shop = :shop AND o.deliveryDate = :date AND o.status IN ('DELIVERED', 'COMPLETED')")
BigDecimal sumFulfilledSalesForDate(@Param("shop") Shop shop, @Param("date") LocalDate date);

// 5. Booked orders count and revenue in UTC time window
@Query("SELECT COUNT(o) FROM Order o WHERE o.shop = :shop AND o.createdAt >= :start AND o.createdAt < :end AND o.status != 'CANCELLED'")
long countBookedOrdersInWindow(@Param("shop") Shop shop, @Param("start") Instant start, @Param("end") Instant end);

@Query("SELECT COALESCE(SUM(o.totalAmount), 0) FROM Order o WHERE o.shop = :shop AND o.createdAt >= :start AND o.createdAt < :end AND o.status != 'CANCELLED'")
BigDecimal sumBookedRevenueInWindow(@Param("shop") Shop shop, @Param("start") Instant start, @Param("end") Instant end);
```

### 7.4 Controller Endpoints (`OwnerOperationsController.java`)
Expose dedicated owner endpoints under `/api/owner/operations`:

1. `GET /api/owner/operations/summary?date=YYYY-MM-DD`
   - Returns `DailyOperationsSummaryResponse`.
   - Defaults `date` to shop's current local date if omitted.
2. `GET /api/owner/operations/fulfillment?date=YYYY-MM-DD&type=ALL|DELIVERY|PICKUP&status=PENDING|COMPLETED`
   - Returns list of `DailyFulfillmentItemResponse`.
   - Replaces the inefficient client-side 1,000 order fetch.
3. `POST /api/owner/operations/orders/{orderId}/mark-collected`
   - Updates `paymentStatus = PAID` for COD/counter payments upon delivery.

---

## 8. FRONTEND UI DESIGN & INTEGRATION PLAN

### 8.1 Redesigned Owner Overview Header & Date Selector
At `frontend_v2/app/dashboard/owner/page.tsx`:
- Add a sticky Daily Operations Toolbar:
  - **Date Picker:** Defaults to "Today" with "← Yesterday", "Today", "Tomorrow →" quick pills.
  - **Shop Timezone Pill:** Displays e.g. `Timezone: Asia/Kolkata (IST)` to provide total clarity to the owner.
  - **Live Refresh Button:** Refreshes metrics without full page reload.
  - **Quick Action Buttons:** `+ Record Quick Sale (POS)` (opens POS modal) and `+ New Custom Order`.

### 8.2 Restructured Daily KPI Grid (5 Cards)

```
+---------------------------+---------------------------+---------------------------+---------------------------+---------------------------+
| 📦 Orders Booked Today   | 🚚 Today's Fulfillment    | 💰 Fulfilled Sales Today  | 💵 Payments Received      | ⏳ Outstanding Balances   |
| 12 orders                 | 18 orders                 | ₹14,250                   | ₹11,750                   | ₹2,500                    |
| Gross Value: ₹18,400      | 11 Deliveries | 7 Pickups | 14 Completed | 4 Pending  | ₹9,250 Online | ₹2,500 COD| 3 Unpaid Orders           |
+---------------------------+---------------------------+---------------------------+---------------------------+---------------------------+
```

### 8.3 Operational Fulfillment Command Center
Replace the raw in-memory order table with a dedicated, tabbed Daily Fulfillment View:
- **Tabs:**
  - `All Today (18)`
  - `Deliveries (11)`
  - `Pickups (7)`
  - `Pending Action (4)`
- **Item Card Details:**
  - Order Number & Customer Name (with one-click Call / WhatsApp icons).
  - Time Slot Badge (`10:00 AM - 12:00 PM`) sorted chronologically.
  - Order Content Summary (`1x Pineapple Cake (0.5kg), 1x Birthday Topper`).
  - Balance Due Tag: If unpaid, displays bright amber `₹850 Collect on Delivery`. If paid, displays green `PAID (Online)`.
  - Quick Action Buttons: `Mark Preparing`, `Out for Delivery`, `Mark Delivered & Collected`.

---

## 9. DATABASE MIGRATION SPECIFICATION (FLYWAY V59)

A clean Flyway migration script `V59__daily_operations_and_pos_foundation.sql` will be introduced when implementation begins:

```sql
-- V59__daily_operations_and_pos_foundation.sql
-- Description: Add order_source, index fulfillment and creation dates for daily operations performance

-- 1. Add order_source to orders
ALTER TABLE orders 
ADD COLUMN IF NOT EXISTS order_source VARCHAR(30) DEFAULT 'ONLINE_STOREFRONT' NOT NULL;

-- 2. Add payment_notes for walk-in / counter collection details
ALTER TABLE orders 
ADD COLUMN IF NOT EXISTS payment_notes VARCHAR(255);

-- 3. Composite index for fast daily fulfillment scheduling lookups
CREATE INDEX IF NOT EXISTS idx_orders_shop_delivery_date_status 
ON orders (shop_id, delivery_date, status);

-- 4. Composite index for fast daily booking lookups
CREATE INDEX IF NOT EXISTS idx_orders_shop_created_at_status 
ON orders (shop_id, created_at, status);

-- 5. Add reactivated_at tracking to subscriptions
ALTER TABLE subscriptions 
ADD COLUMN IF NOT EXISTS reactivated_at TIMESTAMP WITH TIME ZONE;
```

---

## 10. SECURITY, TENANT ISOLATION & VALIDATION

1. **Strict Shop IDOR Prevention:**
   - Every service call in `DailyOperationsService` must authenticate the current user via `SecurityUtils.getCurrentUser()`.
   - The shop must be resolved via `shopRepository.findByOwnerId(user.getId())`.
   - Never accept an untrusted `shopId` from frontend query parameters without validating ownership via `shopOwnerGuard.checkOwnership(shopId)`.
2. **Server-Side Authoritative Financial Calculations:**
   - The frontend must never calculate revenue or outstanding balance sums locally.
   - All financial aggregations use database `COALESCE(SUM(...), 0)` and Java `BigDecimal` with `RoundingMode.HALF_UP`.
3. **Data Protection:**
   - Walk-in sales with optional customer numbers must adhere to phone number sanitization (E.164 format or 10-digit Indian mobile format).

---

## 11. TESTING & VERIFICATION PLAN

Before declaring Phase 1 complete during execution, the following test matrix must pass:

### 11.1 Backend Automated Tests
1. **Timezone Boundary Test (`DailyOperationsServiceTest`):**
   - Mock a shop with `Asia/Kolkata` timezone.
   - Insert an order at `2026-11-26 01:00:00 IST` (which is `2026-11-25 19:30:00 UTC`).
   - Query daily metrics for `2026-11-26`.
   - Assert the order is included in `bookedOrdersCount` for `2026-11-26` and excluded from `2026-11-25`.
2. **Creation vs. Fulfillment Separation Test:**
   - Insert Order A: Placed today, delivery date next week.
   - Insert Order B: Placed last week, delivery date today.
   - Verify Order A appears in `bookedToday` but NOT in `fulfillmentToday`.
   - Verify Order B appears in `fulfillmentToday` but NOT in `bookedToday`.
3. **Outstanding Balance & COD Calculation Test:**
   - Insert 2 orders due today: Order 1 (₹1000, `PAID`), Order 2 (₹500, `PENDING` COD).
   - Assert `fulfilledSalesToday` is ₹1500 (when both delivered).
   - Assert `paymentsReceivedToday` is ₹1000 prior to COD collection.
   - Assert `outstandingBalanceDueToday` is ₹500.
4. **Tenant Isolation Test:**
   - Create Shop A and Shop B. Query operations endpoints using Shop A's credentials.
   - Assert zero data leak from Shop B.

### 11.2 Frontend Verification Tests
1. Verify no REST requests fetch `size: 1000` orders on page load.
2. Verify timezone indicator accurately reflects shop configuration.
3. Verify changing date in toolbar dynamically refreshes KPI cards and fulfillment list.
4. Verify responsive layout on mobile (360px), tablet, and desktop viewports.

---

## 12. EXACT FILES TO MODIFY IN IMPLEMENTATION PHASE

### Backend Files
1. `backend/src/main/resources/db/migration/V59__daily_operations_and_pos_foundation.sql` *(New migration)*
2. `backend/src/main/java/com/cakestore/entity/Order.java` *(Add `orderSource`, `paymentNotes`)*
3. `backend/src/main/java/com/cakestore/entity/OrderSource.java` *(New enum)*
4. `backend/src/main/java/com/cakestore/dto/response/DailyOperationsSummaryResponse.java` *(New DTO)*
5. `backend/src/main/java/com/cakestore/dto/response/DailyFulfillmentItemResponse.java` *(New DTO)*
6. `backend/src/main/java/com/cakestore/repository/OrderRepository.java` *(Add daily queries)*
7. `backend/src/main/java/com/cakestore/service/DailyOperationsService.java` *(New service)*
8. `backend/src/main/java/com/cakestore/controller/OwnerOperationsController.java` *(New controller)*
9. `backend/src/main/java/com/cakestore/service/OwnerDashboardService.java` *(Refactor timezone resolution from `systemDefault` to `operatingHoursService.resolveZoneId(shop.getTimezone())`)*
10. `backend/src/main/java/com/cakestore/service/SubscriptionService.java` *(Add `reactivateSubscription`)*

### Frontend Files
1. `frontend_v2/lib/types/operations.ts` *(New TypeScript interfaces)*
2. `frontend_v2/lib/api/owner.ts` *(Add operations API methods)*
3. `frontend_v2/app/dashboard/owner/page.tsx` *(Refactor overview with 5 KPI cards and toolbar)*
4. `frontend_v2/components/dashboard/DailyFulfillmentList.tsx` *(New operational list component)*
5. `frontend_v2/components/dashboard/DailyKpiGrid.tsx` *(New KPI cards component)*
6. `frontend_v2/app/dashboard/owner/subscription/page.tsx` *(Add undo cancellation button)*

---

## 13. RISK ASSESSMENT & MITIGATION

| Identified Risk | Severity | Impact | Mitigation Strategy |
| :--- | :--- | :--- | :--- |
| **Database Performance on Historical Aggregations** | Medium | Slow dashboard load times as shop order counts exceed tens of thousands. | Add composite indexes `(shop_id, delivery_date, status)` and `(shop_id, created_at, status)` in Flyway V59. |
| **Timezone Parsing Failures** | Low | Shop with invalid or legacy timezone string causes runtime exception. | Route all timezone strings through `OperatingHoursService.resolveZoneId()` which safely falls back to `"Asia/Kolkata"`. |
| **Cash on Delivery Loss** | High | Drivers deliver cakes without collecting cash, but mark status as DELIVERED. | Require explicit confirmation dialog in UI when marking a `PENDING` payment order as `DELIVERED`, prompting "Did you collect ₹XYZ cash?". |
| **Breaking Existing Analytics** | High | Changing order structure breaks Admin or Monthly Analytics. | Keep `Order` entity backward-compatible. `order_source` defaults to `ONLINE_STOREFRONT`. Existing queries remain 100% valid. |

---

## 14. RECOMMENDED STEP-BY-STEP IMPLEMENTATION ROADMAP

```mermaid
graph LR
    Step1["Step 1: DB & Entities (V59 Migration, OrderSource)"] --> Step2["Step 2: Backend Repository & Service (DailyOperationsService)"]
    Step2 --> Step3["Step 3: Owner Operations Controller & API Endpoints"]
    Step3 --> Step4["Step 4: Frontend API Client & State Management"]
    Step4 --> Step5["Step 5: Redesigned Owner Dashboard UI (KPIs & Fulfillment)"]
    Step5 --> Step6["Step 6: Subscription Reactivation & Edge Polish"]
    Step6 --> Step7["Step 7: Automated Tests & Staging Verification"]
```

### Phase 1 Execution Slices:
1. **Slice 1 — Flyway V59 Migration & Domain Model:** Add `order_source`, `payment_notes`, and composite indexes.
2. **Slice 2 — Timezone Resolution & Core Calculations:** Fix `OwnerDashboardService` timezone bug and implement `DailyOperationsService`.
3. **Slice 3 — Dedicated Operations Endpoints:** Implement and test `GET /api/owner/operations/summary` and `GET /api/owner/operations/fulfillment`.
4. **Slice 4 — Frontend Operations Hub:** Replace in-memory 1,000 order fetching in `page.tsx` with optimized API calls and render the 5 core KPI cards.
5. **Slice 5 — Fulfillment Command Center:** Deploy the tabbed fulfillment view with quick action buttons.
6. **Slice 6 — Subscription Management Polish:** Implement `reactivateSubscription` on backend and "Undo Cancellation" in UI.
7. **Slice 7 — Verification & Staging Signoff:** Run full test suite (`mvn test`, `npm test`) and verify zero regression.

---

## 15. ACCEPTANCE CRITERIA CHECKLIST

- [ ] `OwnerDashboardService` uses `shop.getTimezone()` via `OperatingHoursService.resolveZoneId()`; zero UTC-vs-IST drift.
- [ ] No frontend component loads 1,000 raw orders into browser memory to compute daily metrics.
- [ ] Dashboard displays 5 distinct, conflict-free daily metrics:
  1. Orders Booked Today (Count & Gross Value)
  2. Today's Fulfillment Schedule (Deliveries vs. Pickups)
  3. Fulfilled Sales Today (Delivered / Realized Revenue)
  4. Payments Received Today (Actual Cash Flow)
  5. Outstanding Customer Balances Due Today
- [ ] Timezone is visibly displayed on the owner dashboard.
- [ ] Date navigation allows viewing yesterday, today, and future dates.
- [ ] Fulfillment list allows filtering by All, Delivery, and Pickup.
- [ ] Walk-in POS schema support (`order_source = 'POS_WALK_IN'`) is prepared in V59.
- [ ] Subscription cancellation can be undone prior to billing cycle end.
- [ ] Complete tenant isolation verified via integration tests.
- [ ] All existing 315 frontend tests and backend tests continue to pass with 0 errors.

---
*Report Compiled & Verified by CakeStore Technical Audit Architecture Team.*  
*Ready for Phase 1 Execution upon user approval.*
