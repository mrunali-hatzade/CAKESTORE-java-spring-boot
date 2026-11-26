package com.cakeplatform.api.modules.shop.service;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderItem;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.dto.DailyFulfillmentItemResponse;
import com.cakeplatform.api.modules.shop.dto.DailyOperationsSummaryResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DailyOperationsServiceTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OperatingHoursService operatingHoursService;

    @Mock
    private ShopAccessValidator shopAccessValidator;

    @InjectMocks
    private DailyOperationsService dailyOperationsService;

    private Shop mockShop;

    @BeforeEach
    void setUp() {
        mockShop = new Shop();
        mockShop.setId(10L);
        mockShop.setBusinessName("Sweet Delights Bakery");
        mockShop.setTimezone("Asia/Kolkata");
    }

    @Test
    @DisplayName("Should correctly calculate timezone-safe summary separating booked and fulfilled metrics")
    void testGetDailyOperationsSummary() {
        when(shopAccessValidator.getValidShopForOwner(1L)).thenReturn(mockShop);
        when(operatingHoursService.resolveZoneId("Asia/Kolkata")).thenReturn(ZoneId.of("Asia/Kolkata"));

        LocalDate date = LocalDate.of(2026, 11, 26);

        when(orderRepository.countBookedOrdersForShopBetween(eq(10L), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(5L);
        when(orderRepository.sumBookedGrossValueForShopBetween(eq(10L), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(new BigDecimal("4500.00"));

        Order deliveryOrder = new Order();
        deliveryOrder.setId(101L);
        deliveryOrder.setFulfillmentMethod("HOME_DELIVERY");
        deliveryOrder.setDeliveryAddress("123 Cake St");
        deliveryOrder.setOrderStatus("CONFIRMED");
        deliveryOrder.setPaymentStatus("PENDING");

        Order pickupOrder = new Order();
        pickupOrder.setId(102L);
        pickupOrder.setFulfillmentMethod("SELF_PICKUP");
        pickupOrder.setDeliveryAddress(null);
        pickupOrder.setOrderStatus("COMPLETED");
        pickupOrder.setPaymentStatus("PAID");

        when(orderRepository.findDailyFulfillmentOrdersForShop(10L, date))
                .thenReturn(List.of(deliveryOrder, pickupOrder));
        when(orderRepository.sumFulfilledOrderValueForShopAndDate(10L, date))
                .thenReturn(new BigDecimal("1200.00"));

        DailyOperationsSummaryResponse summary = dailyOperationsService.getDailyOperationsSummary(1L, date);

        assertNotNull(summary);
        assertEquals(date, summary.getSelectedDate());
        assertEquals("Asia/Kolkata", summary.getShopTimezone());
        assertEquals(5L, summary.getBookedOrdersCount());
        assertEquals(new BigDecimal("4500.00"), summary.getBookedOrdersGrossValue());

        assertEquals(2L, summary.getScheduledFulfillmentCount());
        assertEquals(1L, summary.getScheduledDeliveriesCount());
        assertEquals(1L, summary.getScheduledPickupsCount());
        assertEquals(1L, summary.getPendingFulfillmentCount());
        assertEquals(1L, summary.getCompletedFulfillmentCount());

        assertEquals(new BigDecimal("1200.00"), summary.getFulfilledOrdersValue());
        assertFalse(summary.isPaymentsCollectedSupported(), "Payments collected must not be fabricated without payment ledger");
        assertFalse(summary.isOutstandingBalanceSupported(), "Outstanding balance must not be fabricated without advance tracking");
    }

    @Test
    @DisplayName("Should correctly filter fulfillment orders by type and status")
    void testGetDailyFulfillmentFilters() {
        when(shopAccessValidator.getValidShopForOwner(1L)).thenReturn(mockShop);
        when(operatingHoursService.resolveZoneId("Asia/Kolkata")).thenReturn(ZoneId.of("Asia/Kolkata"));

        LocalDate date = LocalDate.of(2026, 11, 26);

        Order deliveryOrder = new Order();
        deliveryOrder.setId(101L);
        deliveryOrder.setOrderNumber("ORD-101");
        deliveryOrder.setFulfillmentMethod("HOME_DELIVERY");
        deliveryOrder.setDeliveryAddress("123 Cake St");
        deliveryOrder.setOrderStatus("CONFIRMED");
        deliveryOrder.setPaymentStatus("PENDING");
        deliveryOrder.setTotalAmount(new BigDecimal("1500.00"));
        deliveryOrder.setItems(new ArrayList<>());

        Order pickupOrder = new Order();
        pickupOrder.setId(102L);
        pickupOrder.setOrderNumber("ORD-102");
        pickupOrder.setFulfillmentMethod("SELF_PICKUP");
        pickupOrder.setDeliveryAddress(null);
        pickupOrder.setOrderStatus("COMPLETED");
        pickupOrder.setPaymentStatus("PAID");
        pickupOrder.setTotalAmount(new BigDecimal("800.00"));
        pickupOrder.setItems(new ArrayList<>());

        when(orderRepository.findDailyFulfillmentOrdersForShop(10L, date))
                .thenReturn(List.of(deliveryOrder, pickupOrder));

        // 1. Filter ALL
        List<DailyFulfillmentItemResponse> allItems = dailyOperationsService.getDailyFulfillment(1L, date, "ALL", "ALL");
        assertEquals(2, allItems.size());

        // 2. Filter DELIVERY only
        List<DailyFulfillmentItemResponse> deliveries = dailyOperationsService.getDailyFulfillment(1L, date, "DELIVERY", "ALL");
        assertEquals(1, deliveries.size());
        assertEquals("ORD-101", deliveries.get(0).getOrderNumber());

        // 3. Filter PICKUP only
        List<DailyFulfillmentItemResponse> pickups = dailyOperationsService.getDailyFulfillment(1L, date, "PICKUP", "ALL");
        assertEquals(1, pickups.size());
        assertEquals("ORD-102", pickups.get(0).getOrderNumber());

        // 4. Filter PENDING status only
        List<DailyFulfillmentItemResponse> pending = dailyOperationsService.getDailyFulfillment(1L, date, "ALL", "PENDING");
        assertEquals(1, pending.size());
        assertEquals("ORD-101", pending.get(0).getOrderNumber());

        // 5. Filter COMPLETED status only
        List<DailyFulfillmentItemResponse> completed = dailyOperationsService.getDailyFulfillment(1L, date, "ALL", "COMPLETED");
        assertEquals(1, completed.size());
        assertEquals("ORD-102", completed.get(0).getOrderNumber());
    }
}
