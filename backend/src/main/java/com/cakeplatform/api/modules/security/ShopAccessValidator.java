package com.cakeplatform.api.modules.security;

import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.VerificationStatus;
import com.cakeplatform.api.modules.subscription.Subscription;
import com.cakeplatform.api.modules.subscription.SubscriptionRepository;
import com.cakeplatform.api.modules.subscription.SubscriptionStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class ShopAccessValidator {

    private final ShopRepository shopRepository;
    private final SubscriptionRepository subscriptionRepository;

    private java.time.Clock clock = java.time.Clock.systemUTC();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setClock(java.time.Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    private java.time.LocalDateTime nowUtc() {
        return java.time.LocalDateTime.now(clock.withZone(java.time.ZoneOffset.UTC));
    }

    private boolean isUnexpired(Subscription subscription, java.time.LocalDateTime nowUtc) {
        return subscription != null
                && subscription.getStatus() == SubscriptionStatus.ACTIVE
                && subscription.getExpiryDate() != null
                && subscription.getExpiryDate().isAfter(nowUtc);
    }

    /**
     * Resolves the shop's effective subscription for operational and catalog access checks.
     * Always prefers the latest unexpired ACTIVE subscription so a newer PENDING, EXPIRED,
     * CANCELLED, or other non-ACTIVE record can never hide a valid ACTIVE subscription.
     * Falls back to the latest record only when no valid unexpired ACTIVE subscription exists
     * so callers preserve accurate status-specific denial messages.
     */
    private Subscription resolveEffectiveSubscription(Long shopId, java.time.LocalDateTime nowUtc) {
        List<Subscription> activeSubs = subscriptionRepository
                .findByShopIdAndStatusOrderByExpiryDateDesc(shopId, SubscriptionStatus.ACTIVE);
        if (activeSubs != null && !activeSubs.isEmpty()) {
            for (Subscription candidate : activeSubs) {
                if (isUnexpired(candidate, nowUtc)) {
                    return candidate;
                }
            }
        }

        Subscription fallbackActive = subscriptionRepository
                .findFirstByShopIdAndStatusOrderByCreatedAtDesc(shopId, SubscriptionStatus.ACTIVE)
                .orElse(null);
        if (isUnexpired(fallbackActive, nowUtc)) {
            return fallbackActive;
        }

        return subscriptionRepository.findFirstByShopIdOrderByCreatedAtDesc(shopId).orElse(null);
    }

    /**
     * Basic shop lookup by owner ID. Ensures tenant isolation (shop belongs to owner).
     * Does NOT enforce operational lifecycle gating, allowing account recovery, settings, and subscription viewing.
     */
    @Transactional(readOnly = true)
    public Shop getShopByOwnerId(Long ownerId) {
        List<Shop> shops = shopRepository.findByOwnerId(ownerId);
        if (shops.isEmpty()) {
            throw new IllegalArgumentException("Shop not found for this user");
        }
        if (shops.size() > 1) {
            log.error("Data integrity violation: Owner ID {} owns {} shops. Strictly one shop allowed per owner.", ownerId, shops.size());
            throw new IllegalStateException("Multiple shops found for single owner account");
        }
        return shops.get(0);
    }

    /**
     * Strict operational access gating for owner actions.
     * Enforces:
     * 1. Shop exists for owner (Tenant Isolation)
     * 2. Shop is not SUSPENDED
     * 3. Shop has an ACTIVE (unexpired) Subscription
     * 4. Shop status is ACTIVE
     */
    @Transactional(readOnly = true)
    public Shop getValidShopForOwner(Long ownerId) {
        Shop shop = getShopByOwnerId(ownerId);

        // Check 0: Suspended shops must be blocked from operational functions
        if (shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.SUSPENDED) {
            throw new com.cakeplatform.api.exception.SubscriptionExpiredException("Shop is suspended by administration. Please contact support.");
        }

        // Check 2: Prefer latest unexpired ACTIVE subscription; never let a newer non-ACTIVE row hide it
        java.time.LocalDateTime nowUtc = nowUtc();
        Subscription effectiveSub = resolveEffectiveSubscription(shop.getId(), nowUtc);
        if (effectiveSub == null) {
            throw new com.cakeplatform.api.exception.SubscriptionExpiredException("No subscription found. Please subscribe to a plan.");
        }

        if (effectiveSub.getStatus() == SubscriptionStatus.PENDING) {
            throw new com.cakeplatform.api.exception.SubscriptionExpiredException("Subscription is PENDING. Please renew to access this feature.");
        }

        if (effectiveSub.getStatus() == SubscriptionStatus.EXPIRED ||
            effectiveSub.getStatus() == SubscriptionStatus.SUSPENDED ||
            effectiveSub.getStatus() == SubscriptionStatus.CANCELLED ||
            effectiveSub.getExpiryDate() == null ||
            !effectiveSub.getExpiryDate().isAfter(nowUtc)) {
            throw new com.cakeplatform.api.exception.SubscriptionExpiredException("Subscription is " + effectiveSub.getStatus().name() + ". Please renew to access this feature.");
        }

        // Check 3: Shop must be ACTIVE
        if (shop.getStatus() != com.cakeplatform.api.modules.shop.ShopStatus.ACTIVE) {
            throw new com.cakeplatform.api.exception.SubscriptionExpiredException("Shop is currently " + shop.getStatus().name() + ". Please activate your subscription.");
        }

        return shop;
    }

    /**
     * Domain 1: Dashboard Overview & Alerts (GET /api/shops/my-shop, GET /api/owner/dashboard/overview)
     * Allowed: ACTIVE, EXPIRED, OWNER-DISABLED, ADMIN-RESTRICTED, and legacy INACTIVE.
     * Blocked: SUSPENDED (throws SubscriptionExpiredException instructing to contact support), DELETED.
     */
    @Transactional(readOnly = true)
    public Shop validateDashboardAccess(Long ownerId) {
        Shop shop = getShopByOwnerId(ownerId);
        if (shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.SUSPENDED) {
            throw new com.cakeplatform.api.exception.SubscriptionExpiredException("Shop is suspended by administration. Please contact support.");
        }
        return shop;
    }

    /**
     * Domain 2: Billing, Invoices & Renewal (GET/POST /api/owner/payments/**, /api/subscriptions/**)
     * Allowed: ACTIVE, EXPIRED, OWNER-DISABLED, ADMIN-RESTRICTED, and legacy INACTIVE can self-service renew.
     * Blocked from checkout: SUSPENDED (throws SubscriptionExpiredException instructing to contact support).
     */
    @Transactional(readOnly = true)
    public Shop validateBillingAccess(Long ownerId) {
        Shop shop = getShopByOwnerId(ownerId);
        if (shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.SUSPENDED) {
            throw new com.cakeplatform.api.exception.SubscriptionExpiredException("Shop is suspended by administration. Self-service renewal is unavailable. Please contact support.");
        }
        return shop;
    }

    /**
     * Domain 4: Catalog & Slot Editing (/api/products/**, /api/delivery-slots/**, /api/coupons/**)
     * Allowed: ACTIVE (including owner-disabled vacation and admin-restricted) with active unexpired subscription.
     * Blocked: EXPIRED (403), SUSPENDED (403), DELETED (404/403).
     */
    @Transactional(readOnly = true)
    public Shop validateCatalogAccess(Long ownerId) {
        Shop shop = getShopByOwnerId(ownerId);

        if (shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.SUSPENDED) {
            throw new com.cakeplatform.api.exception.SubscriptionExpiredException("Shop is suspended by administration. Catalog editing is blocked. Please contact support.");
        }

        java.time.LocalDateTime nowUtc = nowUtc();
        Subscription effectiveSub = resolveEffectiveSubscription(shop.getId(), nowUtc);
        if (effectiveSub == null) {
            throw new com.cakeplatform.api.exception.SubscriptionExpiredException("No subscription found. Please subscribe to a plan.");
        }

        if (effectiveSub.getStatus() == SubscriptionStatus.PENDING) {
            throw new com.cakeplatform.api.exception.SubscriptionExpiredException("Subscription is PENDING. Please renew to edit your catalog or capacity.");
        }

        if (effectiveSub.getStatus() == SubscriptionStatus.EXPIRED ||
            effectiveSub.getStatus() == SubscriptionStatus.SUSPENDED ||
            effectiveSub.getStatus() == SubscriptionStatus.CANCELLED ||
            effectiveSub.getExpiryDate() == null ||
            !effectiveSub.getExpiryDate().isAfter(nowUtc)) {
            throw new com.cakeplatform.api.exception.SubscriptionExpiredException("Subscription is " + effectiveSub.getStatus().name() + ". Please renew to edit your catalog or capacity.");
        }

        return shop;
    }

    /**
     * Domain 5: Compliance & Profile Remediation (PUT /api/shops/my-shop/profile, /api/compliance/**)
     * Allowed: ACTIVE, EXPIRED, OWNER-DISABLED, ADMIN-RESTRICTED, legacy INACTIVE.
     * Blocked: SUSPENDED (403), DELETED (404/403).
     */
    @Transactional(readOnly = true)
    public Shop validateComplianceAccess(Long ownerId) {
        Shop shop = getShopByOwnerId(ownerId);
        if (shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.SUSPENDED) {
            throw new com.cakeplatform.api.exception.SubscriptionExpiredException("Shop is suspended by administration. Profile updates are disabled. Please contact support.");
        }
        return shop;
    }

    /**
     * Domain 6: In-Progress Order Fulfillment Exception (PATCH /api/owner/orders/{id}/status, payment-status)
     * Allowed: ACTIVE, EXPIRED, OWNER-DISABLED, ADMIN-RESTRICTED, legacy INACTIVE, and missing/pending subscription
     *          for legitimate pre-existing orders under strict tenant isolation.
     * Blocked: SUSPENDED (403), DELETED (404/403).
     */
    @Transactional(readOnly = true)
    public Shop validateOrderFulfillmentAccess(Long ownerId) {
        Shop shop = getShopByOwnerId(ownerId);
        if (shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.SUSPENDED) {
            throw new com.cakeplatform.api.exception.SubscriptionExpiredException("Shop is suspended by administration. Order fulfillment is blocked. Please contact support.");
        }
        return shop;
    }

    /**
     * Domain 3: Historical Order Archive (GET /api/owner/orders)
     * Allowed: ACTIVE, EXPIRED, OWNER-DISABLED, ADMIN-RESTRICTED, legacy INACTIVE.
     * Blocked: SUSPENDED (403), DELETED (404/403).
     */
    @Transactional(readOnly = true)
    public Shop validateOrderArchiveAccess(Long ownerId) {
        Shop shop = getShopByOwnerId(ownerId);
        if (shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.SUSPENDED) {
            throw new com.cakeplatform.api.exception.SubscriptionExpiredException("Shop is suspended by administration. Order history access is blocked. Please contact support.");
        }
        return shop;
    }
}
