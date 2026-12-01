package com.cakeplatform.api.modules.shop.service;

import com.cakeplatform.api.modules.interaction.CustomCakeRequest;
import com.cakeplatform.api.modules.interaction.CustomCakeRequestRepository;
import com.cakeplatform.api.modules.interaction.Enquiry;
import com.cakeplatform.api.modules.interaction.EnquiryRepository;
import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.product.Product;
import com.cakeplatform.api.modules.product.ProductRepository;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.dto.CustomerProfileResponse;
import com.cakeplatform.api.modules.shop.dto.OwnerDashboardStatsResponse;
import com.cakeplatform.api.modules.shop.dto.OwnerGlobalSearchResponse;
import com.cakeplatform.api.modules.subscription.Subscription;
import com.cakeplatform.api.modules.subscription.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class OwnerDashboardService {

    private final ShopRepository shopRepository;
    private final ProductRepository productRepository;
    private final OrderRepository orderRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final EnquiryRepository enquiryRepository;
    private final CustomCakeRequestRepository customCakeRequestRepository;
    private final com.cakeplatform.api.modules.security.ShopAccessValidator shopAccessValidator;
    private final OperatingHoursService operatingHoursService;
    private final OrderPaymentTransactionRepository transactionRepository;

    @Autowired
    public OwnerDashboardService(
            ShopRepository shopRepository,
            ProductRepository productRepository,
            OrderRepository orderRepository,
            SubscriptionRepository subscriptionRepository,
            EnquiryRepository enquiryRepository,
            CustomCakeRequestRepository customCakeRequestRepository,
            com.cakeplatform.api.modules.security.ShopAccessValidator shopAccessValidator,
            OperatingHoursService operatingHoursService,
            OrderPaymentTransactionRepository transactionRepository) {
        this.shopRepository = shopRepository;
        this.productRepository = productRepository;
        this.orderRepository = orderRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.enquiryRepository = enquiryRepository;
        this.customCakeRequestRepository = customCakeRequestRepository;
        this.shopAccessValidator = shopAccessValidator;
        this.operatingHoursService = operatingHoursService;
        this.transactionRepository = transactionRepository;
    }

    // Backwards-compatible constructor for existing tests
    public OwnerDashboardService(
            ShopRepository shopRepository,
            ProductRepository productRepository,
            OrderRepository orderRepository,
            SubscriptionRepository subscriptionRepository,
            EnquiryRepository enquiryRepository,
            CustomCakeRequestRepository customCakeRequestRepository,
            com.cakeplatform.api.modules.security.ShopAccessValidator shopAccessValidator,
            OperatingHoursService operatingHoursService) {
        this(shopRepository, productRepository, orderRepository, subscriptionRepository,
             enquiryRepository, customCakeRequestRepository, shopAccessValidator, operatingHoursService, null);
    }

        public OwnerDashboardStatsResponse getDashboardStats(Long ownerId) {
        Shop shop = shopAccessValidator.validateDashboardAccess(ownerId);
        Long shopId = shop.getId();

        OwnerDashboardStatsResponse stats = new OwnerDashboardStatsResponse();
        
        // Products
        stats.setTotalProducts(productRepository.countByShopId(shopId));
        stats.setActiveProducts(productRepository.countByShopIdAndStatusAndAvailability(shopId, "ACTIVE", true));
        
        // Orders
        stats.setTotalOrders(orderRepository.countVisibleOrdersByShopId(shopId));
        stats.setPendingOrders(orderRepository.countPendingOrdersByShopId(shopId));
        
        // Revenue (Authoritative Retail Payment Ledger - Phase 2.10.8N)
        BigDecimal grossCollections = transactionRepository.sumAmountByShopIdAndEntryType(shopId, "COLLECTION");
        BigDecimal correctionReversals = transactionRepository.sumAmountByShopIdAndEntryType(shopId, "CORRECTION_REVERSAL");
        BigDecimal settledRefunds = transactionRepository.sumAmountByShopIdAndEntryType(shopId, "REFUND");
        BigDecimal netCollections = (grossCollections != null ? grossCollections : BigDecimal.ZERO)
                .subtract(correctionReversals != null ? correctionReversals : BigDecimal.ZERO)
                .subtract(settledRefunds != null ? settledRefunds : BigDecimal.ZERO);
        if (netCollections.compareTo(BigDecimal.ZERO) < 0) {
            netCollections = BigDecimal.ZERO;
        }
        stats.setTotalRevenue(netCollections);
        
        // Status
        stats.setShopStatus(shop.getStatus().name());
        
        // Subscription Status
        List<Subscription> subscriptions = subscriptionRepository.findByShopId(shopId);
        if (!subscriptions.isEmpty()) {
            stats.setSubscriptionStatus(subscriptions.get(0).getStatus().name());
        } else {
            stats.setSubscriptionStatus("NONE");
        }

        // Action Items & Server Authoritative Logic
        java.time.ZoneId shopZone = operatingHoursService.resolveZoneId(shop.getTimezone());
        java.time.LocalDate today = java.time.LocalDate.now(shopZone);
        java.time.ZonedDateTime localStart = today.atStartOfDay(shopZone);
        java.time.ZonedDateTime localEnd = today.plusDays(1).atStartOfDay(shopZone);
        java.time.LocalDateTime startOfDay = localStart.withZoneSameInstant(java.time.ZoneId.of("UTC")).toLocalDateTime();
        java.time.LocalDateTime endOfDay = localEnd.withZoneSameInstant(java.time.ZoneId.of("UTC")).toLocalDateTime();
        
        long pendingConfOrders = orderRepository.countPendingConfirmationOrdersForShop(shopId);
        
        List<Object[]> pendingCodResults = orderRepository.sumPendingCodForShop(shopId);
        BigDecimal pendingCodAmount = BigDecimal.ZERO;
        long pendingCodOrders = 0;
        if (!pendingCodResults.isEmpty()) {
            Object[] row = pendingCodResults.get(0);
            pendingCodAmount = (BigDecimal) row[0];
            pendingCodOrders = ((Number) row[1]).longValue();
        }

        Instant todayStartInstant = localStart.toInstant();
        Instant todayEndInstant = localEnd.toInstant();
        BigDecimal todayGrossCollections = transactionRepository.sumAmountByShopIdAndEntryTypeBetween(
                shopId, "COLLECTION", todayStartInstant, todayEndInstant);
        BigDecimal todayReversals = transactionRepository.sumAmountByShopIdAndEntryTypeBetween(
                shopId, "CORRECTION_REVERSAL", todayStartInstant, todayEndInstant);
        BigDecimal todayRefunds = transactionRepository.sumAmountByShopIdAndEntryTypeBetween(
                shopId, "REFUND", todayStartInstant, todayEndInstant);
        BigDecimal todayRevenue = (todayGrossCollections != null ? todayGrossCollections : BigDecimal.ZERO)
                .subtract(todayReversals != null ? todayReversals : BigDecimal.ZERO)
                .subtract(todayRefunds != null ? todayRefunds : BigDecimal.ZERO);
        // Note: Lifetime totalRevenue is clamped at line 100 because lifetime cumulative collections cannot be negative.
        // Today's revenue represents period net cash flow and legitimately allows negative values when refunds exceed collections.

        long todayDeliveries = orderRepository.countDeliveriesForShopByDateRange(shopId, today, today.plusDays(1));
        long unscheduledDeliveries = orderRepository.countUnscheduledDeliveriesForShopByDateRange(shopId, today, today.plusDays(1));
        
        long pendingCustomEnquiries = customCakeRequestRepository.countByShopIdAndStatus(shopId, "PENDING");
                
        long inactiveCatalogCakes = Math.max(0, stats.getTotalProducts() - stats.getActiveProducts());

        stats.setTodayRevenue(todayRevenue);
        stats.setTodayDeliveries(todayDeliveries);
        stats.setPendingConfirmationOrders(pendingConfOrders);
        stats.setPendingCodOrders(pendingCodOrders);
        stats.setPendingCodAmount(pendingCodAmount);
        stats.setUnscheduledTodayDeliveries(unscheduledDeliveries);
        stats.setPendingCustomEnquiries(pendingCustomEnquiries);
        stats.setTotalActionItems(pendingConfOrders + unscheduledDeliveries + pendingCustomEnquiries + inactiveCatalogCakes + pendingCodOrders);

        return stats;
    }

    public OwnerGlobalSearchResponse globalSearch(Long ownerId, String rawQuery) {
        if (rawQuery == null || rawQuery.trim().length() < 2) {
            return new OwnerGlobalSearchResponse();
        }

        String query = rawQuery.trim();
        Shop shop = shopAccessValidator.getValidShopForOwner(ownerId);
        Long shopId = shop.getId();
        Pageable limit = PageRequest.of(0, 5);

        // 1. Orders
        List<Order> orders = orderRepository.findFilteredOrdersByShopId(shopId, null, null, query, limit).getContent();
        List<OwnerGlobalSearchResponse.OrderSearchResult> orderResults = orders.stream()
                .map(o -> OwnerGlobalSearchResponse.OrderSearchResult.builder()
                        .id(o.getId())
                        .orderNumber(o.getOrderNumber())
                        .customerName(o.getCustomerName())
                        .customerPhone(o.getCustomerPhone())
                        .totalAmount(o.getTotalAmount())
                        .orderStatus(o.getOrderStatus())
                        .paymentStatus(o.getPaymentStatus())
                        .createdAt(o.getCreatedAt())
                        .build())
                .collect(Collectors.toList());

        // 2. Products
        List<Product> products = productRepository.findByShopIdWithFilters(shopId, query, null, limit).getContent();
        List<OwnerGlobalSearchResponse.ProductSearchResult> productResults = products.stream()
                .map(p -> OwnerGlobalSearchResponse.ProductSearchResult.builder()
                        .id(p.getId())
                        .name(p.getName())
                        .price(p.getPrice())
                        .categoryName(p.getCategory() != null ? p.getCategory().getName() : null)
                        .imageUrl(p.getImageUrl())
                        .status(p.getStatus())
                        .availability(p.getAvailability())
                        .build())
                .collect(Collectors.toList());

        // 3. Customers
        List<CustomerProfileResponse> customers = orderRepository.searchCustomerProfilesByShopId(shopId, query, limit).getContent();
        List<OwnerGlobalSearchResponse.CustomerSearchResult> customerResults = customers.stream()
                .map(c -> OwnerGlobalSearchResponse.CustomerSearchResult.builder()
                        .name(c.getName())
                        .email(c.getEmail())
                        .mobile(c.getMobile())
                        .totalOrders(c.getTotalOrders())
                        .totalSpent(c.getTotalSpent())
                        .lastOrderDate(c.getLastOrderDate())
                        .build())
                .collect(Collectors.toList());

        // 4. Custom Cakes
        List<CustomCakeRequest> customCakes = customCakeRequestRepository.searchCustomCakesByShopId(shopId, query, limit);
        List<OwnerGlobalSearchResponse.CustomCakeSearchResult> customCakeResults = customCakes.stream()
                .map(c -> OwnerGlobalSearchResponse.CustomCakeSearchResult.builder()
                        .id(c.getId())
                        .customerName(c.getCustomerName())
                        .occasion(c.getOccasion())
                        .flavour(c.getFlavour())
                        .budget(c.getBudget())
                        .status(c.getStatus())
                        .createdAt(c.getCreatedAt())
                        .build())
                .collect(Collectors.toList());

        // 5. Inquiries
        List<Enquiry> enquiries = enquiryRepository.searchEnquiriesByShopId(shopId, null, null, query, limit).getContent();
        List<OwnerGlobalSearchResponse.EnquirySearchResult> enquiryResults = enquiries.stream()
                .map(e -> OwnerGlobalSearchResponse.EnquirySearchResult.builder()
                        .id(e.getId())
                        .customerName(e.getCustomerName())
                        .enquiryType(e.getEnquiryType())
                        .messageSnippet(e.getMessage() != null && e.getMessage().length() > 80 
                                ? e.getMessage().substring(0, 80) + "..." 
                                : e.getMessage())
                        .status(e.getStatus())
                        .createdAt(e.getCreatedAt())
                        .build())
                .collect(Collectors.toList());

        return OwnerGlobalSearchResponse.builder()
                .orders(orderResults)
                .products(productResults)
                .customers(customerResults)
                .customCakes(customCakeResults)
                .enquiries(enquiryResults)
                .build();
    }
}


