# Phase 2.10.8N — Read-Only Revenue Analytics Audit

**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Execution Date:** 2026-11-29  
**Audit Status:** COMPLETE — READ-ONLY  

---

## 1. Executive Summary

Phase 2.10.8N focuses on overhauling retail financial analytics across CakeStore. The objective is to ensure that all financial metrics—specifically collections, gross order values, refunds, net collections, and outstanding receivables—are derived from verifiable financial records in the authoritative retail payment ledger (`order_payment_transactions`, Flyway V60–V62), rather than legacy order attributes, delivery/fulfillment completion, or unverified order payment status fields.

This comprehensive read-only audit inspected:
1. `AnalyticsService.java` (Bakery Owner Analytics & Performance Velocity)
2. `OwnerDashboardService.java` (Bakery Owner Command Center & Operational Metrics)
3. `OrderRepository.java` (Order aggregation queries & JPQL/Native revenue queries)
4. `AdminDashboardService.java` (Super Admin Platform Stats & Network GMV)
5. `AdminPaymentService.java` & `PaymentRepository.java` (SaaS subscription vs retail payments)
6. `OrderPaymentTransactionRepository.java` & `OrderPaymentLedgerService.java` (V60 Ledger Foundation)
7. Frontend analytics components in `frontend_v2/`

---

## 2. Inventory of Current Financial Analytics Endpoints & Services

### 2.1 Bakery Owner Analytics & Dashboard
| Endpoint | Controller / Service | Primary Metric Outputs | Current Data Source |
| :--- | :--- | :--- | :--- |
| `GET /api/owner/analytics/dashboard?range=7d` | `OwnerAnalyticsController` -> `AnalyticsService.getDashboardAnalytics` | `totalGrossSales`, `totalRevenue`, `collectedRevenue`, `periodRevenue`, `pendingCodAmount`, `collectedCodAmount`, `onlineCollectedAmount`, `dailyData`, `salesByDay`, `paymentBreakdown`, `averageOrderValue` | **`OrderRepository` (Order table aggregates)**: `sumRevenueByShopId`, `sumGrossSalesByShopId`, `findRecentValidOrders`, `sumPendingCodForShop`, `sumCollectedCodForShop`, `sumCollectedOnlineForShop`, `sumRevenueByPaymentMethodForShop` |
| `GET /api/owner/dashboard/stats` | `ShopController` -> `OwnerDashboardService.getDashboardStats` | `totalRevenue`, `todayRevenue`, `pendingCodAmount`, `pendingCodOrders`, `totalActionItems` | **`OrderRepository` (Order table aggregates)**: `sumRevenueByShopId`, `sumRevenueForShopByDateRange`, `sumPendingCodForShop` |
| `GET /api/admin/shops/{shopId}` | `AdminDashboardController` -> `AdminDashboardService.getShopDetails` | `totalRevenue`, `monthlyRevenue`, `weeklyRevenue` | **`OrderRepository` (Order table aggregates)**: `sumRevenueByShopId`, `findRecentRealizedOrders` |

### 2.2 Super Admin Platform Dashboard
| Endpoint | Controller / Service | Primary Metric Outputs | Current Data Source |
| :--- | :--- | :--- | :--- |
| `GET /api/admin/dashboard/stats` | `AdminDashboardController` -> `AdminDashboardService.getPlatformStats` | `totalPlatformRevenue`, `monthlyPlatformRevenue`, `periodPlatformRevenue`, `totalGmv`, `monthlyGmv`, `periodGmv` | `paymentRepository` (SaaS subscription revenue from `payments`) & `orderRepository.sumTotalRealizedRevenue()`, `orderRepository.sumRealizedRevenueBetween()` (Network GMV) |
| `GET /api/admin/dashboard/stats/analytics/revenue` | `AdminDashboardController` -> `AdminDashboardService.getRevenueAnalytics` | `saasRevenue` (6-month trend), `networkGmv` (6-month trend) | `paymentRepository.getMonthlySubscriptionRevenueSince()` & `orderRepository.getMonthlyNetworkGmvSince()` |

---

## 3. Detailed Query & Integrity Vulnerability Analysis

### 3.1 OrderRepository Revenue Queries vs Financial Reality
The current queries in `OrderRepository` rely on the `orders` table columns: `o.totalAmount`, `o.orderStatus`, and `o.paymentStatus`.

#### 1. `OrderRepository.sumRevenueByShopId(shopId)`:
```sql
SELECT COALESCE(SUM(o.totalAmount), 0) FROM Order o
WHERE o.shop.id = :shopId
  AND UPPER(COALESCE(o.orderStatus, '')) != 'CANCELLED'
  AND (UPPER(COALESCE(o.paymentStatus, '')) IN ('PAID', 'COMPLETED') 
       OR UPPER(COALESCE(o.orderStatus, '')) IN ('COMPLETED', 'DELIVERED'))
  AND UPPER(COALESCE(o.paymentStatus, '')) NOT IN ('REFUNDED', 'FAILED')
```
*Critical Integrity Flaw:*
- **Fulfillment treated as collection:** Notice the predicate: `OR UPPER(COALESCE(o.orderStatus, '')) IN ('COMPLETED', 'DELIVERED')`. If an order is delivered or completed, it is counted as "realized revenue" even if `paymentStatus` is pending and no money was collected in the ledger.
- **Bypasses ledger completely:** Does not query `order_payment_transactions`. It sums `o.totalAmount`, completely ignoring partial payments, overpayments, or ledger-recorded refunds.

#### 2. `OrderRepository.sumRevenueForShopByDateRange(shopId, startDate, endDate)`:
```sql
SELECT COALESCE(SUM(o.totalAmount), 0) FROM Order o WHERE o.shop.id = :shopId
  AND o.createdAt >= :startDate AND o.createdAt < :endDate
  AND UPPER(COALESCE(o.orderStatus, '')) != 'CANCELLED'
  AND UPPER(COALESCE(o.paymentStatus, '')) NOT IN ('REFUNDED', 'FAILED')
  AND (UPPER(COALESCE(o.paymentStatus, '')) IN ('PAID', 'COMPLETED')
       OR UPPER(COALESCE(o.paymentMethod, '')) IN ('COD', 'CASH_ON_DELIVERY'))
```
*Critical Integrity Flaw:*
- **COD treated as revenue before collection:** Any order placed with `paymentMethod = 'COD'` within the date range is automatically summed as revenue, even if it is completely uncollected.

#### 3. `AnalyticsService.java` Velocity & Period Revenue:
```java
List<Order> recentOrders = orderRepository.findRecentValidOrders(shopId, startDateTime);
...
for (Order o : recentOrders) {
    ...
    BigDecimal orderTotal = o.getTotalAmount();
    point.put("revenue", currentRev.add(orderTotal));
    periodRevenue = periodRevenue.add(orderTotal);
}
```
*Critical Integrity Flaw:*
- `findRecentValidOrders` retrieves all non-cancelled orders. The loop then sums `o.getTotalAmount()` across each day in the chart.
- The UI charts this as "Sales Velocity" and labels it "Chronological Sales Velocity (Daily customer order volume & gross sales)". This is actually **Gross Order Demand (GMV)**, but it was being treated as "Period Revenue".

#### 4. `sumCollectedOnlineForShop` & `sumCollectedCodForShop`:
```sql
-- Online:
SELECT COALESCE(SUM(o.totalAmount), 0), COUNT(o) FROM Order o WHERE o.shop.id = :shopId
  AND UPPER(COALESCE(o.paymentMethod, '')) NOT IN ('COD', 'CASH_ON_DELIVERY')
  AND UPPER(COALESCE(o.paymentStatus, '')) IN ('PAID', 'COMPLETED')
  AND UPPER(COALESCE(o.paymentStatus, '')) NOT IN ('REFUNDED', 'FAILED')
  AND UPPER(COALESCE(o.orderStatus, '')) != 'CANCELLED'

-- COD Collected:
SELECT COALESCE(SUM(o.totalAmount), 0), COUNT(o) FROM Order o WHERE o.shop.id = :shopId
  AND UPPER(COALESCE(o.paymentMethod, '')) IN ('COD', 'CASH_ON_DELIVERY')
  AND (UPPER(COALESCE(o.paymentStatus, '')) IN ('PAID', 'COMPLETED') OR UPPER(COALESCE(o.orderStatus, '')) IN ('COMPLETED', 'DELIVERED'))
  AND UPPER(COALESCE(o.paymentStatus, '')) NOT IN ('REFUNDED', 'FAILED')
  AND UPPER(COALESCE(o.orderStatus, '')) != 'CANCELLED'
```
*Critical Integrity Flaw:*
- Both queries sum the full `o.totalAmount` if `paymentStatus = 'PAID'`.
- If an order has a partial payment (e.g. ₹500 advance on a ₹2000 order) or if a refund of ₹200 was executed, `o.totalAmount` remains ₹2000 and the query yields ₹2000 instead of actual collected cash.

---

## 4. Authoritative Ledger Foundation (V60–V62)

The authoritative ledger table `order_payment_transactions` has the following schema:
- `id` (BIGSERIAL PRIMARY KEY)
- `order_id`, `shop_id` (Composite foreign key to `orders(id, shop_id)`)
- `amount` (NUMERIC(12,2), CHECK `amount > 0`)
- `currency` (VARCHAR(10), CHECK `currency = 'INR'`)
- `entry_type` (VARCHAR(30), CHECK `entry_type IN ('COLLECTION', 'REFUND', 'CORRECTION_REVERSAL')`)
- `payment_method` (VARCHAR(30), CHECK `payment_method IN ('ONLINE_GATEWAY', 'CASH', 'MANUAL_UPI', 'CARD_POS', 'UNKNOWN_LEGACY')`)
- `collection_purpose` (VARCHAR(30))
- `original_collection_id` (Self-referencing FK for REFUND / CORRECTION_REVERSAL)
- `effective_at` (TIMESTAMP WITH TIME ZONE)
- `created_at` (TIMESTAMP WITH TIME ZONE)

### Mathematical Integrity Formula:
For any shop or platform scope and any time window $[t_{start}, t_{end}]$:
1. **Gross Collections ($C_{gross}$):**
   $$\sum \text{amount} \quad \text{where } \text{entry\_type} = \text{'COLLECTION'}$$
2. **Correction Reversals ($R_{corr}$):**
   $$\sum \text{amount} \quad \text{where } \text{entry\_type} = \text{'CORRECTION\_REVERSAL'}$$
3. **Settled Collections ($C_{settled}$):**
   $$C_{settled} = C_{gross} - R_{corr}$$
4. **Refunds Settled ($R_{settled}$):**
   $$\sum \text{amount} \quad \text{where } \text{entry\_type} = \text{'REFUND'}$$
5. **Net Collections ($C_{net}$):**
   $$C_{net} = C_{settled} - R_{settled} = C_{gross} - R_{corr} - R_{settled}$$
6. **Gross Order Value / Demand (GMV):**
   $$\sum o.totalAmount \quad \text{for valid, non-cancelled booked orders}$$
7. **Outstanding Receivables:**
   $$\text{Total Gross Demand of Active Orders} - \text{Total Settled Collections}$$

*Crucial Boundary:* Collections and Net Collections must NEVER be termed "Profit". CakeStore does not track bakeries' raw ingredient costs, labor expenses, or overhead.

---

## 5. Scope of Required Modifications

### 5.1 Repository Layer (`OrderPaymentTransactionRepository.java`)
Add shop-level and date-bounded aggregation queries:
1. `sumAmountByShopIdAndEntryType(Long shopId, String entryType)`
2. `sumAmountByShopIdAndEntryTypeAndDateRange(Long shopId, String entryType, Instant start, Instant end)`
3. `sumAmountByShopIdAndEntryTypeAndMethod(Long shopId, String entryType, String method)`
4. `sumAmountByShopIdAndEntryTypeAndMethodAndDateRange(Long shopId, String entryType, String method, Instant start, Instant end)`
5. `findDailyCollectionsByShopIdBetween(Long shopId, Instant start, Instant end)` (for chronological velocity / charts)
6. Platform-level cross-shop collection aggregations (for Super Admin GMV / Collections)

### 5.2 Service Layer Refactoring
1. **`AnalyticsService.java`**:
   - Replace `orderRepository.sumRevenueByShopId(shopId)` with ledger-derived collection aggregations:
     - `grossCollections` = `sumAmountByShopIdAndEntryType(shopId, "COLLECTION")`
     - `refunds` = `sumAmountByShopIdAndEntryType(shopId, "REFUND")`
     - `netCollections` = `grossCollections - refunds` (accounting for correction reversals if any)
   - Disaggregate `collectedRevenue` into true ledger collections.
   - Refactor `dailyData` and `periodRevenue` to use ledger transaction `effective_at` for collected revenue velocity, while keeping gross order demand clearly designated as `periodGrossSales` or `grossDemand`.
   - Distinguish COD collected vs Online collected using ledger `payment_method` (`CASH` vs `ONLINE_GATEWAY` / `MANUAL_UPI`).
2. **`OwnerDashboardService.java`**:
   - Replace `totalRevenue` with ledger net collections.
   - Replace `todayRevenue` with ledger collections effective today in the shop's operational timezone.
3. **`AdminDashboardService.java`**:
   - Ensure Super Admin GMV metrics clearly distinguish between **Network Gross Merchandise Value (GMV)** (order total amounts) and **Total Retail Collections** (ledger collections).

### 5.3 API DTO & Frontend Alignment
1. Ensure all existing JSON response keys (`totalRevenue`, `collectedRevenue`, `todayRevenue`, `periodRevenue`, `totalGrossSales`, `pendingCodAmount`, etc.) remain populated with authoritative ledger data to preserve 100% backward compatibility for existing frontend consumers.
2. Add explicit ledger-backed fields:
   - `grossCollections`
   - `netCollections`
   - `totalRefunds`
3. Frontend labels in `OwnerAnalyticsPage` and `OwnerOverviewPage` already display:
   - "Total Gross Demand" (₹ totalGrossSales)
   - "Collected Revenue" (₹ collectedRevenue)
   - "Realized Revenue" (₹ totalRevenue)
   - "Today's Revenue" (₹ todayRevenue)
   By feeding true ledger-derived amounts into these fields, the frontend immediately displays verified financial figures without breaking UI layouts.

---

## 6. Audit Conclusion & Approval

The audit is complete. The pathway to overhauling the queries is well-defined:
- No database migrations are required (V60 already provides all necessary tables, columns, indexes, and triggers).
- No historical data backfills or destructive updates will be run.
- All aggregations will strictly execute against `order_payment_transactions` with proper shop tenancy isolation (`t.shop.id = :shopId`).

Proceeding to Phase 1 & 2: Defining and implementing ledger-backed analytics queries.
