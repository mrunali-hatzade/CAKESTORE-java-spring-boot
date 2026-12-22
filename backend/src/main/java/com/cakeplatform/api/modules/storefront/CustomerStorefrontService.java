package com.cakeplatform.api.modules.storefront;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderItem;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.product.Product;
import com.cakeplatform.api.modules.product.ProductRepository;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.storefront.dto.GuestOrderRequest;
import com.cakeplatform.api.modules.storefront.dto.StorefrontShopResponse;
import com.cakeplatform.api.modules.storefront.dto.StorefrontOrderItem;
import com.cakeplatform.api.modules.storefront.dto.StorefrontDeliverySlotResponse;
import com.cakeplatform.api.modules.storefront.dto.StorefrontQuoteRequest;
import com.cakeplatform.api.modules.storefront.dto.StorefrontQuoteResponse;
import com.cakeplatform.api.modules.storefront.dto.ValidateCouponRequest;
import com.cakeplatform.api.modules.storefront.dto.ValidateCouponResponse;
import com.cakeplatform.api.modules.shop.ShopDeliveryConfig;
import com.cakeplatform.api.exception.PriceMismatchException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import com.cakeplatform.api.modules.storefront.dto.StorefrontShopSummaryDTO;
import com.cakeplatform.api.modules.storefront.dto.PopularCityDTO;
import com.cakeplatform.api.modules.storefront.dto.StorefrontStatsDTO;
import com.cakeplatform.api.modules.storefront.dto.ShopSummaryProjection;
import com.cakeplatform.api.modules.storefront.dto.PopularCityProjection;
import com.cakeplatform.api.modules.shop.BusinessType;
import com.cakeplatform.api.modules.shop.VerificationStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

@Service
public class CustomerStorefrontService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CustomerStorefrontService.class);

    private final ShopRepository shopRepository;
    private final ProductRepository productRepository;
    private final OrderRepository orderRepository;
    private final com.cakeplatform.api.modules.shop.CouponRepository couponRepository;
    private final com.cakeplatform.api.modules.notification.NotificationService notificationService;
    private final com.cakeplatform.api.modules.notification.AdminNotificationService adminNotificationService;
    private final com.cakeplatform.api.modules.interaction.CustomCakeRequestRepository customCakeRequestRepository;
    private final com.cakeplatform.api.modules.product.ProductCategoryRepository categoryRepository;
    private final com.cakeplatform.api.modules.shop.ShopDeliverySlotRepository deliverySlotRepository;
    private final com.cakeplatform.api.modules.shop.ShopBannerRepository shopBannerRepository;
    private final com.cakeplatform.api.modules.shop.ShopBusinessHoursRepository shopBusinessHoursRepository;
    private final com.cakeplatform.api.modules.shop.ShopDeliveryConfigRepository shopDeliveryConfigRepository;
    private final com.cakeplatform.api.modules.shop.ShopStorefrontSettingsRepository shopStorefrontSettingsRepository;
    private final com.cakeplatform.api.modules.shop.ShopCustomFormFieldRepository shopCustomFormFieldRepository;
    private final com.cakeplatform.api.modules.interaction.FeedbackRepository feedbackRepository;
    private final com.cakeplatform.api.modules.review.ProductReviewRepository productReviewRepository;
    private final com.cakeplatform.api.modules.subscription.SubscriptionRepository subscriptionRepository;
    private java.time.Clock clock = java.time.Clock.systemDefaultZone();
    private final com.cakeplatform.api.modules.user.UserRepository userRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setClock(java.time.Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.cakeplatform.api.modules.shop.ShopSocialLinkRepository shopSocialLinkRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.cakeplatform.api.modules.shop.service.DeliveryEligibilityService deliveryEligibilityService;

    public void setDeliveryEligibilityService(com.cakeplatform.api.modules.shop.service.DeliveryEligibilityService deliveryEligibilityService) {
        this.deliveryEligibilityService = deliveryEligibilityService;
    }

    private com.cakeplatform.api.modules.shop.service.DeliveryEligibilityService getDeliveryEligibilityService() {
        if (this.deliveryEligibilityService == null) {
            this.deliveryEligibilityService = new com.cakeplatform.api.modules.shop.service.DeliveryEligibilityService(null);
        }
        return this.deliveryEligibilityService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.cakeplatform.api.modules.shop.service.OperatingHoursService operatingHoursService;

    public void setOperatingHoursService(com.cakeplatform.api.modules.shop.service.OperatingHoursService operatingHoursService) {
        this.operatingHoursService = operatingHoursService;
    }

    private com.cakeplatform.api.modules.shop.service.OperatingHoursService getOperatingHoursService() {
        if (this.operatingHoursService == null) {
            this.operatingHoursService = new com.cakeplatform.api.modules.shop.service.OperatingHoursService();
        }
        return this.operatingHoursService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.cakeplatform.api.modules.notification.EmailService emailService;

    private final java.util.concurrent.ConcurrentHashMap<String, Long> sentCodEmailTimestamps = new java.util.concurrent.ConcurrentHashMap<>();

    public void setEmailService(com.cakeplatform.api.modules.notification.EmailService emailService) {
        this.emailService = emailService;
    }

    public void clearCodConfirmationEmailDeduplicationCache() {
        this.sentCodEmailTimestamps.clear();
    }


    @org.springframework.beans.factory.annotation.Autowired
    public CustomerStorefrontService(
            ShopRepository shopRepository,
            ProductRepository productRepository,
            OrderRepository orderRepository,
            com.cakeplatform.api.modules.shop.CouponRepository couponRepository,
            com.cakeplatform.api.modules.notification.NotificationService notificationService,
            com.cakeplatform.api.modules.notification.AdminNotificationService adminNotificationService,
            com.cakeplatform.api.modules.interaction.CustomCakeRequestRepository customCakeRequestRepository,
            com.cakeplatform.api.modules.product.ProductCategoryRepository categoryRepository,
            com.cakeplatform.api.modules.shop.ShopDeliverySlotRepository deliverySlotRepository,
            com.cakeplatform.api.modules.shop.ShopBannerRepository shopBannerRepository,
            com.cakeplatform.api.modules.shop.ShopBusinessHoursRepository shopBusinessHoursRepository,
            com.cakeplatform.api.modules.shop.ShopDeliveryConfigRepository shopDeliveryConfigRepository,
            com.cakeplatform.api.modules.shop.ShopStorefrontSettingsRepository shopStorefrontSettingsRepository,
            com.cakeplatform.api.modules.shop.ShopCustomFormFieldRepository shopCustomFormFieldRepository,
            com.cakeplatform.api.modules.interaction.FeedbackRepository feedbackRepository,
            com.cakeplatform.api.modules.review.ProductReviewRepository productReviewRepository,
            com.cakeplatform.api.modules.subscription.SubscriptionRepository subscriptionRepository,
            com.cakeplatform.api.modules.user.UserRepository userRepository
    ) {
        this.shopRepository = shopRepository;
        this.productRepository = productRepository;
        this.orderRepository = orderRepository;
        this.couponRepository = couponRepository;
        this.notificationService = notificationService;
        this.adminNotificationService = adminNotificationService;
        this.customCakeRequestRepository = customCakeRequestRepository;
        this.categoryRepository = categoryRepository;
        this.deliverySlotRepository = deliverySlotRepository;
        this.shopBannerRepository = shopBannerRepository;
        this.shopBusinessHoursRepository = shopBusinessHoursRepository;
        this.shopDeliveryConfigRepository = shopDeliveryConfigRepository;
        this.shopStorefrontSettingsRepository = shopStorefrontSettingsRepository;
        this.shopCustomFormFieldRepository = shopCustomFormFieldRepository;
        this.feedbackRepository = feedbackRepository;
        this.productReviewRepository = productReviewRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.userRepository = userRepository;
    }

    // Backward-compatible constructor for existing test suites
    public CustomerStorefrontService(
            ShopRepository shopRepository,
            ProductRepository productRepository,
            OrderRepository orderRepository,
            com.cakeplatform.api.modules.shop.CouponRepository couponRepository,
            com.cakeplatform.api.modules.notification.NotificationService notificationService,
            com.cakeplatform.api.modules.notification.AdminNotificationService adminNotificationService,
            com.cakeplatform.api.modules.interaction.CustomCakeRequestRepository customCakeRequestRepository,
            com.cakeplatform.api.modules.product.ProductCategoryRepository categoryRepository,
            com.cakeplatform.api.modules.shop.ShopDeliverySlotRepository deliverySlotRepository
    ) {
        this(
                shopRepository,
                productRepository,
                orderRepository,
                couponRepository,
                notificationService,
                adminNotificationService,
                customCakeRequestRepository,
                categoryRepository,
                deliverySlotRepository,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
    }

    public Shop getActiveShop(Long shopId) {
        Shop shop = shopRepository.findById(shopId)
                .orElseThrow(() -> new RuntimeException("Shop not found"));
        
        if (shop.getStatus() != ShopStatus.ACTIVE) {
            if (shop.getStatus() == ShopStatus.PENDING) {
                throw new RuntimeException("Shop is currently unavailable or pending approval");
            }
            throw new RuntimeException("Shop is currently unavailable");
        }

        // Enforce owner-disabled (vacation mode) and administrative marketplace restriction
        if (!Boolean.TRUE.equals(shop.getIsOwnerEnabled()) || Boolean.TRUE.equals(shop.getIsMarketplaceRestricted())) {
            throw new RuntimeException("Shop is currently unavailable");
        }
        
        // Enforce subscription validation matching ShopAccessValidator
        if (subscriptionRepository == null) {
            throw new IllegalStateException("Subscription validation requires subscriptionRepository");
        }
        
        if (!isShopSubscriptionValid(shopId)) {
            throw new RuntimeException("Storefront is currently unavailable due to an expired subscription");
        }
        return shop;
    }

    /**
     * Validate that the shop's latest subscription is present, active and not expired.
     * Returns false if no subscription, status is EXPIRED/SUSPENDED/CANCELLED, or expiry is before or equal to now.
     */
    public boolean isShopSubscriptionValid(Long shopId) {
        if (shopId == null || subscriptionRepository == null) {
            return false;
        }
        try {
            java.time.LocalDateTime now = (clock != null)
                    ? java.time.LocalDateTime.now(clock.withZone(java.time.ZoneOffset.UTC))
                    : java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);
            var activeOpt = subscriptionRepository.findFirstByShopIdAndStatusOrderByCreatedAtDesc(
                    shopId, com.cakeplatform.api.modules.subscription.SubscriptionStatus.ACTIVE);
            if (activeOpt.isPresent()) {
                var active = activeOpt.get();
                return active.getExpiryDate() != null && active.getExpiryDate().isAfter(now);
            }
            var latest = subscriptionRepository.findFirstByShopIdOrderByCreatedAtDesc(shopId).orElse(null);
            if (latest == null || latest.getStatus() == null) {
                return false;
            }
            switch (latest.getStatus()) {
                case PENDING:
                case EXPIRED:
                case SUSPENDED:
                case CANCELLED:
                    return false;
                default:
                    break;
            }
            // Expired if expiryDate is null or not after now (i.e., <= now)
            return latest.getExpiryDate() == null || latest.getExpiryDate().isAfter(now);
        } catch (Throwable t) {
            log.warn("Failed evaluating subscription cache condition for shopId {}: {}", shopId, t.getMessage());
            return false;
        }
    }

    @org.springframework.cache.annotation.Cacheable(value = "shopDetails", key = "#shopId", condition = "#shopId != null && #root.target.isShopSubscriptionValid(#shopId)")
    public StorefrontShopResponse getShopDetails(Long shopId) {
        Shop shop = getActiveShop(shopId);
        return mapToStorefrontShopResponse(shop);
    }

    public List<StorefrontShopResponse> searchShops(
            String state,
            String district,
            String city,
            String area,
            com.cakeplatform.api.modules.shop.BusinessType businessType,
            String search,
            String location
    ) {
        org.springframework.data.jpa.domain.Specification<Shop> spec =
                com.cakeplatform.api.modules.shop.ShopSpecification.filterShops(
                        state, district, city, area, businessType, search, location
                );
        List<Shop> allShops = shopRepository.findAll(spec);
        List<Shop> filteredShops = allShops.stream().filter(shop -> {
            // Enforce subscription validation; exclude shops without valid subscription
            if (subscriptionRepository != null && isShopSubscriptionValid(shop.getId())) {
                return true;
            }
            return false;
        }).collect(Collectors.toList());
        
        return filteredShops.stream()
                .map(this::mapToStorefrontShopResponse)
                .collect(Collectors.toList());
    }

    public List<StorefrontShopResponse> searchShopsByLocation(String location) {
        return searchShops(null, null, null, null, null, null, location);
    }

    private volatile List<PopularCityDTO> popularCitiesCache = null;
    private volatile long lastPopularCitiesCacheTime = 0L;
    private static final long POPULAR_CITIES_CACHE_TTL_MS = 15 * 60 * 1000L; // 15 minutes

    public List<PopularCityDTO> getPopularCities(int limit) {
        int effectiveLimit = limit > 0 ? Math.min(limit, 50) : 10;
        long now = System.currentTimeMillis();
        List<PopularCityDTO> cached = popularCitiesCache;
        if (cached != null && (now - lastPopularCitiesCacheTime) < POPULAR_CITIES_CACHE_TTL_MS) {
            return cached.stream().limit(effectiveLimit).collect(Collectors.toList());
        }
        synchronized (this) {
            cached = popularCitiesCache;
            if (cached != null && (System.currentTimeMillis() - lastPopularCitiesCacheTime) < POPULAR_CITIES_CACHE_TTL_MS) {
                return cached.stream().limit(effectiveLimit).collect(Collectors.toList());
            }
            List<PopularCityProjection> rows = shopRepository.findPopularCities();
            List<PopularCityDTO> freshList = rows.stream()
                    .map(r -> PopularCityDTO.builder()
                            .cityName(r.getCityName())
                            .stateName(r.getStateName())
                            .activeBakeryCount(r.getActiveBakeryCount())
                            .build())
                    .collect(Collectors.toList());
            popularCitiesCache = freshList;
            lastPopularCitiesCacheTime = System.currentTimeMillis();
            return freshList.stream().limit(effectiveLimit).collect(Collectors.toList());
        }
    }

    /**
     * Retrieve real-time storefront statistics directly from actual database records.
     * Never returns fabricated, estimated, or inflated figures.
     */
    public StorefrontStatsDTO getStorefrontStats() {
        long totalRegistered = shopRepository.count();
        long active = shopRepository.countByStatus(ShopStatus.ACTIVE);
        long verified = shopRepository.countByVerificationStatus(VerificationStatus.VERIFIED);
        long reviews = (productReviewRepository != null) ? productReviewRepository.count() : 0L;

        return StorefrontStatsDTO.builder()
                .totalRegisteredBakeries(totalRegistered)
                .activeBakeries(active)
                .verifiedBakeries(verified)
                .totalReviews(reviews)
                .build();
    }

    public Page<StorefrontShopSummaryDTO> discoverShopsPaged(
            String country,
            String state,
            String district,
            String city,
            String area,
            String pincode,
            BusinessType businessType,
            String search,
            String location,
            Double latitude,
            Double longitude,
            Double radiusKm,
            String sortBy,
            Boolean openNow,
            List<String> dietary,
            int page,
            int size
    ) {
        int effectivePage = Math.max(0, page);
        int effectiveSize = (size > 0) ? Math.min(size, 100) : 20;
        int offset = effectivePage * effectiveSize;

        String cleanCity = cleanParam(city);
        String cleanState = cleanParam(state);
        String cleanDistrict = cleanParam(district);
        String cleanArea = cleanParam(area);
        String cleanPincode = cleanParam(pincode);
        String cleanSearch = cleanParam(search);
        String cleanLocation = cleanParam(location);
        String businessTypeStr = businessType != null ? businessType.name() : null;

        boolean requireEggless = false;
        boolean requireVegan = false;
        boolean requireGlutenFree = false;
        if (dietary != null && !dietary.isEmpty()) {
            for (String d : dietary) {
                if (d == null) continue;
                String[] parts = d.split(",");
                for (String part : parts) {
                    String clean = part.trim().toUpperCase().replace("-", "_");
                    if ("EGGLESS".equals(clean)) requireEggless = true;
                    else if ("VEGAN".equals(clean)) requireVegan = true;
                    else if ("GLUTEN_FREE".equals(clean)) requireGlutenFree = true;
                }
            }
        }

        if (latitude != null && longitude != null) {
            double effectiveRadius = (radiusKm != null && radiusKm > 0) ? Math.min(radiusKm, 100.0) : 10.0;
            double latDelta = effectiveRadius / 111.0;
            double cosLat = Math.cos(Math.toRadians(latitude));
            if (cosLat < 0.0001) cosLat = 0.0001;
            double lngDelta = effectiveRadius / (111.0 * cosLat);
            double minLat = latitude - latDelta;
            double maxLat = latitude + latDelta;
            double minLng = longitude - lngDelta;
            double maxLng = longitude + lngDelta;

            String cleanSortBy = (sortBy != null && !sortBy.isBlank()) ? sortBy.trim().toLowerCase() : "distance";

            List<ShopSummaryProjection> projections;
            if ("newest".equals(cleanSortBy)) {
                projections = shopRepository.findNearbyActiveShopsOrderByNewest(
                        latitude, longitude, minLat, maxLat, minLng, maxLng, effectiveRadius,
                        cleanCity, cleanState, cleanDistrict, cleanArea, cleanPincode,
                        businessTypeStr, cleanSearch, openNow,
                        requireEggless, requireVegan, requireGlutenFree,
                        effectiveSize, offset
                );
            } else if ("rating".equals(cleanSortBy)) {
                projections = shopRepository.findNearbyActiveShopsOrderByRating(
                        latitude, longitude, minLat, maxLat, minLng, maxLng, effectiveRadius,
                        cleanCity, cleanState, cleanDistrict, cleanArea, cleanPincode,
                        businessTypeStr, cleanSearch, openNow,
                        requireEggless, requireVegan, requireGlutenFree,
                        effectiveSize, offset
                );
            } else {
                projections = shopRepository.findNearbyActiveShopsOrderByDistance(
                        latitude, longitude, minLat, maxLat, minLng, maxLng, effectiveRadius,
                        cleanCity, cleanState, cleanDistrict, cleanArea, cleanPincode,
                        businessTypeStr, cleanSearch, openNow,
                        requireEggless, requireVegan, requireGlutenFree,
                        effectiveSize, offset
                );
            }

            long total = shopRepository.countNearbyActiveShops(
                    latitude, longitude, minLat, maxLat, minLng, maxLng, effectiveRadius,
                    cleanCity, cleanState, cleanDistrict, cleanArea, cleanPincode,
                    businessTypeStr, cleanSearch, openNow,
                    requireEggless, requireVegan, requireGlutenFree
            );

            List<StorefrontShopSummaryDTO> content = projections.stream()
                    .map(this::mapProjectionToSummaryDTO)
                    .collect(Collectors.toList());
            enrichOpenStatus(content);
            return new PageImpl<>(content, PageRequest.of(effectivePage, effectiveSize), total);
        } else {
            String cleanSortBy = (sortBy != null && !sortBy.isBlank()) ? sortBy.trim().toLowerCase() : "rating";

            List<ShopSummaryProjection> projections;
            if ("newest".equals(cleanSortBy)) {
                projections = shopRepository.findActiveShopsWithSummaryOrderByNewest(
                        cleanCity, cleanState, cleanDistrict, cleanArea, cleanPincode,
                        businessTypeStr, cleanSearch, cleanLocation, openNow,
                        requireEggless, requireVegan, requireGlutenFree,
                        effectiveSize, offset
                );
            } else {
                projections = shopRepository.findActiveShopsWithSummaryOrderByRating(
                        cleanCity, cleanState, cleanDistrict, cleanArea, cleanPincode,
                        businessTypeStr, cleanSearch, cleanLocation, openNow,
                        requireEggless, requireVegan, requireGlutenFree,
                        effectiveSize, offset
                );
            }
            
            long total = shopRepository.countActiveShops(
                    cleanCity, cleanState, cleanDistrict, cleanArea, cleanPincode,
                    businessTypeStr, cleanSearch, cleanLocation, openNow,
                    requireEggless, requireVegan, requireGlutenFree
            );

            List<StorefrontShopSummaryDTO> content = projections.stream()
                    .map(this::mapProjectionToSummaryDTO)
                    .collect(Collectors.toList());
            enrichOpenStatus(content);
            return new PageImpl<>(content, PageRequest.of(effectivePage, effectiveSize), total);
        }
    }

    public Page<StorefrontShopSummaryDTO> discoverShopsPaged(
            String country,
            String state,
            String district,
            String city,
            String area,
            String pincode,
            BusinessType businessType,
            String search,
            String location,
            Double latitude,
            Double longitude,
            Double radiusKm,
            String sortBy,
            Boolean openNow,
            int page,
            int size
    ) {
        return discoverShopsPaged(country, state, district, city, area, pincode, businessType,
                search, location, latitude, longitude, radiusKm, sortBy, openNow, null, page, size);
    }

    public Page<StorefrontShopSummaryDTO> discoverShopsPaged(
            String country,
            String state,
            String district,
            String city,
            String area,
            String pincode,
            BusinessType businessType,
            String search,
            String location,
            Double latitude,
            Double longitude,
            Double radiusKm,
            String sortBy,
            int page,
            int size
    ) {
        return discoverShopsPaged(country, state, district, city, area, pincode, businessType,
                search, location, latitude, longitude, radiusKm, sortBy, false, page, size);
    }

    public List<StorefrontShopSummaryDTO> discoverShops(
            String country,
            String state,
            String district,
            String city,
            String area,
            String pincode,
            BusinessType businessType,
            String search,
            String location,
            Double latitude,
            Double longitude,
            Double radiusKm,
            String sortBy,
            Boolean openNow,
            List<String> dietary,
            Integer size
    ) {
        int effectiveSize = (size != null && size > 0) ? Math.min(size, 100) : 100;
        Page<StorefrontShopSummaryDTO> page = discoverShopsPaged(
                country, state, district, city, area, pincode, businessType,
                search, location, latitude, longitude, radiusKm, sortBy, openNow, dietary, 0, effectiveSize
        );
        return page.getContent();
    }

    public List<StorefrontShopSummaryDTO> discoverShops(
            String country,
            String state,
            String district,
            String city,
            String area,
            String pincode,
            BusinessType businessType,
            String search,
            String location,
            Double latitude,
            Double longitude,
            Double radiusKm,
            String sortBy,
            Boolean openNow,
            Integer size
    ) {
        return discoverShops(country, state, district, city, area, pincode, businessType,
                search, location, latitude, longitude, radiusKm, sortBy, openNow, null, size);
    }

    public List<StorefrontShopSummaryDTO> discoverShops(
            String country,
            String state,
            String district,
            String city,
            String area,
            String pincode,
            BusinessType businessType,
            String search,
            String location,
            Double latitude,
            Double longitude,
            Double radiusKm,
            String sortBy,
            Integer size
    ) {
        return discoverShops(country, state, district, city, area, pincode, businessType,
                search, location, latitude, longitude, radiusKm, sortBy, false, size);
    }

    public List<StorefrontShopSummaryDTO> discoverShops(
            String country,
            String state,
            String district,
            String city,
            String area,
            String pincode,
            BusinessType businessType,
            String search,
            String location,
            Double latitude,
            Double longitude,
            Double radiusKm,
            String sortBy
    ) {
        return discoverShops(country, state, district, city, area, pincode, businessType,
                search, location, latitude, longitude, radiusKm, sortBy, false, null);
    }

    private void enrichOpenStatus(List<StorefrontShopSummaryDTO> content) {
        if (content == null || content.isEmpty()) {
            return;
        }
        List<Long> shopIds = content.stream().map(StorefrontShopSummaryDTO::getId).collect(Collectors.toList());
        java.util.Map<Long, List<com.cakeplatform.api.modules.shop.ShopBusinessHours>> hoursByShop = new java.util.HashMap<>();
        if (shopBusinessHoursRepository != null) {
            try {
                hoursByShop = shopBusinessHoursRepository.findByShopIdIn(shopIds).stream()
                        .filter(h -> h.getShop() != null && h.getShop().getId() != null)
                        .collect(Collectors.groupingBy(h -> h.getShop().getId()));
            } catch (Exception e) {
                log.warn("Could not batch-fetch business hours: {}", e.getMessage());
            }
        }
        com.cakeplatform.api.modules.shop.service.OperatingHoursService ops = getOperatingHoursService();
        java.time.Instant now = clock.instant();
        for (StorefrontShopSummaryDTO dto : content) {
            List<com.cakeplatform.api.modules.shop.ShopBusinessHours> hours = hoursByShop.getOrDefault(dto.getId(), java.util.Collections.emptyList());
            boolean open = ops.isShopOpen(hours, dto.getTimezone(), now);
            dto.setIsOpenNow(open);
            dto.setOpenStatusText(ops.getOpenStatusText(hours, dto.getTimezone(), now));
        }
    }

    private StorefrontShopSummaryDTO mapProjectionToSummaryDTO(ShopSummaryProjection p) {
        BusinessType bType = null;
        if (p.getBusinessType() != null) {
            try {
                bType = BusinessType.fromString(p.getBusinessType());
            } catch (Exception ignored) {}
        }
        VerificationStatus vStatus = null;
        if (p.getVerificationStatus() != null) {
            try {
                vStatus = VerificationStatus.valueOf(p.getVerificationStatus());
            } catch (Exception ignored) {}
        }

        Double distanceKm = p.getDistanceKm();
        if (distanceKm != null) {
            distanceKm = Math.round(distanceKm * 100.0) / 100.0;
        }

        Double avgRating = p.getAvgRating();
        if (avgRating != null) {
            avgRating = Math.round(avgRating * 10.0) / 10.0;
        }

        boolean hideStreet = false;
        if (p.getHideStreetAddress() != null) {
            hideStreet = Boolean.TRUE.equals(p.getHideStreetAddress());
        } else if (shopStorefrontSettingsRepository != null) {
            hideStreet = shopStorefrontSettingsRepository.findByShopId(p.getId())
                    .map(s -> Boolean.TRUE.equals(s.getHideStreetAddress()))
                    .orElse(bType == BusinessType.HOME_BAKERY);
        } else {
            hideStreet = (bType == BusinessType.HOME_BAKERY);
        }
        return StorefrontShopSummaryDTO.builder()

                .id(p.getId())
                .businessName(p.getBusinessName())
                .description(p.getDescription())
                .businessType(bType)
                .businessCategory(p.getBusinessCategory())
                .logoUrl(p.getLogoUrl())
                .coverImageUrl(p.getCoverImageUrl())
                .address(hideStreet ? null : p.getAddress())
                .addressLine1(hideStreet ? null : p.getAddressLine1())
                .addressLine2(hideStreet ? null : p.getAddressLine2())
                .area(p.getArea())
                .city(p.getCity())
                .district(p.getDistrict())
                .state(p.getState())
                .pincode(p.getPincode())
                .country("India")
                .latitude(p.getLatitude())
                .longitude(p.getLongitude())
                .distanceKm(distanceKm)
                .status(p.getStatus())
                .verificationStatus(vStatus)
                .averageRating(avgRating)
                .totalReviews(p.getTotalReviews() != null ? p.getTotalReviews() : 0L)
                .isPureVeg(false)
                .timezone(p.getTimezone() != null ? p.getTimezone() : "Asia/Kolkata")
                .build();

    }

    private String cleanParam(String val) {
        if (val == null) return null;
        String trimmed = val.trim();
        if (trimmed.isEmpty() || isAllFilter(trimmed)) {
            return null;
        }
        return trimmed;
    }

    private boolean isAllFilter(String value) {
        String trimmed = value.trim().toLowerCase();
        return trimmed.equals("all") || trimmed.startsWith("all ");
    }

    public List<com.cakeplatform.api.modules.product.dto.CategoryResponse> getShopCategories(Long shopId) {
        getActiveShop(shopId);
        return categoryRepository.findNonEmptyByShopId(shopId);
    }

    public ShopDeliveryConfig getAuthoritativeDeliveryConfig(Shop shop) {
        ShopDeliveryConfig config = null;
        if (shopDeliveryConfigRepository != null && shop != null && shop.getId() != null) {
            config = shopDeliveryConfigRepository.findByShopId(shop.getId()).orElse(null);
        }
        if (config == null) {
            config = ShopDeliveryConfig.builder()
                    .shop(shop)
                    .deliveryEnabled(true)
                    .deliveryChargeType("FIXED")
                    .fixedChargeAmount(BigDecimal.valueOf(50.00))
                    .minOrderForFreeDelivery(BigDecimal.valueOf(1000.00))
                    .build();
        }
        return config;
    }

    private StorefrontShopResponse mapToStorefrontShopResponse(Shop shop) {
        StorefrontShopResponse response = new StorefrontShopResponse();
        response.setId(shop.getId());
        response.setBusinessName(shop.getBusinessName());
        response.setDescription(shop.getDescription());
        response.setBusinessCategory(shop.getBusinessCategory());
        response.setBusinessType(shop.getBusinessType());
        response.setLogoUrl(shop.getLogoUrl());
        response.setCoverImageUrl(shop.getCoverImageUrl());
        response.setPhone(shop.getPhone());
        response.setAddress(shop.getAddress());
        response.setArea(shop.getArea());
        response.setCity(shop.getCity());
        response.setDistrict(shop.getDistrict());
        response.setState(shop.getState());
        response.setPincode(shop.getPincode());
        response.setLatitude(shop.getLatitude());
        response.setLongitude(shop.getLongitude());
        response.setStatus(shop.getStatus() != null ? shop.getStatus().name() : null);
        response.setYearsInBusiness(shop.getYearsInBusiness());
        response.setFssaiRegistration(shop.getFssaiRegistration());
        response.setVerificationStatus(shop.getVerificationStatus() != null ? shop.getVerificationStatus().name() : null);
        response.setInactiveReason(shop.getInactiveReason());

        // Extended Shop Info
        response.setAddressLine1(shop.getAddressLine1());
        response.setAddressLine2(shop.getAddressLine2());
        response.setEmail(shop.getEmail());
        response.setAboutStory(shop.getAboutStory());
        response.setAboutImageUrl(shop.getAboutImageUrl());
        response.setShowAboutImage(shop.getShowAboutImage());
        response.setWhatsappNumber(shop.getWhatsappNumber());
        response.setMapLocationUrl(shop.getMapLocationUrl());

        // Computed Real Feedback / Rating
        if (feedbackRepository != null) {
            Double avgRating = feedbackRepository.calculateAverageRatingByShopId(shop.getId());
            Long totalReviews = feedbackRepository.countApprovedByShopId(shop.getId());
            response.setAverageRating(avgRating != null ? Math.round(avgRating * 10.0) / 10.0 : null);
            response.setTotalReviews(totalReviews != null ? totalReviews : 0L);
        } else {
            response.setAverageRating(null);
            response.setTotalReviews(0L);
        }

        // Storefront Components & Toggles
        if (shopBannerRepository != null) {
            response.setBanners(shopBannerRepository.findByShopIdAndIsActiveTrueOrderByDisplayOrderAsc(shop.getId()));
        }
        if (shopBusinessHoursRepository != null) {
            response.setBusinessHours(shopBusinessHoursRepository.findByShopId(shop.getId()));
        }
        response.setTimezone(shop.getTimezone() != null ? shop.getTimezone() : "Asia/Kolkata");
        if (response.getBusinessHours() != null) {
            com.cakeplatform.api.modules.shop.service.OperatingHoursService ops = getOperatingHoursService();
            java.time.Instant now = clock.instant();
            boolean open = ops.isShopOpen(response.getBusinessHours(), response.getTimezone(), now);
            response.setIsOpenNow(open);
            response.setOpenStatusText(ops.getOpenStatusText(response.getBusinessHours(), response.getTimezone(), now));
        }
        response.setDeliveryConfig(getAuthoritativeDeliveryConfig(shop));
        com.cakeplatform.api.modules.shop.ShopStorefrontSettings ss = null;
        if (shopStorefrontSettingsRepository != null) {
            ss = shopStorefrontSettingsRepository.findByShopId(shop.getId()).orElse(null);
            response.setStorefrontSettings(ss);
        }
        boolean hideStreet = (ss != null)
                ? Boolean.TRUE.equals(ss.getHideStreetAddress())
                : (shop.getBusinessType() == com.cakeplatform.api.modules.shop.BusinessType.HOME_BAKERY);
        if (hideStreet) {
            response.setAddress(null);
            response.setAddressLine1(null);
            response.setAddressLine2(null);
            response.setMapLocationUrl(null);
            response.setLatitude(null);
            response.setLongitude(null);
        }

        if (shopCustomFormFieldRepository != null) {
            response.setCustomCakeFormFields(shopCustomFormFieldRepository.findByShopIdAndIsEnabledTrueOrderByDisplayOrderAsc(shop.getId()));
        }

        // Active Social & External Links
        if (shopSocialLinkRepository != null) {
            List<com.cakeplatform.api.modules.shop.ShopSocialLink> activeLinks =
                    shopSocialLinkRepository.findByShopIdAndIsActiveTrueOrderByDisplayOrderAsc(shop.getId());
            response.setSocialLinks(activeLinks.stream().map(link -> com.cakeplatform.api.modules.shop.dto.ShopSocialLinkResponse.builder()
                    .id(link.getId())
                    .platform(link.getPlatform())
                    .title(link.getTitle())
                    .url(link.getUrl())
                    .iconKey(link.getIconKey())
                    .displayOrder(link.getDisplayOrder())
                    .isActive(link.getIsActive())
                    .createdAt(link.getCreatedAt())
                    .updatedAt(link.getUpdatedAt())
                    .build()).collect(Collectors.toList()));
        } else {
            response.setSocialLinks(java.util.Collections.emptyList());
        }

        return response;
    }



    public List<StorefrontDeliverySlotResponse> getShopDeliverySlots(Long shopId, java.time.LocalDate deliveryDate) {
        Shop shop = getActiveShop(shopId);
        List<com.cakeplatform.api.modules.shop.ShopDeliverySlot> slots = shop.getDeliverySlots();
        if (slots == null || slots.isEmpty()) {
            slots = deliverySlotRepository.findByShopIdAndIsActiveTrue(shopId);
        }

        return slots.stream()
                .filter(com.cakeplatform.api.modules.shop.ShopDeliverySlot::getIsActive)
                .map(slot -> {
                    StorefrontDeliverySlotResponse response = new StorefrontDeliverySlotResponse();
                    response.setId(slot.getId());
                    response.setDayOfWeek(slot.getDayOfWeek());
                    response.setStartTime(slot.getStartTime());
                    response.setEndTime(slot.getEndTime());
                    int max = slot.getMaxOrders() != null ? slot.getMaxOrders() : 10;
                    response.setMaxOrders(max);

                    if (deliveryDate != null) {
                        long booked = orderRepository.countActiveOrdersForSlotAndDate(slot.getId(), deliveryDate);
                        int remaining = (int) Math.max(0, max - booked);
                        response.setBookedOrders((int) booked);
                        response.setRemainingCapacity(remaining);
                        response.setAvailable(remaining > 0);
                    } else {
                        response.setAvailable(true);
                        response.setRemainingCapacity(max);
                        response.setBookedOrders(0);
                    }
                    return response;
                })
                .collect(Collectors.toList());
    }

    public List<StorefrontDeliverySlotResponse> getShopDeliverySlots(Long shopId) {
        return getShopDeliverySlots(shopId, null);
    }

    @Transactional(readOnly = true)
    @org.springframework.cache.annotation.Cacheable(value = "shopProducts", key = "#shopId", condition = "#shopId != null && #root.target.isShopSubscriptionValid(#shopId)")
    public List<Product> getShopProducts(Long shopId) {
        // Enforce active shop check
        getActiveShop(shopId);
        
        // Return only active products for the storefront
        List<Product> products = productRepository.findByShopId(shopId).stream()
                .filter(p -> p.getAvailability() && "ACTIVE".equals(p.getStatus()))
                .collect(Collectors.toList());
                
        // Initialize lazy collections to avoid LazyInitializationException during JSON serialization
        for (Product p : products) {
            if (p.getVariants() != null) p.getVariants().size();
            if (p.getAddons() != null) p.getAddons().size();
            if (p.getImages() != null) p.getImages().size();
            if (p.getHighlights() != null) p.getHighlights().size();
        }
        
        return products;
    }

    @Transactional(readOnly = true)
    public List<Product> getTopRatedProducts(Long shopId, int limit) {
        getActiveShop(shopId);
        org.springframework.data.domain.Pageable pageable = org.springframework.data.domain.PageRequest.of(0, limit > 0 ? limit : 8);
        List<Product> products = productRepository.findTopRatedProducts(shopId, pageable);
        
        for (Product p : products) {
            if (p.getVariants() != null) p.getVariants().size();
            if (p.getAddons() != null) p.getAddons().size();
            if (p.getImages() != null) p.getImages().size();
            if (p.getHighlights() != null) p.getHighlights().size();
        }
        
        return products;
    }

    @Transactional(readOnly = true)
    public StorefrontQuoteResponse calculateQuote(Long shopId, StorefrontQuoteRequest request) {
        Shop shop = getActiveShop(shopId);

        if (request.getItems() == null || request.getItems().isEmpty()) {
            throw new IllegalArgumentException("Order must contain at least one item");
        }

        String rawFulfillment = request.getFulfillmentMethod();
        boolean isSelfPickup = rawFulfillment != null && (
                "SELF_PICKUP".equalsIgnoreCase(rawFulfillment)
                || "STORE_PICKUP".equalsIgnoreCase(rawFulfillment)
                || "PICKUP".equalsIgnoreCase(rawFulfillment)
        );
        String fulfillmentMethod = isSelfPickup ? "SELF_PICKUP" : "HOME_DELIVERY";

        BigDecimal subtotal = BigDecimal.ZERO;
        for (StorefrontOrderItem itemRequest : request.getItems()) {
            Product product = productRepository.findByIdAndShopId(itemRequest.getProductId(), shopId)
                    .orElseThrow(() -> new RuntimeException("Product not found or does not belong to shop"));

            if (!product.getAvailability() || !"ACTIVE".equals(product.getStatus())) {
                throw new RuntimeException("Product " + product.getName() + " is currently unavailable");
            }

            BigDecimal basePrice = product.getPrice();
            if (itemRequest.getVariantId() != null) {
                com.cakeplatform.api.modules.product.ProductVariant selectedVariant = product.getVariants().stream()
                        .filter(v -> v.getId().equals(itemRequest.getVariantId()) && v.getIsAvailable())
                        .findFirst()
                        .orElseThrow(() -> new RuntimeException("Variant unavailable"));
                basePrice = selectedVariant.getPrice();
            }

            BigDecimal addonsTotal = BigDecimal.ZERO;
            if (itemRequest.getAddonIds() != null && !itemRequest.getAddonIds().isEmpty()) {
                for (Long addonId : itemRequest.getAddonIds()) {
                    com.cakeplatform.api.modules.product.ProductAddon addon = product.getAddons().stream()
                            .filter(a -> a.getId().equals(addonId) && a.getIsAvailable())
                            .findFirst()
                            .orElseThrow(() -> new RuntimeException("Addon unavailable"));
                    addonsTotal = addonsTotal.add(addon.getPrice());
                }
            }

            BigDecimal dietaryUpcharge = BigDecimal.ZERO;
            if (Boolean.TRUE.equals(product.getAllowEggChoice())
                    && "EGGLESS".equalsIgnoreCase(itemRequest.getDietaryPreference())
                    && product.getEgglessPriceDiff() != null) {
                dietaryUpcharge = product.getEgglessPriceDiff();
            } else if ("GLUTEN_FREE".equalsIgnoreCase(itemRequest.getDietaryPreference())) {
                dietaryUpcharge = BigDecimal.valueOf(10.00);
            }

            BigDecimal unitPrice = basePrice.add(addonsTotal).add(dietaryUpcharge);
            int qty = itemRequest.getQuantity() != null && itemRequest.getQuantity() > 0 ? itemRequest.getQuantity() : 1;
            BigDecimal itemTotal = unitPrice.multiply(BigDecimal.valueOf(qty));
            subtotal = subtotal.add(itemTotal);
        }

        ShopDeliveryConfig deliveryConfig = getAuthoritativeDeliveryConfig(shop);
        boolean deliveryEnabled = !Boolean.FALSE.equals(deliveryConfig.getDeliveryEnabled());

        var eligibility = getDeliveryEligibilityService().evaluateEligibility(
                shop,
                deliveryConfig,
                request.getFulfillmentMethod(),
                request.getDeliveryAddress(),
                request.getDeliveryPincode(),
                request.getDeliveryLatitude(),
                request.getDeliveryLongitude()
        );

        boolean canDeliver = eligibility.eligible();
        String rejectionReason = eligibility.rejectionReason();
        BigDecimal calculatedDeliveryCharge = BigDecimal.ZERO;
        boolean isFreeDelivery = false;

        if (isSelfPickup) {
            calculatedDeliveryCharge = BigDecimal.ZERO;
            isFreeDelivery = true;
            canDeliver = true;
        } else if (!canDeliver) {
            calculatedDeliveryCharge = BigDecimal.ZERO;
            isFreeDelivery = false;
        } else {
            if ("FREE".equalsIgnoreCase(deliveryConfig.getDeliveryChargeType())) {
                calculatedDeliveryCharge = BigDecimal.ZERO;
                isFreeDelivery = true;
            } else if ("FIXED".equalsIgnoreCase(deliveryConfig.getDeliveryChargeType())) {
                BigDecimal fixed = deliveryConfig.getFixedChargeAmount() != null ? deliveryConfig.getFixedChargeAmount() : BigDecimal.ZERO;
                if (deliveryConfig.getMinOrderForFreeDelivery() != null
                        && subtotal.compareTo(deliveryConfig.getMinOrderForFreeDelivery()) >= 0) {
                    calculatedDeliveryCharge = BigDecimal.ZERO;
                    isFreeDelivery = true;
                } else {
                    calculatedDeliveryCharge = fixed;
                    isFreeDelivery = (fixed.compareTo(BigDecimal.ZERO) == 0);
                }
            }
        }

        BigDecimal discount = BigDecimal.ZERO;
        if (request.getCouponCode() != null && !request.getCouponCode().isBlank()) {
            String cleanCode = request.getCouponCode().trim().toUpperCase();
            java.util.Optional<com.cakeplatform.api.modules.shop.Coupon> couponOpt = couponRepository.findByShopIdAndCodeIgnoreCase(shopId, cleanCode);
            if (couponOpt.isPresent()) {
                com.cakeplatform.api.modules.shop.Coupon coupon = couponOpt.get();
                java.time.LocalDateTime now = java.time.LocalDateTime.now();
                boolean active = Boolean.TRUE.equals(coupon.getIsActive())
                        && (coupon.getStartDate() == null || !coupon.getStartDate().isAfter(now))
                        && (coupon.getExpiryDate() == null || !coupon.getExpiryDate().isBefore(now))
                        && (coupon.getMinOrderValue() == null || subtotal.compareTo(coupon.getMinOrderValue()) >= 0);

                if (active) {
                    if (coupon.getDiscountType() == com.cakeplatform.api.modules.shop.Coupon.DiscountType.FLAT) {
                        discount = coupon.getDiscountValue();
                    } else if (coupon.getDiscountType() == com.cakeplatform.api.modules.shop.Coupon.DiscountType.PERCENTAGE) {
                        discount = subtotal.multiply(coupon.getDiscountValue()).divide(BigDecimal.valueOf(100), 2, java.math.RoundingMode.HALF_UP);
                        if (coupon.getMaxDiscountCap() != null && discount.compareTo(coupon.getMaxDiscountCap()) > 0) {
                            discount = coupon.getMaxDiscountCap();
                        }
                    }
                    if (discount.compareTo(subtotal) > 0) discount = subtotal;
                    if (discount.compareTo(BigDecimal.ZERO) < 0) discount = BigDecimal.ZERO;
                }
            }
        }

        BigDecimal finalTotal = subtotal.subtract(discount).add(calculatedDeliveryCharge);
        if (finalTotal.compareTo(BigDecimal.ZERO) < 0) finalTotal = BigDecimal.ZERO;

        return StorefrontQuoteResponse.builder()
                .subtotal(subtotal)
                .deliveryFee(calculatedDeliveryCharge)
                .discountAmount(discount)
                .finalTotal(finalTotal)
                .fulfillmentMethod(fulfillmentMethod)
                .deliveryEnabled(deliveryEnabled)
                .freeDeliveryThreshold(deliveryConfig.getMinOrderForFreeDelivery())
                .isFreeDelivery(isFreeDelivery)
                .canDeliver(canDeliver)
                .rejectionReason(rejectionReason)
                .build();
    }

    @Transactional
    public Order placeGuestOrder(Long shopId, GuestOrderRequest request) {
        return placeGuestOrder(shopId, request, null);
    }

    @Transactional
    public Order placeGuestOrder(Long shopId, GuestOrderRequest request, com.cakeplatform.api.security.CustomUserDetails userDetails) {
        Shop shop = getActiveShop(shopId);

        if (request.getDeliveryDate() == null) {
            throw new IllegalArgumentException("Delivery date is required");
        }
        java.time.ZoneId shopZone = getOperatingHoursService().resolveZoneId(shop.getTimezone());
        java.time.LocalDate shopToday = java.time.LocalDate.now(clock.withZone(shopZone));
        if (request.getDeliveryDate().isBefore(shopToday)) {
            throw new IllegalArgumentException("Delivery date cannot be in the past");
        }
        
        // Determine fulfillment method and authoritative delivery configuration
        String rawFulfillment = request.getFulfillmentMethod();
        boolean isSelfPickup = rawFulfillment != null && (
                "SELF_PICKUP".equalsIgnoreCase(rawFulfillment)
                || "STORE_PICKUP".equalsIgnoreCase(rawFulfillment)
                || "PICKUP".equalsIgnoreCase(rawFulfillment)
        );
        String fulfillmentMethod = isSelfPickup ? "SELF_PICKUP" : "HOME_DELIVERY";

        com.cakeplatform.api.modules.shop.ShopDeliverySlot slot = null;
        if (!isSelfPickup) {
            if (request.getDeliverySlotId() == null) {
                throw new IllegalArgumentException("Delivery slot is required for home delivery");
            }
            // Pessimistic Row Lock with strict tenant isolation: locks slot row for (slotId, shopId)
            if (deliverySlotRepository != null) {
                slot = deliverySlotRepository.findByIdAndShopIdWithLock(request.getDeliverySlotId(), shopId).orElse(null);
            }
            if (slot == null && shop.getDeliverySlots() != null) {
                slot = shop.getDeliverySlots().stream()
                        .filter(s -> s.getId() != null && s.getId().equals(request.getDeliverySlotId())
                                && (s.getShop() == null || s.getShop().getId() == null || s.getShop().getId().equals(shopId)))
                        .findFirst().orElse(null);
            }
            if (slot == null) {
                throw new IllegalArgumentException("Delivery slot not found or does not belong to this shop");
            }

            if (!Boolean.TRUE.equals(slot.getIsActive())) {
                throw new IllegalArgumentException("Selected delivery slot is currently inactive");
            }

            // Validate day of week match (if slot specifies a day other than EVERYDAY/ALL)
            String slotDay = slot.getDayOfWeek();
            if (slotDay != null && !slotDay.equalsIgnoreCase("EVERYDAY") && !slotDay.equalsIgnoreCase("ALL")) {
                String requestedDay = request.getDeliveryDate().getDayOfWeek().name();
                if (!slotDay.equalsIgnoreCase(requestedDay)) {
                    throw new IllegalArgumentException("Delivery slot is for " + slotDay + ", but selected date is a " + requestedDay);
                }
            }

            // Authoritative database check under row lock
            long bookedCount = (orderRepository != null && slot.getId() != null)
                    ? orderRepository.countActiveOrdersForSlotAndDate(slot.getId(), request.getDeliveryDate())
                    : 0;
            int maxOrders = slot.getMaxOrders() != null ? slot.getMaxOrders() : 10;
            if (bookedCount >= maxOrders) {
                throw new com.cakeplatform.api.exception.DeliverySlotFullException(
                        "This delivery slot is fully booked. Please select another slot."
                );
            }
        }

        ShopDeliveryConfig deliveryConfig = getAuthoritativeDeliveryConfig(shop);

        // Strict Server-Side Delivery Eligibility Evaluation
        var eligibility = getDeliveryEligibilityService().evaluateEligibility(
                shop,
                deliveryConfig,
                request.getFulfillmentMethod(),
                request.getDeliveryAddress(),
                request.getDeliveryPincode(),
                request.getDeliveryLatitude(),
                request.getDeliveryLongitude()
        );
        if (!eligibility.eligible()) {
            throw new IllegalArgumentException(eligibility.rejectionReason());
        }

        boolean isOnlinePayment = "ONLINE_PAYMENT".equalsIgnoreCase(request.getPaymentMethod())
                || "RAZORPAY".equalsIgnoreCase(request.getPaymentMethod());
        if (isOnlinePayment) {
            throw new IllegalArgumentException(
                    "Online payment is currently unavailable for bakery orders. Please select Cash on Delivery (COD) or Store Pickup."
            );
        }

        Order order = new Order();
        order.setShop(shop);
        order.setCustomerName(request.getCustomerName());
        order.setCustomerEmail(request.getCustomerEmail());
        order.setCustomerPhone(request.getCustomerPhone());

        // Hydrate/Link Order to Customer Account
        if (userDetails != null && userDetails.getUser() != null) {
            com.cakeplatform.api.modules.user.User authUser = userDetails.getUser();
            boolean isCustomer = authUser.getRole() == com.cakeplatform.api.modules.user.UserRole.CUSTOMER
                    || userDetails.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_CUSTOMER"));
            if (!isCustomer) {
                throw new org.springframework.security.access.AccessDeniedException("Only customers can place customer orders with their identity");
            }
            String authPhone = com.cakeplatform.api.modules.auth.service.AuthService.normalizeIndianMobile(authUser.getMobile());
            String reqPhone = com.cakeplatform.api.modules.auth.service.AuthService.normalizeIndianMobile(request.getCustomerPhone());
            if (authPhone == null || !authPhone.equals(reqPhone)) {
                throw new org.springframework.security.access.AccessDeniedException("Authenticated customer phone does not match checkout phone");
            }
            order.setCustomer(authUser);
            boolean profileUpdated = false;
            if ((authUser.getFullName() == null || authUser.getFullName().trim().isEmpty())
                    && request.getCustomerName() != null && !request.getCustomerName().trim().isEmpty()) {
                authUser.setFullName(request.getCustomerName().trim());
                profileUpdated = true;
            }
            if ((authUser.getEmail() == null || authUser.getEmail().trim().isEmpty())
                    && request.getCustomerEmail() != null && !request.getCustomerEmail().trim().isEmpty()) {
                String candidateEmail = request.getCustomerEmail().trim().toLowerCase();
                if (userRepository != null && !userRepository.existsByEmailIgnoreCase(candidateEmail)) {
                    authUser.setEmail(candidateEmail);
                    profileUpdated = true;
                }
            }
            if (profileUpdated && userRepository != null) {
                userRepository.save(authUser);
            }
        } else {
            // Unauthenticated guest order: never link customer based solely on unverified phone number
            order.setCustomer(null);
        }

        if (isSelfPickup) {
            if (request.getDeliveryAddress() == null || request.getDeliveryAddress().trim().isEmpty()) {
                String shopAddr = shop.getAddress() != null && !shop.getAddress().isBlank() ? shop.getAddress() : shop.getCity();
                order.setDeliveryAddress("Bakery Store Pickup: " + shop.getBusinessName() + (shopAddr != null ? " (" + shopAddr + ")" : ""));
            } else {
                order.setDeliveryAddress(request.getDeliveryAddress().trim());
            }
        } else {
            if (request.getDeliveryAddress() == null || request.getDeliveryAddress().trim().isEmpty()) {
                throw new IllegalArgumentException("Delivery street address is required for home delivery");
            }
            order.setDeliveryAddress(request.getDeliveryAddress().trim());
        }

        order.setFulfillmentMethod(fulfillmentMethod);
        order.setSpecialInstructions(request.getSpecialInstructions());
        order.setPaymentMethod(request.getPaymentMethod());
        order.setOrderNumber("ORD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        order.setPaymentStatus("PENDING");
        order.setOrderStatus(isOnlinePayment ? "PAYMENT_PENDING" : "NEW");
        order.setDeliveryDate(request.getDeliveryDate());
        order.setDeliverySlot(slot);

        BigDecimal subtotal = BigDecimal.ZERO;

        for (StorefrontOrderItem itemRequest : request.getItems()) {
            Product product = productRepository.findByIdAndShopId(itemRequest.getProductId(), shopId)
                    .orElseThrow(() -> new RuntimeException("Product not found or does not belong to shop"));

            if (!product.getAvailability() || !"ACTIVE".equals(product.getStatus())) {
                throw new RuntimeException("Product " + product.getName() + " is currently unavailable");
            }
            
            BigDecimal basePrice = product.getPrice();
            String variantName = null;
            
            com.cakeplatform.api.modules.product.ProductVariant selectedVariant = null;
            if (itemRequest.getVariantId() != null) {
                selectedVariant = product.getVariants().stream()
                    .filter(v -> v.getId().equals(itemRequest.getVariantId()) && v.getIsAvailable())
                    .findFirst()
                    .orElseThrow(() -> new RuntimeException("Variant unavailable"));
                basePrice = selectedVariant.getPrice();
                variantName = selectedVariant.getName();
            }
            
            // Addon processing
            BigDecimal addonsTotal = BigDecimal.ZERO;
            StringBuilder addonsSummary = new StringBuilder();
            if (itemRequest.getAddonIds() != null && !itemRequest.getAddonIds().isEmpty()) {
                for (Long addonId : itemRequest.getAddonIds()) {
                    com.cakeplatform.api.modules.product.ProductAddon addon = product.getAddons().stream()
                        .filter(a -> a.getId().equals(addonId) && a.getIsAvailable())
                        .findFirst()
                        .orElseThrow(() -> new RuntimeException("Addon unavailable"));
                    addonsTotal = addonsTotal.add(addon.getPrice());
                    if (addonsSummary.length() > 0) addonsSummary.append(", ");
                    addonsSummary.append(addon.getName()).append(" (+₹").append(addon.getPrice()).append(")");
                }
            }

            // Dietary upcharge: real database-backed product pricing
            BigDecimal dietaryUpcharge = BigDecimal.ZERO;
            if (Boolean.TRUE.equals(product.getAllowEggChoice())
                    && "EGGLESS".equalsIgnoreCase(itemRequest.getDietaryPreference())
                    && product.getEgglessPriceDiff() != null) {
                dietaryUpcharge = product.getEgglessPriceDiff();
            } else if ("GLUTEN_FREE".equalsIgnoreCase(itemRequest.getDietaryPreference())) {
                dietaryUpcharge = BigDecimal.valueOf(10.00);
            }

            OrderItem orderItem = new OrderItem();
            orderItem.setOrder(order);
            orderItem.setProduct(product);
            orderItem.setProductNameSnapshot(product.getName());
            
            BigDecimal unitPrice = basePrice.add(addonsTotal).add(dietaryUpcharge);
            orderItem.setUnitPrice(unitPrice);
            orderItem.setQuantity(itemRequest.getQuantity());
            
            orderItem.setVariantName(variantName);
            orderItem.setDietaryPreference(itemRequest.getDietaryPreference());
            orderItem.setCakeMessage(itemRequest.getCakeMessage());
            orderItem.setPhotoReferenceUrl(itemRequest.getPhotoReferenceUrl());
            orderItem.setAddonsSummary(addonsSummary.toString());

            // Variant-aware snapshotting of image and original price
            String itemImageUrl = (selectedVariant != null && selectedVariant.getImageUrl() != null && !selectedVariant.getImageUrl().trim().isEmpty())
                    ? selectedVariant.getImageUrl()
                    : product.getImageUrl();
            orderItem.setProductImageUrl(itemImageUrl);

            BigDecimal itemOriginalPrice = (selectedVariant != null && selectedVariant.getOriginalPrice() != null)
                    ? selectedVariant.getOriginalPrice()
                    : product.getOriginalPrice();
            orderItem.setOriginalPrice(itemOriginalPrice);

            BigDecimal itemTotal = unitPrice.multiply(BigDecimal.valueOf(itemRequest.getQuantity()));
            orderItem.setTotalPrice(itemTotal);
            subtotal = subtotal.add(itemTotal);

            order.getItems().add(orderItem);
        }

        order.setSubtotal(subtotal);

        // Authoritative Delivery Charge Calculation based on fulfillment method and shop_delivery_configs
        BigDecimal calculatedDeliveryCharge = BigDecimal.ZERO;
        if (isSelfPickup) {
            calculatedDeliveryCharge = BigDecimal.ZERO;
        } else {
            if ("FREE".equalsIgnoreCase(deliveryConfig.getDeliveryChargeType())) {
                calculatedDeliveryCharge = BigDecimal.ZERO;
            } else if ("FIXED".equalsIgnoreCase(deliveryConfig.getDeliveryChargeType())) {
                calculatedDeliveryCharge = deliveryConfig.getFixedChargeAmount() != null ? deliveryConfig.getFixedChargeAmount() : BigDecimal.ZERO;
                if (deliveryConfig.getMinOrderForFreeDelivery() != null 
                        && subtotal.compareTo(deliveryConfig.getMinOrderForFreeDelivery()) >= 0) {
                    calculatedDeliveryCharge = BigDecimal.ZERO;
                }
            }
        }
        order.setDeliveryCharge(calculatedDeliveryCharge);
        
        BigDecimal discount = BigDecimal.ZERO;
        
        // Coupon Validation & Atomic Concurrency Update
        if (request.getCouponCode() != null && !request.getCouponCode().isBlank()) {
            String cleanCode = request.getCouponCode().trim().toUpperCase();
            com.cakeplatform.api.modules.shop.Coupon coupon = couponRepository.findByShopIdAndCodeIgnoreCase(shopId, cleanCode)
                .orElseThrow(() -> new RuntimeException("Invalid coupon code"));
                
            if (!Boolean.TRUE.equals(coupon.getIsActive())) {
                throw new RuntimeException("Coupon is inactive");
            }
            
            java.time.LocalDateTime now = java.time.LocalDateTime.now();
            if (coupon.getStartDate() != null && coupon.getStartDate().isAfter(now)) {
                throw new RuntimeException("Coupon is not active yet");
            }
            
            if (coupon.getExpiryDate() != null && coupon.getExpiryDate().isBefore(now)) {
                throw new RuntimeException("Coupon has expired");
            }
            
            if (coupon.getMinOrderValue() != null && subtotal.compareTo(coupon.getMinOrderValue()) < 0) {
                throw new RuntimeException("Minimum order value of \u20B9" + coupon.getMinOrderValue().stripTrailingZeros().toPlainString() + " required for this coupon");
            }
            
            // Server-side Authoritative Discount Calculation
            if (coupon.getDiscountType() == com.cakeplatform.api.modules.shop.Coupon.DiscountType.FLAT) {
                discount = coupon.getDiscountValue();
            } else if (coupon.getDiscountType() == com.cakeplatform.api.modules.shop.Coupon.DiscountType.PERCENTAGE) {
                discount = subtotal.multiply(coupon.getDiscountValue()).divide(BigDecimal.valueOf(100), 2, java.math.RoundingMode.HALF_UP);
                if (coupon.getMaxDiscountCap() != null && discount.compareTo(coupon.getMaxDiscountCap()) > 0) {
                    discount = coupon.getMaxDiscountCap();
                }
            }
            
            if (discount.compareTo(subtotal) > 0) {
                discount = subtotal;
            }
            if (discount.compareTo(BigDecimal.ZERO) < 0) {
                discount = BigDecimal.ZERO;
            }

            // Atomic Concurrency Protection: Increment used_count only if within usage_limit
            int updated = couponRepository.incrementUsedCountIfWithinLimit(coupon.getId());
            if (updated == 0) {
                throw new RuntimeException("Coupon usage limit reached");
            }
            
            order.setCouponCode(coupon.getCode());
        }
        
        // Ensure discount doesn't exceed subtotal
        if (discount.compareTo(subtotal) > 0) discount = subtotal;
        if (discount.compareTo(BigDecimal.ZERO) < 0) discount = BigDecimal.ZERO;
        
        order.setDiscountAmount(discount);
        BigDecimal calculatedTotal = subtotal.subtract(discount).add(order.getDeliveryCharge());
        if (calculatedTotal.compareTo(BigDecimal.ZERO) < 0) {
            calculatedTotal = BigDecimal.ZERO;
        }

        // Revalidate client quote before placement: require customer confirmation on price change or mismatch
        if (request.getExpectedTotal() != null) {
            if (request.getExpectedTotal().compareTo(calculatedTotal) != 0) {
                if (!Boolean.TRUE.equals(request.getConfirmPriceChange())) {
                    throw new com.cakeplatform.api.exception.PriceMismatchException(
                            "Price update required: The order total is ₹" + calculatedTotal.stripTrailingZeros().toPlainString()
                            + " (Delivery fee: ₹" + calculatedDeliveryCharge.stripTrailingZeros().toPlainString()
                            + "), but checkout expected ₹" + request.getExpectedTotal().stripTrailingZeros().toPlainString()
                            + ". Please review and confirm your order total.",
                            request.getExpectedTotal(),
                            calculatedTotal,
                            calculatedDeliveryCharge
                    );
                }
            }
        } else if (request.getExpectedDeliveryFee() != null) {
            if (request.getExpectedDeliveryFee().compareTo(calculatedDeliveryCharge) != 0) {
                if (!Boolean.TRUE.equals(request.getConfirmPriceChange())) {
                    throw new com.cakeplatform.api.exception.PriceMismatchException(
                            "Price update required: The delivery fee is ₹" + calculatedDeliveryCharge.stripTrailingZeros().toPlainString()
                            + " (Total: ₹" + calculatedTotal.stripTrailingZeros().toPlainString()
                            + "), but checkout expected fee ₹" + request.getExpectedDeliveryFee().stripTrailingZeros().toPlainString()
                            + ". Please review and confirm your order total.",
                            calculatedTotal,
                            calculatedTotal,
                            calculatedDeliveryCharge
                    );
                }
            }
        }

        order.setTotalAmount(calculatedTotal);

        Order savedOrder = orderRepository.save(order);

        // Send Notification to Owner (Only for COD orders upon placement; Online orders are notified upon successful payment verification)
        if (!isOnlinePayment && notificationService != null && shop.getOwner() != null) {
            try {
                notificationService.createNotification(
                        shop.getOwner(),
                        com.cakeplatform.api.modules.notification.NotificationType.NEW_ORDER,
                        "New Order Received!",
                        "You have received a new order (" + savedOrder.getOrderNumber() + ") from " + savedOrder.getCustomerName(),
                        savedOrder.getId() != null ? savedOrder.getId().toString() : "0",
                        true
                );
            } catch (Exception ignored) {
                // Safe failure isolation
            }
        }

        // Admin notification for individual bakery orders is suppressed per platform policy;
        // platform administrators monitor aggregated bakery performance via the Analytics Dashboard.
        
        // Send SMS to Customer (Only for COD orders upon placement)
        if (!isOnlinePayment) {
            try {
                org.springframework.web.context.request.RequestAttributes attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
                if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes servletAttrs) {
                    com.cakeplatform.api.modules.notification.SmsService smsService = org.springframework.web.context.support.WebApplicationContextUtils
                        .getRequiredWebApplicationContext(servletAttrs.getRequest().getServletContext())
                        .getBean(com.cakeplatform.api.modules.notification.SmsService.class);
                    if (smsService != null) {
                        smsService.sendSms(savedOrder.getCustomerPhone(), "Hi " + savedOrder.getCustomerName() + ", your Cake Platform order " + savedOrder.getOrderNumber() + " has been received! 🎂");
                    }
                }
            } catch (Exception ignored) {
                // Non-blocking SMS dispatch
            }
        }

        // Send Confirmation Email to Customer (Only for COD orders upon placement with valid customer email)
        if (!isOnlinePayment) {
            final Order finalSavedOrder = savedOrder;
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                        new org.springframework.transaction.support.TransactionSynchronization() {
                            @Override
                            public void afterCommit() {
                                sendCodOrderConfirmationEmail(finalSavedOrder);
                            }
                        }
                );
            } else {
                sendCodOrderConfirmationEmail(finalSavedOrder);
            }
        }

        return savedOrder;
    }

    private com.cakeplatform.api.modules.notification.EmailService resolveEmailService() {
        if (this.emailService != null) {
            return this.emailService;
        }
        try {
            org.springframework.web.context.request.RequestAttributes attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
            if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes servletAttrs) {
                return org.springframework.web.context.support.WebApplicationContextUtils
                        .getRequiredWebApplicationContext(servletAttrs.getRequest().getServletContext())
                        .getBean(com.cakeplatform.api.modules.notification.EmailService.class);
            }
        } catch (Exception ignored) {
            // Context resolution fallback
        }
        return null;
    }

    public static boolean isValidCustomerEmail(String email) {
        if (email == null) {
            return false;
        }
        String trimmed = email.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        return trimmed.matches("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    }

    public boolean sendCodOrderConfirmationEmail(Order order) {
        if (order == null || order.getOrderNumber() == null) {
            return false;
        }

        // 1. Enforce COD payment method only
        String paymentMethod = order.getPaymentMethod();
        boolean isCod = paymentMethod != null && (
                "COD".equalsIgnoreCase(paymentMethod.trim()) 
                || "CASH_ON_DELIVERY".equalsIgnoreCase(paymentMethod.trim())
        );
        if (!isCod) {
            return false;
        }

        // 2. Do not send COD confirmation emails for failed or cancelled orders
        String orderStatus = order.getOrderStatus();
        if (orderStatus != null && (
                "CANCELLED".equalsIgnoreCase(orderStatus)
                || "PAYMENT_FAILED".equalsIgnoreCase(orderStatus)
                || "REJECTED".equalsIgnoreCase(orderStatus)
        )) {
            return false;
        }

        // 3. Validate customer email availability and format
        String customerEmail = order.getCustomerEmail();
        if (!isValidCustomerEmail(customerEmail)) {
            log.debug("COD order {} has no valid email address; confirmation email skipped.", order.getOrderNumber());
            return false;
        }

        // 4. Prevent duplicate confirmation emails: Atomic check-and-put
        if (sentCodEmailTimestamps.putIfAbsent(order.getOrderNumber(), System.currentTimeMillis()) != null) {
            log.info("COD confirmation email already sent or dispatched for order {}. Suppressing duplicate.", order.getOrderNumber());
            return false;
        }

        // Prune old timestamps if cache exceeds 10,000 entries
        if (sentCodEmailTimestamps.size() > 10000) {
            long cutoff = System.currentTimeMillis() - 86_400_000L;
            sentCodEmailTimestamps.entrySet().removeIf(e -> e.getValue() < cutoff);
        }

        try {
            com.cakeplatform.api.modules.notification.EmailService emailSvc = resolveEmailService();
            if (emailSvc == null) {
                log.warn("EmailService unavailable; unable to dispatch COD confirmation email for order {}", order.getOrderNumber());
                return false;
            }

            Shop shop = order.getShop();
            String shopName = (shop != null && shop.getBusinessName() != null && !shop.getBusinessName().isBlank())
                    ? shop.getBusinessName().trim()
                    : "CakeStore Bakery";

            String subject = String.format("Order Confirmation: #%s at %s [Cash on Delivery]", order.getOrderNumber(), shopName);
            String body = buildCodOrderConfirmationEmailBody(order, shop, shopName);

            emailSvc.sendEmail(customerEmail.trim(), subject, body);
            log.info("Dispatched COD order confirmation email for order {} to customer", order.getOrderNumber());
            return true;
        } catch (Exception ex) {
            log.error("Failed to send COD order confirmation email for order {}: {}", order.getOrderNumber(), ex.getMessage());
            return false;
        }
    }

    public String buildCodOrderConfirmationEmailBody(Order order, Shop shop, String shopName) {
        StringBuilder sb = new StringBuilder();
        String customerName = (order.getCustomerName() != null && !order.getCustomerName().isBlank())
                ? order.getCustomerName().trim()
                : "Customer";

        sb.append("Hello ").append(customerName).append(",\n\n");
        sb.append("Thank you for your order with ").append(shopName).append(" on CakeStore!\n");
        sb.append("Your Cash on Delivery order has been placed successfully and received by the bakery.\n\n");

        sb.append("==================================================\n");
        sb.append("ORDER DETAILS\n");
        sb.append("==================================================\n");
        sb.append("Order Number   : ").append(order.getOrderNumber()).append("\n");
        sb.append("Bakery         : ").append(shopName).append("\n");

        if (shop != null) {
            if (shop.getPhone() != null && !shop.getPhone().isBlank()) {
                sb.append("Bakery Phone   : ").append(shop.getPhone().trim()).append("\n");
            }
            if (shop.getEmail() != null && !shop.getEmail().isBlank()) {
                sb.append("Bakery Email   : ").append(shop.getEmail().trim()).append("\n");
            }
            String shopLoc = shop.getAddress();
            if (shopLoc == null || shopLoc.isBlank()) {
                shopLoc = shop.getCity();
            }
            if (shopLoc != null && !shopLoc.isBlank()) {
                sb.append("Bakery Location: ").append(shopLoc.trim()).append("\n");
            }
        }

        sb.append("Payment Method : Cash on Delivery (COD)\n");
        sb.append("Payment Status : Pending (Please pay upon delivery/pickup)\n");

        boolean isSelfPickup = "SELF_PICKUP".equalsIgnoreCase(order.getFulfillmentMethod());
        sb.append("Fulfillment    : ").append(isSelfPickup ? "Self-Pickup / Store Pickup" : "Home Delivery").append("\n");

        if (order.getDeliveryAddress() != null && !order.getDeliveryAddress().isBlank()) {
            sb.append(isSelfPickup ? "Pickup Details : " : "Delivery Address: ")
              .append(order.getDeliveryAddress().trim()).append("\n");
        }

        if (order.getDeliveryDate() != null) {
            sb.append("Delivery Date  : ").append(order.getDeliveryDate()).append("\n");
        }
        String slotDetails = order.fetchDeliverySlotDetails();
        if (slotDetails != null && !slotDetails.isBlank()) {
            sb.append("Delivery Slot  : ").append(slotDetails).append("\n");
        }

        if (order.getSpecialInstructions() != null && !order.getSpecialInstructions().isBlank()) {
            sb.append("Instructions   : ").append(order.getSpecialInstructions().trim()).append("\n");
        }

        sb.append("\n==================================================\n");
        sb.append("ITEMS ORDERED\n");
        sb.append("==================================================\n");

        if (order.getItems() != null && !order.getItems().isEmpty()) {
            int idx = 1;
            for (OrderItem item : order.getItems()) {
                String itemName = item.getProductNameSnapshot();
                if (itemName == null || itemName.isBlank()) {
                    itemName = (item.getProduct() != null && item.getProduct().getName() != null)
                            ? item.getProduct().getName()
                            : "Cake Item";
                }
                sb.append(idx++).append(". ").append(itemName);
                if (item.getVariantName() != null && !item.getVariantName().isBlank()) {
                    sb.append(" (").append(item.getVariantName().trim()).append(")");
                }
                sb.append("\n");

                int qty = item.getQuantity() != null ? item.getQuantity() : 1;
                java.math.BigDecimal unitPrice = item.getUnitPrice() != null ? item.getUnitPrice() : java.math.BigDecimal.ZERO;
                java.math.BigDecimal itemTotal = item.getTotalPrice() != null ? item.getTotalPrice() : unitPrice.multiply(java.math.BigDecimal.valueOf(qty));
                sb.append("   Quantity    : ").append(qty).append(" x ₹").append(unitPrice.stripTrailingZeros().toPlainString())
                  .append(" = ₹").append(itemTotal.stripTrailingZeros().toPlainString()).append("\n");

                if (item.getDietaryPreference() != null && !item.getDietaryPreference().isBlank()) {
                    sb.append("   Dietary     : ").append(item.getDietaryPreference().trim()).append("\n");
                }
                if (item.getCakeMessage() != null && !item.getCakeMessage().isBlank()) {
                    sb.append("   Message     : \"").append(item.getCakeMessage().trim()).append("\"\n");
                }
                if (item.getAddonsSummary() != null && !item.getAddonsSummary().isBlank()) {
                    sb.append("   Addons      : ").append(item.getAddonsSummary().trim()).append("\n");
                }
            }
        } else {
            sb.append("No item details recorded.\n");
        }

        sb.append("--------------------------------------------------\n");
        java.math.BigDecimal subtotal = order.getSubtotal() != null ? order.getSubtotal() : java.math.BigDecimal.ZERO;
        sb.append("Subtotal       : ₹").append(subtotal.stripTrailingZeros().toPlainString()).append("\n");

        if (order.getDiscountAmount() != null && order.getDiscountAmount().compareTo(java.math.BigDecimal.ZERO) > 0) {
            sb.append("Discount       : -₹").append(order.getDiscountAmount().stripTrailingZeros().toPlainString());
            if (order.getCouponCode() != null && !order.getCouponCode().isBlank()) {
                sb.append(" (Coupon: ").append(order.getCouponCode().trim()).append(")");
            }
            sb.append("\n");
        }

        java.math.BigDecimal deliveryFee = order.getDeliveryCharge() != null ? order.getDeliveryCharge() : java.math.BigDecimal.ZERO;
        sb.append("Delivery Fee   : ₹").append(deliveryFee.stripTrailingZeros().toPlainString()).append("\n");

        sb.append("--------------------------------------------------\n");
        java.math.BigDecimal total = order.getTotalAmount() != null ? order.getTotalAmount() : subtotal.add(deliveryFee);
        sb.append("Total Amount   : ₹").append(total.stripTrailingZeros().toPlainString()).append("\n");
        sb.append("==================================================\n\n");

        sb.append("ORDER TRACKING:\n");
        sb.append("You can track your order live anytime by visiting:\n");
        sb.append("/orders/").append(order.getOrderNumber()).append("\n\n");
        sb.append("Or visit the CakeStore tracking portal and enter your phone number and order number.\n\n");

        sb.append("Need help? Contact ").append(shopName);
        if (shop != null && shop.getPhone() != null && !shop.getPhone().isBlank()) {
            sb.append(" directly at ").append(shop.getPhone().trim());
        }
        sb.append(".\n\n");
        sb.append("Thank you for ordering with CakeStore!\n");

        return sb.toString();
    }

    public Order getGuestOrder(String orderNumber) {
        return orderRepository.findByOrderNumber(orderNumber)
                .orElseThrow(() -> new RuntimeException("Order not found or invalid order number"));
    }

    @Transactional(readOnly = true)
    public Product getShopProductDetails(Long shopId, Long productId) {
        Shop shop = getActiveShop(shopId);
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new RuntimeException("Product not found"));

        if (product.getShop() == null || !product.getShop().getId().equals(shop.getId())) {
            throw new RuntimeException("Product does not belong to this bakery");
        }

        if (!Boolean.TRUE.equals(product.getAvailability()) || !"ACTIVE".equalsIgnoreCase(product.getStatus())) {
            throw new RuntimeException("Product is currently unavailable");
        }

        if (product.getVariants() != null) product.getVariants().size();
        if (product.getAddons() != null) product.getAddons().size();

        return product;
    }

    @Transactional
    public com.cakeplatform.api.modules.interaction.CustomCakeRequest submitProductEnquiry(com.cakeplatform.api.modules.storefront.dto.ProductEnquiryRequest request) {
        Shop shop = getActiveShop(request.getShopId());

        Product product = productRepository.findById(request.getProductId())
                .orElseThrow(() -> new RuntimeException("Product not found"));

        if (product.getShop() == null || !product.getShop().getId().equals(shop.getId())) {
            throw new RuntimeException("Product does not belong to this bakery");
        }

        if (!Boolean.TRUE.equals(product.getAvailability()) || !"ACTIVE".equalsIgnoreCase(product.getStatus())) {
            throw new RuntimeException("Product is currently unavailable");
        }

        com.cakeplatform.api.modules.interaction.CustomCakeRequest cakeRequest = new com.cakeplatform.api.modules.interaction.CustomCakeRequest();
        cakeRequest.setShop(shop);
        cakeRequest.setCustomerName(request.getCustomerName().trim());
        cakeRequest.setCustomerEmail(request.getCustomerEmail().trim());
        cakeRequest.setCustomerMobile(request.getCustomerPhone().trim());
        cakeRequest.setCakeType(product.getName());
        int servings = request.getQuantity() != null && request.getQuantity() > 0 ? request.getQuantity() : 1;
        cakeRequest.setServings(servings);
        if (product.getPrice() != null) {
            cakeRequest.setBudget(product.getPrice().multiply(BigDecimal.valueOf(servings)));
        }
        cakeRequest.setRequiredDate(request.getPreferredDate());
        cakeRequest.setReferenceImageUrl(product.getImageUrl());

        StringBuilder noteBuilder = new StringBuilder();
        noteBuilder.append("Product Enquiry for '").append(product.getName()).append("' (Product ID: ").append(product.getId()).append(")");
        if (request.getMessage() != null && !request.getMessage().isBlank()) {
            noteBuilder.append("\nCustomer Note: ").append(request.getMessage().trim());
        }
        cakeRequest.setDesignDescription(noteBuilder.toString());
        cakeRequest.setStatus("PENDING");

        com.cakeplatform.api.modules.interaction.CustomCakeRequest saved = customCakeRequestRepository.save(cakeRequest);

        if (notificationService != null && shop.getOwner() != null) {
            try {
                notificationService.createNotification(
                        shop.getOwner(),
                        com.cakeplatform.api.modules.notification.NotificationType.CUSTOM_ORDER_REQUEST,
                        "Product Cake Enquiry",
                        "New enquiry received for '" + product.getName() + "' from " + request.getCustomerName(),
                        saved.getId() != null ? saved.getId().toString() : "0",
                        true
                );
            } catch (Exception ignored) {
                // Do not abort customer enquiry if owner notification dispatch fails
            }
        }

        return saved;
    }

    public ValidateCouponResponse validateCouponForStorefront(Long shopId, ValidateCouponRequest request) {
        if (request == null || request.getCode() == null || request.getCode().isBlank()) {
            return ValidateCouponResponse.builder()
                    .valid(false)
                    .message("Coupon code is required")
                    .discountAmount(BigDecimal.ZERO)
                    .build();
        }

        getActiveShop(shopId);

        BigDecimal subtotal = request.getSubtotal() != null ? request.getSubtotal() : BigDecimal.ZERO;
        String cleanCode = request.getCode().trim().toUpperCase();

        var couponOpt = couponRepository.findByShopIdAndCodeIgnoreCase(shopId, cleanCode);
        if (couponOpt.isEmpty()) {
            return ValidateCouponResponse.builder()
                    .valid(false)
                    .code(cleanCode)
                    .discountAmount(BigDecimal.ZERO)
                    .message("Invalid coupon code")
                    .build();
        }

        com.cakeplatform.api.modules.shop.Coupon coupon = couponOpt.get();

        if (!Boolean.TRUE.equals(coupon.getIsActive())) {
            return ValidateCouponResponse.builder()
                    .valid(false)
                    .code(coupon.getCode())
                    .discountAmount(BigDecimal.ZERO)
                    .message("Coupon is inactive")
                    .build();
        }

        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        if (coupon.getStartDate() != null && coupon.getStartDate().isAfter(now)) {
            return ValidateCouponResponse.builder()
                    .valid(false)
                    .code(coupon.getCode())
                    .discountAmount(BigDecimal.ZERO)
                    .message("Coupon is not active yet")
                    .build();
        }

        if (coupon.getExpiryDate() != null && coupon.getExpiryDate().isBefore(now)) {
            return ValidateCouponResponse.builder()
                    .valid(false)
                    .code(coupon.getCode())
                    .discountAmount(BigDecimal.ZERO)
                    .message("Coupon has expired")
                    .build();
        }

        if (coupon.getUsageLimit() != null && coupon.getUsedCount() >= coupon.getUsageLimit()) {
            return ValidateCouponResponse.builder()
                    .valid(false)
                    .code(coupon.getCode())
                    .discountAmount(BigDecimal.ZERO)
                    .message("Coupon usage limit reached")
                    .build();
        }

        if (coupon.getMinOrderValue() != null && subtotal.compareTo(coupon.getMinOrderValue()) < 0) {
            return ValidateCouponResponse.builder()
                    .valid(false)
                    .code(coupon.getCode())
                    .discountAmount(BigDecimal.ZERO)
                    .minOrderValue(coupon.getMinOrderValue())
                    .message("Minimum order value of \u20B9" + coupon.getMinOrderValue().stripTrailingZeros().toPlainString() + " required")
                    .build();
        }

        BigDecimal discount = BigDecimal.ZERO;
        if (coupon.getDiscountType() == com.cakeplatform.api.modules.shop.Coupon.DiscountType.FLAT) {
            discount = coupon.getDiscountValue();
        } else if (coupon.getDiscountType() == com.cakeplatform.api.modules.shop.Coupon.DiscountType.PERCENTAGE) {
            discount = subtotal.multiply(coupon.getDiscountValue()).divide(BigDecimal.valueOf(100), 2, java.math.RoundingMode.HALF_UP);
            if (coupon.getMaxDiscountCap() != null && discount.compareTo(coupon.getMaxDiscountCap()) > 0) {
                discount = coupon.getMaxDiscountCap();
            }
        }

        if (discount.compareTo(subtotal) > 0) {
            discount = subtotal;
        }
        if (discount.compareTo(BigDecimal.ZERO) < 0) {
            discount = BigDecimal.ZERO;
        }

        BigDecimal newSubtotal = subtotal.subtract(discount);
        if (newSubtotal.compareTo(BigDecimal.ZERO) < 0) {
            newSubtotal = BigDecimal.ZERO;
        }

        return ValidateCouponResponse.builder()
                .valid(true)
                .code(coupon.getCode())
                .discountType(coupon.getDiscountType().name())
                .discountValue(coupon.getDiscountValue())
                .discountAmount(discount)
                .minOrderValue(coupon.getMinOrderValue())
                .maxDiscountCap(coupon.getMaxDiscountCap())
                .newSubtotal(newSubtotal)
                .message("Coupon applied successfully")
                .build();
    }

    public List<com.cakeplatform.api.modules.storefront.dto.PublicCouponResponse> getPublicShopCoupons(Long shopId) {
        getActiveShop(shopId);
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        List<com.cakeplatform.api.modules.shop.Coupon> coupons = couponRepository.findByShopId(shopId);

        return coupons.stream()
                .filter(c -> Boolean.TRUE.equals(c.getIsActive()))
                .filter(c -> c.getStartDate() == null || !c.getStartDate().isAfter(now))
                .filter(c -> c.getExpiryDate() == null || !c.getExpiryDate().isBefore(now))
                .filter(c -> c.getUsageLimit() == null || c.getUsedCount() < c.getUsageLimit())
                .map(c -> com.cakeplatform.api.modules.storefront.dto.PublicCouponResponse.builder()
                        .code(c.getCode())
                        .discountType(c.getDiscountType())
                        .discountValue(c.getDiscountValue())
                        .minOrderValue(c.getMinOrderValue())
                        .maxDiscountCap(c.getMaxDiscountCap())
                        .expiryDate(c.getExpiryDate())
                        .build())
                .collect(java.util.stream.Collectors.toList());
    }
}
