package com.cakeplatform.api.modules.shop.service;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.TextStyle;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class AnalyticsServiceTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private com.cakeplatform.api.modules.shop.CouponRepository couponRepository;

    @Mock
    private ShopAccessValidator shopAccessValidator;

    @Mock
    private com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository transactionRepository;

    @InjectMocks
    private AnalyticsService analyticsService;

    private Shop shopA;
    private Shop shopB;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(analyticsService, "configuredTimezone", "Asia/Kolkata");

        shopA = new Shop();
        shopA.setId(101L);
        shopA.setBusinessName("Artisan Bakery A");

        shopB = new Shop();
        shopB.setId(202L);
        shopB.setBusinessName("Artisan Bakery B");
    }

    @Test
    @DisplayName("Phase 2.10.8N: Realized Revenue Calculation derives strictly from Authoritative Ledger")
    void testRealizedRevenueRule() {
        // Setup Shop A
        when(shopAccessValidator.getValidShopForOwner(1L)).thenReturn(shopA);
        when(orderRepository.countVisibleOrdersByShopId(101L)).thenReturn(6L);

        // Authoritative Ledger Collections:
        // Gross Collections: ₹2000.00
        // Correction Reversals: ₹100.00
        // Settled Refunds: ₹400.00
        // Net Collections = 2000 - 100 - 400 = ₹1500.00
        BigDecimal grossCollections = new BigDecimal("2000.00");
        BigDecimal correctionReversals = new BigDecimal("100.00");
        BigDecimal settledRefunds = new BigDecimal("400.00");
        BigDecimal expectedNetCollections = new BigDecimal("1500.00");

        when(transactionRepository.sumAmountByShopIdAndEntryType(101L, "COLLECTION")).thenReturn(grossCollections);
        when(transactionRepository.sumAmountByShopIdAndEntryType(101L, "CORRECTION_REVERSAL")).thenReturn(correctionReversals);
        when(transactionRepository.sumAmountByShopIdAndEntryType(101L, "REFUND")).thenReturn(settledRefunds);
        when(orderRepository.sumGrossSalesByShopId(anyLong())).thenReturn(new java.math.BigDecimal("5000.00"));
        when(orderRepository.findRecentValidOrders(eq(101L), any(LocalDateTime.class))).thenReturn(Collections.emptyList());
        when(orderRepository.findTopSellingProductsWithRevenueByShopId(eq(101L), any(PageRequest.class))).thenReturn(Collections.emptyList());

        Map<String, Object> result = analyticsService.getDashboardAnalytics(1L);

        assertNotNull(result);
        assertEquals(101L, result.get("shopId"));
        assertEquals(6L, result.get("totalOrders"));
        assertEquals(expectedNetCollections, result.get("totalRevenue"));
        assertEquals(expectedNetCollections, result.get("netCollections"));
        assertEquals(grossCollections, result.get("grossCollections"));
        assertEquals(settledRefunds, result.get("settledRefunds"));
        verify(transactionRepository).sumAmountByShopIdAndEntryType(101L, "COLLECTION");
        verify(transactionRepository).sumAmountByShopIdAndEntryType(101L, "REFUND");
    }

    @Test
    @DisplayName("G-H: 7-Day Real Sales Velocity Aggregation with Zero-Sales Days")
    void testSevenDayVelocityAggregation() {
        when(shopAccessValidator.getValidShopForOwner(1L)).thenReturn(shopA);
        when(orderRepository.countVisibleOrdersByShopId(101L)).thenReturn(2L);
        when(transactionRepository.sumAmountByShopIdAndEntryType(101L, "COLLECTION")).thenReturn(new BigDecimal("2200.00"));
        when(orderRepository.sumGrossSalesByShopId(anyLong())).thenReturn(new java.math.BigDecimal("5000.00"));

        LocalDate today = LocalDate.now(analyticsService.getOperationalZone());
        LocalDate twoDaysAgo = today.minusDays(2);

        Order orderToday = new Order();
        orderToday.setId(1L);
        orderToday.setShop(shopA);
        orderToday.setTotalAmount(new BigDecimal("1500.00"));
        orderToday.setOrderStatus("CONFIRMED");
        orderToday.setPaymentStatus("PAID");
        orderToday.setCreatedAt(today.atTime(14, 30));

        Order orderTwoDaysAgo = new Order();
        orderTwoDaysAgo.setId(2L);
        orderTwoDaysAgo.setShop(shopA);
        orderTwoDaysAgo.setTotalAmount(new BigDecimal("700.00"));
        orderTwoDaysAgo.setOrderStatus("DELIVERED");
        orderTwoDaysAgo.setPaymentStatus("PAID");
        orderTwoDaysAgo.setCreatedAt(twoDaysAgo.atTime(10, 15));

        when(orderRepository.findRecentValidOrders(eq(101L), any(LocalDateTime.class)))
                .thenReturn(List.of(orderToday, orderTwoDaysAgo));
        when(orderRepository.findTopSellingProductsWithRevenueByShopId(eq(101L), any(PageRequest.class)))
                .thenReturn(Collections.emptyList());

        Map<String, Object> result = analyticsService.getDashboardAnalytics(1L);

        @SuppressWarnings("unchecked")
        Map<String, BigDecimal> salesByDay = (Map<String, BigDecimal>) result.get("salesByDay");
        assertNotNull(salesByDay);
        assertEquals(7, salesByDay.size(), "Must contain exactly 7 calendar days");

        String todayKey = today.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH);
        String twoDaysAgoKey = twoDaysAgo.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH);

        assertEquals(new BigDecimal("1500.00"), salesByDay.get(todayKey));
        assertEquals(new BigDecimal("700.00"), salesByDay.get(twoDaysAgoKey));

        // Verify zero-sales days return exactly 0.00, not null
        int zeroDaysCount = 0;
        for (Map.Entry<String, BigDecimal> entry : salesByDay.entrySet()) {
            if (!entry.getKey().equals(todayKey) && !entry.getKey().equals(twoDaysAgoKey)) {
                assertEquals(BigDecimal.ZERO, entry.getValue(), "Zero sales day must return 0.00");
                zeroDaysCount++;
            }
        }
        assertEquals(5, zeroDaysCount, "Exactly 5 days must have zero sales");
    }

    @Test
    @DisplayName("I-J: Top 5 Selling Products from OrderItem Snapshot and Empty Handling")
    void testTopSellingProducts() {
        when(shopAccessValidator.getValidShopForOwner(1L)).thenReturn(shopA);
        when(orderRepository.countVisibleOrdersByShopId(101L)).thenReturn(10L);
        when(transactionRepository.sumAmountByShopIdAndEntryType(101L, "COLLECTION")).thenReturn(new BigDecimal("8500.00"));
        when(orderRepository.sumGrossSalesByShopId(anyLong())).thenReturn(new java.math.BigDecimal("5000.00"));
        when(orderRepository.findRecentValidOrders(eq(101L), any(LocalDateTime.class)))
                .thenReturn(Collections.emptyList());

        List<Object[]> mockTopProducts = List.of(
                new Object[]{"Belgian Chocolate Truffle", 42L, new java.math.BigDecimal("1200.00")},
                new Object[]{"Red Velvet Supreme", 28L, new java.math.BigDecimal("900.00")},
                new Object[]{"Fresh Mango Delight", 19L, new java.math.BigDecimal("600.00")},
                new Object[]{"Lotus Biscoff Cheesecake", 15L, new java.math.BigDecimal("400.00")},
                new Object[]{"Pineapple Classic", 8L, new java.math.BigDecimal("200.00")}
        );
        when(orderRepository.findTopSellingProductsWithRevenueByShopId(eq(101L), eq(PageRequest.of(0, 5))))
                .thenReturn(mockTopProducts);

        Map<String, Object> result = analyticsService.getDashboardAnalytics(1L);

        @SuppressWarnings("unchecked")
        Map<String, Integer> topProducts = (Map<String, Integer>) result.get("topSellingProducts");
        assertNotNull(topProducts);
        assertEquals(5, topProducts.size());
        assertEquals(42, topProducts.get("Belgian Chocolate Truffle"));
        assertEquals(28, topProducts.get("Red Velvet Supreme"));
        assertEquals(19, topProducts.get("Fresh Mango Delight"));
        assertEquals(15, topProducts.get("Lotus Biscoff Cheesecake"));
        assertEquals(8, topProducts.get("Pineapple Classic"));
    }

    @Test
    @DisplayName("Zero-Data Shop: Returns valid empty/zero structures (never null, never fake)")
    void testZeroDataBakery() {
        when(shopAccessValidator.getValidShopForOwner(1L)).thenReturn(shopA);
        when(orderRepository.countVisibleOrdersByShopId(101L)).thenReturn(0L);
        when(transactionRepository.sumAmountByShopIdAndEntryType(101L, "COLLECTION")).thenReturn(BigDecimal.ZERO);
        when(orderRepository.sumGrossSalesByShopId(anyLong())).thenReturn(new java.math.BigDecimal("5000.00"));
        when(orderRepository.findRecentValidOrders(eq(101L), any(LocalDateTime.class)))
                .thenReturn(Collections.emptyList());
        when(orderRepository.findTopSellingProductsWithRevenueByShopId(eq(101L), any(PageRequest.class)))
                .thenReturn(Collections.emptyList());

        Map<String, Object> result = analyticsService.getDashboardAnalytics(1L);

        assertNotNull(result);
        assertEquals(0L, result.get("totalOrders"));
        assertEquals(BigDecimal.ZERO, result.get("totalRevenue"));

        @SuppressWarnings("unchecked")
        Map<String, Integer> topProducts = (Map<String, Integer>) result.get("topSellingProducts");
        assertNotNull(topProducts);
        assertTrue(topProducts.isEmpty(), "Zero sales must return empty top products map");

        @SuppressWarnings("unchecked")
        Map<String, BigDecimal> salesByDay = (Map<String, BigDecimal>) result.get("salesByDay");
        assertNotNull(salesByDay);
        assertEquals(7, salesByDay.size());
        for (BigDecimal val : salesByDay.values()) {
            assertEquals(BigDecimal.ZERO, val, "All 7 days must be 0.00 for brand new shop");
        }
    }

    @Test
    @DisplayName("K-M: Multi-Tenant Isolation (Shop A vs Shop B)")
    void testMultiTenantIsolation() {
        // Setup Owner 1 -> Shop A (₹1,000, Belgian Chocolate Truffle)
        when(shopAccessValidator.getValidShopForOwner(1L)).thenReturn(shopA);
        when(orderRepository.countVisibleOrdersByShopId(101L)).thenReturn(1L);
        when(transactionRepository.sumAmountByShopIdAndEntryType(101L, "COLLECTION")).thenReturn(new BigDecimal("1000.00"));
        when(orderRepository.sumGrossSalesByShopId(anyLong())).thenReturn(new java.math.BigDecimal("5000.00"));
        when(orderRepository.findRecentValidOrders(eq(101L), any(LocalDateTime.class))).thenReturn(Collections.emptyList());
        List<Object[]> mockProductsA = Collections.singletonList(new Object[]{"Belgian Chocolate Truffle", 1L, new java.math.BigDecimal("1200.00")});
        when(orderRepository.findTopSellingProductsWithRevenueByShopId(eq(101L), eq(PageRequest.of(0, 5))))
                .thenReturn(mockProductsA);

        // Setup Owner 2 -> Shop B (₹5,000, Red Velvet Supreme)
        when(shopAccessValidator.getValidShopForOwner(2L)).thenReturn(shopB);
        when(orderRepository.countVisibleOrdersByShopId(202L)).thenReturn(3L);
        when(transactionRepository.sumAmountByShopIdAndEntryType(202L, "COLLECTION")).thenReturn(new BigDecimal("5000.00"));
        when(orderRepository.sumGrossSalesByShopId(anyLong())).thenReturn(new java.math.BigDecimal("5000.00"));
        when(orderRepository.findRecentValidOrders(eq(202L), any(LocalDateTime.class))).thenReturn(Collections.emptyList());
        List<Object[]> mockProductsB = Collections.singletonList(new Object[]{"Red Velvet Supreme", 5L, new java.math.BigDecimal("900.00")});
        when(orderRepository.findTopSellingProductsWithRevenueByShopId(eq(202L), eq(PageRequest.of(0, 5))))
                .thenReturn(mockProductsB);

        // Execute for Owner 1
        Map<String, Object> resultA = analyticsService.getDashboardAnalytics(1L);
        assertEquals(101L, resultA.get("shopId"));
        assertEquals(new BigDecimal("1000.00"), resultA.get("totalRevenue"));
        @SuppressWarnings("unchecked")
        Map<String, Integer> topProductsA = (Map<String, Integer>) resultA.get("topSellingProducts");
        assertTrue(topProductsA.containsKey("Belgian Chocolate Truffle"));
        assertFalse(topProductsA.containsKey("Red Velvet Supreme"), "Shop A must NEVER see Shop B products");

        // Execute for Owner 2
        Map<String, Object> resultB = analyticsService.getDashboardAnalytics(2L);
        assertEquals(202L, resultB.get("shopId"));
        assertEquals(new BigDecimal("5000.00"), resultB.get("totalRevenue"));
        @SuppressWarnings("unchecked")
        Map<String, Integer> topProductsB = (Map<String, Integer>) resultB.get("topSellingProducts");
        assertTrue(topProductsB.containsKey("Red Velvet Supreme"));
        assertFalse(topProductsB.containsKey("Belgian Chocolate Truffle"), "Shop B must NEVER see Shop A products");
    }

    @Test
    @DisplayName("M3 TZ: AnalyticsService uses shop timezone and converts start boundary to UTC for Order.createdAt")
    void testShopTimezoneBoundariesAndUtcConversion() {
        // --- Shop A in Asia/Kolkata (UTC+05:30) ---
        shopA.setTimezone("Asia/Kolkata");
        ZoneId ist = ZoneId.of("Asia/Kolkata");
        LocalDate istToday = LocalDate.now(ist);
        LocalDate istStart = istToday.minusDays(6);
        LocalDateTime expectedIstStartUtc = LocalDateTime.ofInstant(istStart.atStartOfDay(ist).toInstant(), ZoneOffset.UTC);

        // Order at 00:05 IST today == 18:35 UTC yesterday (must map to istToday)
        Order istEarlyToday = new Order();
        istEarlyToday.setTotalAmount(new BigDecimal("450.00"));
        istEarlyToday.setCreatedAt(LocalDateTime.ofInstant(istToday.atTime(0, 5).atZone(ist).toInstant(), ZoneOffset.UTC));

        // Order at 23:55 IST yesterday == 18:25 UTC yesterday (must map to istToday.minusDays(1))
        Order istLateYesterday = new Order();
        istLateYesterday.setTotalAmount(new BigDecimal("300.00"));
        istLateYesterday.setCreatedAt(LocalDateTime.ofInstant(istToday.minusDays(1).atTime(23, 55).atZone(ist).toInstant(), ZoneOffset.UTC));

        // Order before 7d window (istStart - 1 day at 23:50 IST) -> excluded by dateLookup
        Order istBeforeWindow = new Order();
        istBeforeWindow.setTotalAmount(new BigDecimal("999.00"));
        istBeforeWindow.setCreatedAt(LocalDateTime.ofInstant(istStart.minusDays(1).atTime(23, 50).atZone(ist).toInstant(), ZoneOffset.UTC));

        when(shopAccessValidator.getValidShopForOwner(1L)).thenReturn(shopA);
        when(orderRepository.countVisibleOrdersByShopId(101L)).thenReturn(3L);
        when(orderRepository.sumGrossSalesByShopId(101L)).thenReturn(new BigDecimal("1749.00"));
        when(orderRepository.findRecentValidOrders(eq(101L), any(LocalDateTime.class)))
                .thenReturn(List.of(istEarlyToday, istLateYesterday, istBeforeWindow));
        when(orderRepository.findTopSellingProductsWithRevenueByShopId(eq(101L), any(PageRequest.class)))
                .thenReturn(Collections.emptyList());

        Map<String, Object> istRes = analyticsService.getDashboardAnalytics(1L, "7d");
        verify(orderRepository).findRecentValidOrders(101L, expectedIstStartUtc);
        assertEquals(0, new BigDecimal("750.00").compareTo((BigDecimal) istRes.get("periodRevenue")));
        assertEquals(2, istRes.get("periodOrders"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> istDaily = (List<Map<String, Object>>) istRes.get("dailyData");
        Map<String, Object> istTodayPoint = istDaily.stream()
                .filter(p -> istToday.toString().equals(p.get("date"))).findFirst().orElseThrow();
        Map<String, Object> istYestPoint = istDaily.stream()
                .filter(p -> istToday.minusDays(1).toString().equals(p.get("date"))).findFirst().orElseThrow();
        assertEquals(0, new BigDecimal("450.00").compareTo((BigDecimal) istTodayPoint.get("revenue")));
        assertEquals(0, new BigDecimal("300.00").compareTo((BigDecimal) istYestPoint.get("revenue")));

        // --- Shop B in America/New_York (UTC-05:00) ---
        shopB.setTimezone("America/New_York");
        ZoneId ny = ZoneId.of("America/New_York");
        LocalDate nyToday = LocalDate.now(ny);
        LocalDate nyStart = nyToday.minusDays(6);
        LocalDateTime expectedNyStartUtc = LocalDateTime.ofInstant(nyStart.atStartOfDay(ny).toInstant(), ZoneOffset.UTC);

        // Order at 23:30 EST yesterday == 04:30 UTC today (must map to nyToday.minusDays(1))
        Order nyLateYesterday = new Order();
        nyLateYesterday.setTotalAmount(new BigDecimal("600.00"));
        nyLateYesterday.setCreatedAt(LocalDateTime.ofInstant(nyToday.minusDays(1).atTime(23, 30).atZone(ny).toInstant(), ZoneOffset.UTC));

        when(shopAccessValidator.getValidShopForOwner(2L)).thenReturn(shopB);
        when(orderRepository.countVisibleOrdersByShopId(202L)).thenReturn(1L);
        when(orderRepository.sumGrossSalesByShopId(202L)).thenReturn(new BigDecimal("600.00"));
        when(orderRepository.findRecentValidOrders(eq(202L), any(LocalDateTime.class)))
                .thenReturn(List.of(nyLateYesterday));
        when(orderRepository.findTopSellingProductsWithRevenueByShopId(eq(202L), any(PageRequest.class)))
                .thenReturn(Collections.emptyList());

        Map<String, Object> nyRes = analyticsService.getDashboardAnalytics(2L, "7d");
        verify(orderRepository).findRecentValidOrders(202L, expectedNyStartUtc);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> nyDaily = (List<Map<String, Object>>) nyRes.get("dailyData");
        Map<String, Object> nyYestPoint = nyDaily.stream()
                .filter(p -> nyToday.minusDays(1).toString().equals(p.get("date"))).findFirst().orElseThrow();
        assertEquals(0, new BigDecimal("600.00").compareTo((BigDecimal) nyYestPoint.get("revenue")));
    }
}
