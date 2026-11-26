package com.cakeplatform.api.modules.shop.service;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.dto.DailyFulfillmentItemResponse;
import com.cakeplatform.api.modules.shop.dto.DailyOperationsSummaryResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class DailyOperationsService {

    private final OrderRepository orderRepository;
    private final OperatingHoursService operatingHoursService;
    private final com.cakeplatform.api.modules.security.ShopAccessValidator shopAccessValidator;

    /**
     * Calculates timezone-safe daily operations summary metrics for a bakery shop.
     * Separates Booked Orders from Fulfilled Orders and adheres to strict financial definitions.
     */
    @Transactional(readOnly = true)
    public DailyOperationsSummaryResponse getDailyOperationsSummary(Long ownerId, LocalDate requestedDate) {
        Shop shop = shopAccessValidator.getValidShopForOwner(ownerId);
        Long shopId = shop.getId();

        ZoneId zoneId = operatingHoursService.resolveZoneId(shop.getTimezone());
        LocalDate effectiveDate = requestedDate != null ? requestedDate : LocalDate.now(zoneId);

        // Calculate UTC start and end bounds for the shop's local day
        ZonedDateTime localDayStart = effectiveDate.atStartOfDay(zoneId);
        ZonedDateTime localDayEnd = effectiveDate.plusDays(1).atStartOfDay(zoneId);

        LocalDateTime utcStart = localDayStart.withZoneSameInstant(ZoneId.of("UTC")).toLocalDateTime();
        LocalDateTime utcEnd = localDayEnd.withZoneSameInstant(ZoneId.of("UTC")).toLocalDateTime();

        // 1. Orders Booked on Selected Date (Placed by customer during this local calendar day)
        long bookedOrdersCount = orderRepository.countBookedOrdersForShopBetween(shopId, utcStart, utcEnd);
        BigDecimal bookedOrdersGrossValue = orderRepository.sumBookedGrossValueForShopBetween(shopId, utcStart, utcEnd);

        // 2. Scheduled Fulfillment for Selected Date
        List<Order> fulfillmentOrders = orderRepository.findDailyFulfillmentOrdersForShop(shopId, effectiveDate);

        long scheduledFulfillmentCount = fulfillmentOrders.size();
        long scheduledDeliveriesCount = fulfillmentOrders.stream()
                .filter(o -> "HOME_DELIVERY".equalsIgnoreCase(o.getFulfillmentMethod()) || (o.getDeliveryAddress() != null && !o.getDeliveryAddress().isBlank()))
                .count();
        long scheduledPickupsCount = scheduledFulfillmentCount - scheduledDeliveriesCount;

        long pendingFulfillmentCount = fulfillmentOrders.stream()
                .filter(o -> {
                    String status = o.getOrderStatus() != null ? o.getOrderStatus().toUpperCase() : "";
                    return !status.equals("DELIVERED") && !status.equals("COMPLETED");
                })
                .count();

        long completedFulfillmentCount = scheduledFulfillmentCount - pendingFulfillmentCount;

        // 3. Realized Fulfilled Order Value for Selected Date
        BigDecimal fulfilledOrdersValue = orderRepository.sumFulfilledOrderValueForShopAndDate(shopId, effectiveDate);

        // 4 & 5. Payments Collected & Outstanding Balance
        // FINANCIAL DISCIPLINE: CakeStore retail payments currently do not have a double-entry payment ledger
        // tracking partial deposits, advances, or balance adjustments per order.
        // As mandated by business rules, we do NOT fabricate calculations or display misleading numbers.
        return DailyOperationsSummaryResponse.builder()
                .selectedDate(effectiveDate)
                .shopTimezone(zoneId.getId())
                .bookedOrdersCount(bookedOrdersCount)
                .bookedOrdersGrossValue(bookedOrdersGrossValue != null ? bookedOrdersGrossValue : BigDecimal.ZERO)
                .scheduledFulfillmentCount(scheduledFulfillmentCount)
                .scheduledDeliveriesCount(scheduledDeliveriesCount)
                .scheduledPickupsCount(scheduledPickupsCount)
                .pendingFulfillmentCount(pendingFulfillmentCount)
                .completedFulfillmentCount(completedFulfillmentCount)
                .fulfilledOrdersValue(fulfilledOrdersValue != null ? fulfilledOrdersValue : BigDecimal.ZERO)
                .paymentsCollected(null)
                .paymentsCollectedSupported(false)
                .paymentCollectionNote("Payments ledger integration pending (Phase 2.10.8B). Payments collected metric deferred to prevent misleading totals.")
                .outstandingBalance(null)
                .outstandingBalanceSupported(false)
                .balanceCalculationNote("Advance/partial payment tracking pending ledger schema. Outstanding balance deferred.")
                .unpaidOrdersCount(fulfillmentOrders.stream().filter(o -> !"PAID".equalsIgnoreCase(o.getPaymentStatus())).count())
                .build();
    }

    /**
     * Retrieves daily fulfillment orders with server-side filtering for the operations command center.
     */
    @Transactional(readOnly = true)
    public List<DailyFulfillmentItemResponse> getDailyFulfillment(Long ownerId, LocalDate requestedDate, String typeFilter, String statusFilter) {
        Shop shop = shopAccessValidator.getValidShopForOwner(ownerId);
        Long shopId = shop.getId();

        ZoneId zoneId = operatingHoursService.resolveZoneId(shop.getTimezone());
        LocalDate effectiveDate = requestedDate != null ? requestedDate : LocalDate.now(zoneId);

        List<Order> orders = orderRepository.findDailyFulfillmentOrdersForShop(shopId, effectiveDate);
        if (orders == null || orders.isEmpty()) {
            return Collections.emptyList();
        }

        return orders.stream()
                .filter(o -> {
                    if (typeFilter == null || typeFilter.isBlank() || "ALL".equalsIgnoreCase(typeFilter)) {
                        return true;
                    }
                    boolean isDelivery = "HOME_DELIVERY".equalsIgnoreCase(o.getFulfillmentMethod()) || 
                            (o.getDeliveryAddress() != null && !o.getDeliveryAddress().isBlank());
                    if ("DELIVERY".equalsIgnoreCase(typeFilter)) return isDelivery;
                    if ("PICKUP".equalsIgnoreCase(typeFilter)) return !isDelivery;
                    return true;
                })
                .filter(o -> {
                    if (statusFilter == null || statusFilter.isBlank() || "ALL".equalsIgnoreCase(statusFilter)) {
                        return true;
                    }
                    String s = o.getOrderStatus() != null ? o.getOrderStatus().toUpperCase() : "";
                    boolean isCompleted = s.equals("DELIVERED") || s.equals("COMPLETED");
                    if ("PENDING".equalsIgnoreCase(statusFilter)) return !isCompleted;
                    if ("COMPLETED".equalsIgnoreCase(statusFilter)) return isCompleted;
                    return true;
                })
                .map(this::mapToFulfillmentItem)
                .collect(Collectors.toList());
    }

    private DailyFulfillmentItemResponse mapToFulfillmentItem(Order o) {
        boolean isDelivery = "HOME_DELIVERY".equalsIgnoreCase(o.getFulfillmentMethod()) || 
                (o.getDeliveryAddress() != null && !o.getDeliveryAddress().isBlank());

        int itemCount = o.getItems() != null ? o.getItems().stream().mapToInt(item -> item.getQuantity() != null ? item.getQuantity() : 1).sum() : 0;
        
        String summaryText = "";
        String cakeMsg = null;
        if (o.getItems() != null && !o.getItems().isEmpty()) {
            summaryText = o.getItems().stream()
                    .map(it -> (it.getQuantity() != null ? it.getQuantity() : 1) + "x " + (it.getProductNameSnapshot() != null ? it.getProductNameSnapshot() : "Item"))
                    .collect(Collectors.joining(", "));
            cakeMsg = o.getItems().stream()
                    .map(com.cakeplatform.api.modules.order.OrderItem::getCakeMessage)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse(null);
        }

        String slotDetails = o.fetchDeliverySlotDetails();
        if (slotDetails == null || slotDetails.isBlank()) {
            slotDetails = "Unscheduled / Flexible";
        }

        return DailyFulfillmentItemResponse.builder()
                .id(o.getId())
                .orderNumber(o.getOrderNumber())
                .customerName(o.getCustomerName() != null ? o.getCustomerName() : "Guest Customer")
                .customerPhone(o.getCustomerPhone())
                .customerEmail(o.getCustomerEmail())
                .isDelivery(isDelivery)
                .fulfillmentMethod(isDelivery ? "HOME_DELIVERY" : "SELF_PICKUP")
                .deliveryAddress(o.getDeliveryAddress())
                .deliveryTimeSlot(slotDetails)
                .deliveryDate(o.getDeliveryDate())
                .orderStatus(o.getOrderStatus())
                .paymentStatus(o.getPaymentStatus())
                .paymentMethod(o.getPaymentMethod())
                .orderSource(o.getOrderSource() != null ? o.getOrderSource() : "ONLINE_STOREFRONT")
                .totalAmount(o.getTotalAmount())
                .itemCount(itemCount)
                .summaryText(summaryText)
                .cakeMessage(cakeMsg)
                .createdAt(o.getCreatedAt())
                .build();
    }
}
