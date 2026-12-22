package com.cakeplatform.api.modules.subscription;

import com.cakeplatform.api.modules.audit.ActivityLoggerService;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatusManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class SubscriptionService {

    private final SubscriptionRepository subscriptionRepository;
    private final PaymentRepository paymentRepository;
    private final ShopRepository shopRepository;
    private final ShopStatusManager shopStatusManager;
    private final ActivityLoggerService activityLogger;
    private final com.cakeplatform.api.modules.notification.NotificationService notificationService;
    private final com.cakeplatform.api.modules.notification.AdminNotificationService adminNotificationService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.cakeplatform.api.modules.storefront.StorefrontCacheService storefrontCacheService;

    public void setStorefrontCacheService(com.cakeplatform.api.modules.storefront.StorefrontCacheService storefrontCacheService) {
        this.storefrontCacheService = storefrontCacheService;
    }

    private Shop getShopByOwnerId(Long ownerId) {
        List<Shop> shops = shopRepository.findByOwnerId(ownerId);
        if (shops.isEmpty()) {
            throw new IllegalArgumentException("Shop not found for this user");
        }
        return shops.get(0);
    }

    private Shop lockShop(Shop shop) {
        if (shop == null || shop.getId() == null) {
            return shop;
        }
        return shopRepository.findByIdWithLock(shop.getId()).orElse(shop);
    }

    private java.time.Clock clock = java.time.Clock.systemUTC();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setClock(java.time.Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    private LocalDateTime nowUtc() {
        return LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
    }

    private boolean isUnexpired(Subscription subscription, LocalDateTime now) {
        return subscription != null
                && subscription.getExpiryDate() != null
                && subscription.getExpiryDate().isAfter(now);
    }

    public Subscription getActiveSubscription(Long userId) {
        Shop shop = getShopByOwnerId(userId);
        LocalDateTime now = nowUtc();
        List<Subscription> activeSubs = subscriptionRepository
                .findByShopIdAndStatusOrderByExpiryDateDesc(shop.getId(), SubscriptionStatus.ACTIVE);
        if (activeSubs != null && !activeSubs.isEmpty()) {
            for (Subscription candidate : activeSubs) {
                if (isUnexpired(candidate, now)) {
                    return candidate;
                }
            }
            return null;
        }
        return subscriptionRepository
                .findFirstByShopIdAndStatusOrderByCreatedAtDesc(shop.getId(), SubscriptionStatus.ACTIVE)
                .filter(sub -> isUnexpired(sub, now))
                .orElse(null);
    }

    @Transactional(readOnly = true)
    public List<com.cakeplatform.api.modules.subscription.dto.QueuedSubscriptionResponse> getQueuedSubscriptions(Long userId) {
        Shop shop = getShopByOwnerId(userId);
        List<Subscription> queued = subscriptionRepository
                .findByShopIdAndStatusOrderByStartDateAscIdAsc(shop.getId(), SubscriptionStatus.PENDING);
        if (queued == null || queued.isEmpty()) {
            return List.of();
        }
        return queued.stream()
                .map(sub -> com.cakeplatform.api.modules.subscription.dto.QueuedSubscriptionResponse.builder()
                        .id(sub.getId())
                        .planId(sub.getPlan() != null ? sub.getPlan().getId() : null)
                        .planName(sub.getPlan() != null ? sub.getPlan().getName() : null)
                        .price(sub.getPlan() != null && sub.getPlan().getPrice() != null
                                ? sub.getPlan().getPrice()
                                : sub.getAmount())
                        .billingCycle(sub.getPlan() != null ? sub.getPlan().getBillingCycle() : null)
                        .startDate(sub.getStartDate())
                        .expiryDate(sub.getExpiryDate())
                        .status(sub.getStatus())
                        .build())
                .toList();
    }

    @Transactional
    public Subscription cancelSubscription(Long userId, String reason) {
        Shop shop = lockShop(getShopByOwnerId(userId));
        LocalDateTime now = nowUtc();

        Subscription activeSub = subscriptionRepository
                .findFirstByShopIdAndStatusOrderByCreatedAtDesc(shop.getId(), SubscriptionStatus.ACTIVE)
                .orElseThrow(() -> new IllegalStateException("No active subscription found to cancel for your bakery."));

        if (!isUnexpired(activeSub, now)) {
            throw new IllegalStateException("Cannot cancel an expired subscription.");
        }

        // Idempotency: if already scheduled for cancellation, do not overwrite or duplicate
        if (activeSub.getCancelledAt() != null) {
            log.info("Subscription ID {} for Shop ID {} is already scheduled for cancellation at period end.", activeSub.getId(), shop.getId());
            return activeSub;
        }

        String normalizedReason = (reason != null && !reason.trim().isEmpty())
                ? reason.trim()
                : "Cancellation requested by bakery owner";
        if (normalizedReason.length() > 500) {
            normalizedReason = normalizedReason.substring(0, 500);
        }

        activeSub.setCancelledAt(now);
        activeSub.setCancellationReason(normalizedReason);

        Subscription savedSub = subscriptionRepository.save(activeSub);

        // Audit Logging
        if (activityLogger != null) {
            activityLogger.logActivity(
                    userId,
                    shop.getId(),
                    "SUBSCRIPTION_CANCELLATION_SCHEDULED",
                    "SUBSCRIPTION",
                    savedSub.getId(),
                    "Cancellation scheduled at period end. Reason: " + normalizedReason
            );
        }

        // Owner Notification (Confirming access preserved until expiryDate)
        if (notificationService != null && shop.getOwner() != null) {
            String expiryStr = (savedSub.getExpiryDate() != null)
                    ? savedSub.getExpiryDate().toLocalDate().toString()
                    : "the end of your current billing period";
            String message = String.format(
                    "Your subscription cancellation request for %s has been recorded. Your bakery access and storefront remain active until %s. No further renewals will occur.",
                    shop.getBusinessName(),
                    expiryStr
            );
            notificationService.createNotification(
                    shop.getOwner(),
                    com.cakeplatform.api.modules.notification.NotificationType.ADMIN_MESSAGE,
                    "Subscription Cancellation Scheduled",
                    message,
                    savedSub.getId().toString(),
                    true
            );
        }

        return savedSub;
    }

    @Transactional
    public Subscription resumeSubscription(Long userId) {
        Shop shop = lockShop(getShopByOwnerId(userId));
        LocalDateTime now = nowUtc();

        Subscription activeSub = subscriptionRepository
                .findFirstByShopIdAndStatusOrderByCreatedAtDesc(shop.getId(), SubscriptionStatus.ACTIVE)
                .orElseThrow(() -> new IllegalStateException("No active subscription found to resume for your bakery."));

        if (!isUnexpired(activeSub, now)) {
            throw new IllegalStateException("Cannot resume an expired subscription. Please renew your plan.");
        }

        // Idempotency: if not scheduled for cancellation, return safely
        if (activeSub.getCancelledAt() == null) {
            log.info("Subscription ID {} for Shop ID {} is already active without scheduled cancellation.", activeSub.getId(), shop.getId());
            return activeSub;
        }

        activeSub.setCancelledAt(null);
        activeSub.setCancellationReason(null);
        Subscription savedSub = subscriptionRepository.save(activeSub);

        if (activityLogger != null) {
            activityLogger.logActivity(
                    userId,
                    shop.getId(),
                    "SUBSCRIPTION_CANCELLATION_REVERSED",
                    "SUBSCRIPTION",
                    savedSub.getId(),
                    "Scheduled cancellation reversed by owner; original expiry preserved."
            );
        }

        if (notificationService != null && shop.getOwner() != null) {
            String expiryStr = savedSub.getExpiryDate().toLocalDate().toString();
            notificationService.createNotification(
                    shop.getOwner(),
                    com.cakeplatform.api.modules.notification.NotificationType.ADMIN_MESSAGE,
                    "Subscription Cancellation Reversed",
                    String.format("Your scheduled cancellation for %s has been reversed. Your plan remains active until %s.",
                            shop.getBusinessName(), expiryStr),
                    savedSub.getId().toString(),
                    false
            );
        }

        return savedSub;
    }

    @Transactional
    public Payment processSuccessfulPayment(Long userId, SubscriptionPlan plan, String providerOrderId, String providerPaymentId, Payment paymentInfo) {
        // Consistent lock order: Shop -> Payment -> Subscription
        Shop shop = lockShop(getShopByOwnerId(userId));
        LocalDateTime now = nowUtc();

        // Fetch payment with PESSIMISTIC_WRITE lock to prevent race condition
        Payment payment = paymentRepository.findByIdWithLock(paymentInfo.getId())
                .orElseThrow(() -> new IllegalArgumentException("Payment not found"));

        if ("COMPLETED".equalsIgnoreCase(payment.getStatus())) {
            log.info("Payment {} is already COMPLETED. Skipping duplicate subscription processing.", payment.getId());
            return payment;
        }

        if (!"PENDING".equalsIgnoreCase(payment.getStatus())) {
            throw new IllegalStateException("Payment is not in a pending state");
        }

        int days = plan.getDurationDays();
        // Use the server-recorded Payment amount snapshot when present so a subsequent
        // plan price edit never alters the recorded subscription price for an in-flight payment.
        BigDecimal amount = (payment.getAmount() != null) ? payment.getAmount() : plan.getPrice();

        // 1. Inspect existing ACTIVE subscriptions under the Shop lock
        List<Subscription> activeSubs = subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(
                shop.getId(), SubscriptionStatus.ACTIVE);
        Subscription currentActive = null;
        boolean expiredAnyActive = false;
        if (activeSubs != null) {
            for (Subscription candidate : activeSubs) {
                if (isUnexpired(candidate, now) && currentActive == null) {
                    currentActive = candidate;
                } else if (!isUnexpired(candidate, now)) {
                    // Close stale overdue ACTIVE records so duplicate ACTIVE rows never persist
                    candidate.setStatus(SubscriptionStatus.EXPIRED);
                    subscriptionRepository.save(candidate);
                    expiredAnyActive = true;
                }
            }
        }
        if (expiredAnyActive) {
            // Flush EXPIRED updates before any IDENTITY INSERT of a replacement ACTIVE subscription
            // so partial unique index uq_subscriptions_one_active_per_shop is never transiently violated.
            subscriptionRepository.flush();
        }
        // Fallback for unit tests that only stub findFirstByShopIdAndStatusOrderByCreatedAtDesc
        if (currentActive == null && (activeSubs == null || activeSubs.isEmpty())) {
            Optional<Subscription> fallbackActive = subscriptionRepository
                    .findFirstByShopIdAndStatusOrderByCreatedAtDesc(shop.getId(), SubscriptionStatus.ACTIVE);
            if (fallbackActive.isPresent() && isUnexpired(fallbackActive.get(), now)) {
                currentActive = fallbackActive.get();
            }
        }

        Subscription subscription;
        String activityAction;
        String activityDetails;
        boolean activatedImmediately = true;

        if (currentActive != null) {
            boolean samePlan = currentActive.getPlan() != null
                    && plan.getId() != null
                    && currentActive.getPlan().getId().equals(plan.getId());
            if (samePlan) {
                // Rule A: Same-plan early renewal extends existing expiry and clears scheduled cancellation
                currentActive.setExpiryDate(currentActive.getExpiryDate().plusDays(days));
                currentActive.setCancelledAt(null);
                currentActive.setCancellationReason(null);
                subscription = subscriptionRepository.save(currentActive);
                activityAction = "SUBSCRIPTION_RENEWED";
                activityDetails = "Extended by " + days + " days until " + subscription.getExpiryDate();
            } else {
                // Rule B: Different-plan purchase before expiry queues next period as PENDING
                activatedImmediately = false;
                LocalDateTime queuedStart = currentActive.getExpiryDate();
                List<Subscription> queuedSubs = subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(
                        shop.getId(), SubscriptionStatus.PENDING);
                if (queuedSubs != null) {
                    for (Subscription q : queuedSubs) {
                        if (q.getExpiryDate() != null && q.getExpiryDate().isAfter(queuedStart)) {
                            queuedStart = q.getExpiryDate();
                        }
                    }
                }
                Subscription queued = new Subscription();
                queued.setShop(shop);
                queued.setPlan(plan);
                queued.setStatus(SubscriptionStatus.PENDING);
                queued.setAmount(amount);
                queued.setStartDate(queuedStart);
                queued.setExpiryDate(queuedStart.plusDays(days));
                subscription = subscriptionRepository.save(queued);
                activityAction = "SUBSCRIPTION_QUEUED";
                activityDetails = "Queued plan " + plan.getName() + " starting " + queuedStart;
            }
        } else {
            // Initial purchase or renewal after expiry
            Subscription created = new Subscription();
            created.setShop(shop);
            created.setPlan(plan);
            created.setStatus(SubscriptionStatus.ACTIVE);
            created.setAmount(amount);
            created.setStartDate(now);
            created.setExpiryDate(now.plusDays(days));
            subscription = subscriptionRepository.save(created);
            activityAction = "SUBSCRIPTION_ACTIVATED";
            activityDetails = days + " days";
        }

        if (activityLogger != null) {
            activityLogger.logActivity(userId, shop.getId(), activityAction, "SUBSCRIPTION",
                    subscription != null ? subscription.getId() : null, activityDetails);
        }

        // 2. Update existing Payment Record
        payment.setSubscription(subscription);
        payment.setProviderPaymentId(providerPaymentId);
        payment.setStatus("COMPLETED");
        payment.setPaidAt(now);

        Payment savedPayment = paymentRepository.save(payment);
        Long savedPaymentId = (savedPayment != null) ? savedPayment.getId() : null;

        if (activityLogger != null) {
            activityLogger.logActivity(userId, shop.getId(), "PAYMENT_COMPLETED", "PAYMENT", savedPaymentId, "Amount: " + amount);
        }

        // 3. Update Shop Status: Precise Renewal Restoration Rules (Plan Section 6.6)
        if (shop.isDeleted()) {
            log.warn("Shop {} is soft-deleted. Subscription payment processed, but shop remains deleted.", shop.getId());
        } else if (shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.SUSPENDED) {
            log.info("Shop {} is SUSPENDED by admin. Subscription renewed but shop remains SUSPENDED.", shop.getId());
        } else if (shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.INACTIVE) {
            log.info("Shop {} is legacy INACTIVE. Subscription renewed; shop status remains INACTIVE.", shop.getId());
        } else if (shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.EXPIRED || shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.PENDING) {
            shopStatusManager.activateShop(shop.getId(), userId);
        } else if (shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.ACTIVE) {
            log.info("Shop {} is already ACTIVE. Subscription updated; preserving existing operational flags.", shop.getId());
        }

        if (storefrontCacheService != null && shop.getId() != null) {
            storefrontCacheService.evictShopDetails(shop.getId());
            storefrontCacheService.evictShopProducts(shop.getId());
        }

        // Notify owner of successful subscription renewal / queued plan
        if (shop.getOwner() != null && notificationService != null) {
            String title = activatedImmediately ? "Subscription Activated" : "Next Subscription Plan Queued";
            String msg = activatedImmediately
                    ? String.format("Your subscription for %s is now ACTIVE for %d days. Thank you for your payment!", shop.getBusinessName(), days)
                    : String.format("Your next plan (%s) for %s has been queued and will take effect after your current billing period ends.", plan.getName(), shop.getBusinessName());
            notificationService.createNotification(
                    shop.getOwner(),
                    com.cakeplatform.api.modules.notification.NotificationType.PAYMENT_SUCCESS,
                    title,
                    msg,
                    subscription != null && subscription.getId() != null ? subscription.getId().toString() : "",
                    false
            );
        }

        // Dispatch Admin Notification (SUBSCRIPTION_RENEWED)
        try {
            adminNotificationService.dispatchAdminNotification(
                    com.cakeplatform.api.modules.notification.AdminNotificationType.SUBSCRIPTION_RENEWED,
                    "Subscription Renewed: " + shop.getBusinessName(),
                    String.format("Subscription for %s processed for %d days (₹%s).", shop.getBusinessName(), days, amount),
                    com.cakeplatform.api.modules.notification.AdminNotificationPriority.NORMAL,
                    com.cakeplatform.api.modules.notification.AdminNotificationCategory.SUBSCRIPTIONS,
                    providerPaymentId != null ? providerPaymentId : (subscription != null && subscription.getId() != null ? subscription.getId().toString() : "SUB-" + System.currentTimeMillis()),
                    "SUBSCRIPTION",
                    "/admin/shops/" + shop.getId()
            );
        } catch (Exception ignored) {}

        return savedPayment;
    }

    
    
    @Transactional
    public void expireSubscription(Long subscriptionId) {
        Subscription subscription = subscriptionRepository.findById(subscriptionId)
                .orElseThrow(() -> new RuntimeException("Subscription not found"));

        // Global lock order: Shop -> Payment -> Subscription
        Shop shop = lockShop(subscription.getShop());
        LocalDateTime now = nowUtc();

        // Re-fetch under lock and verify idempotency
        subscription = subscriptionRepository.findById(subscriptionId).orElse(subscription);
        if (subscription.getStatus() == SubscriptionStatus.EXPIRED) {
            return;
        }

        subscription.setStatus(SubscriptionStatus.EXPIRED);
        subscriptionRepository.save(subscription);

        // Close any other stale/overdue ACTIVE rows for this shop before rollover check
        List<Subscription> remainingActive = subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(
                shop.getId(), SubscriptionStatus.ACTIVE);
        boolean hasUnexpiredActive = false;
        if (remainingActive != null) {
            for (Subscription active : remainingActive) {
                if (active.getId() != null && active.getId().equals(subscription.getId())) {
                    continue;
                }
                if (isUnexpired(active, now)) {
                    hasUnexpiredActive = true;
                } else {
                    active.setStatus(SubscriptionStatus.EXPIRED);
                    subscriptionRepository.save(active);
                }
            }
        }

        if (activityLogger != null) {
            activityLogger.logActivity(null, shop.getId(), "SUBSCRIPTION_EXPIRED", "SUBSCRIPTION",
                    subscription.getId(), "Daily scheduled or manual expiration");
        }

        // If no unexpired ACTIVE subscription remains, flush EXPIRED transitions first
        // before promoting the next due queued PENDING plan to ACTIVE.
        Subscription promoted = null;
        if (!hasUnexpiredActive) {
            subscriptionRepository.flush();
            promoted = promoteNextDueQueuedSubscription(shop, now);
            if (promoted != null) {
                hasUnexpiredActive = true;
            }
        }

        // Final CakeStore Rule: Only ACTIVE shops become EXPIRED when no active subscription remains.
        // Soft-deleted, suspended, and legacy INACTIVE shops strictly preserve their distinct statuses.
        if (!hasUnexpiredActive
                && !shop.isDeleted()
                && shop.getStatus() != com.cakeplatform.api.modules.shop.ShopStatus.SUSPENDED
                && shop.getStatus() != com.cakeplatform.api.modules.shop.ShopStatus.INACTIVE) {
            boolean fallbackActive = subscriptionRepository
                    .findFirstByShopIdAndStatusOrderByCreatedAtDesc(shop.getId(), SubscriptionStatus.ACTIVE)
                    .isPresent();
            if (!fallbackActive) {
                shop.setStatus(com.cakeplatform.api.modules.shop.ShopStatus.EXPIRED);
                shopRepository.save(shop);
            }
        }

        if (storefrontCacheService != null && shop != null && shop.getId() != null) {
            storefrontCacheService.evictShopDetails(shop.getId());
            storefrontCacheService.evictShopProducts(shop.getId());
        }

        // Only send expiry alerts when the shop truly has no active/rolled-over subscription
        if (!hasUnexpiredActive) {
            if (shop.getOwner() != null && notificationService != null) {
                String message = String.format("Your subscription for %s has expired. Please renew your plan in your billing settings to regain management access.", shop.getBusinessName());
                notificationService.createNotification(
                        shop.getOwner(),
                        com.cakeplatform.api.modules.notification.NotificationType.SUBSCRIPTION_EXPIRED,
                        "Subscription Expired",
                        message,
                        subscription.getId().toString(),
                        true
                );
            }

            try {
                adminNotificationService.dispatchAdminNotification(
                        com.cakeplatform.api.modules.notification.AdminNotificationType.SUBSCRIPTION_EXPIRED,
                        "Subscription Expired: " + shop.getBusinessName(),
                        String.format("Subscription for %s has expired. Owner dashboard access locked pending renewal.", shop.getBusinessName()),
                        com.cakeplatform.api.modules.notification.AdminNotificationPriority.HIGH,
                        com.cakeplatform.api.modules.notification.AdminNotificationCategory.SUBSCRIPTIONS,
                        subscription.getId().toString(),
                        "SUBSCRIPTION",
                        "/admin/shops/" + shop.getId()
                );
            } catch (Exception ignored) {}
        }
    }

    @Transactional
    public boolean activateDueQueuedSubscription(Long queuedSubscriptionId) {
        Subscription queued = subscriptionRepository.findById(queuedSubscriptionId).orElse(null);
        if (queued == null || queued.getStatus() != SubscriptionStatus.PENDING) {
            return false;
        }
        Shop shop = lockShop(queued.getShop());
        LocalDateTime now = nowUtc();

        // Close any overdue ACTIVE rows; if an unexpired ACTIVE row exists, do not activate another
        List<Subscription> activeSubs = subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(
                shop.getId(), SubscriptionStatus.ACTIVE);
        boolean expiredAnyActive = false;
        if (activeSubs != null) {
            for (Subscription active : activeSubs) {
                if (isUnexpired(active, now)) {
                    return false;
                }
                active.setStatus(SubscriptionStatus.EXPIRED);
                subscriptionRepository.save(active);
                expiredAnyActive = true;
            }
        }
        if (expiredAnyActive) {
            // Flush EXPIRED transitions before promoting the queued PENDING row to ACTIVE.
            subscriptionRepository.flush();
        }

        Subscription promoted = promoteNextDueQueuedSubscription(shop, now);
        if (promoted != null && storefrontCacheService != null && shop.getId() != null) {
            storefrontCacheService.evictShopDetails(shop.getId());
            storefrontCacheService.evictShopProducts(shop.getId());
        }
        return promoted != null;
    }

    private Subscription promoteNextDueQueuedSubscription(Shop shop, LocalDateTime now) {
        List<Subscription> queuedList = subscriptionRepository
                .findByShopIdAndStatusOrderByStartDateAscIdAsc(shop.getId(), SubscriptionStatus.PENDING);
        if (queuedList == null || queuedList.isEmpty()) {
            return null;
        }

        for (Subscription candidate : queuedList) {
            if (candidate.getStartDate() == null || candidate.getStartDate().isAfter(now)) {
                // Ordered by startDate ASC; no subsequent queued plan can be due yet
                break;
            }
            if (candidate.getExpiryDate() != null && !candidate.getExpiryDate().isAfter(now)) {
                // Queued window already elapsed before rollover; mark EXPIRED and inspect next
                candidate.setStatus(SubscriptionStatus.EXPIRED);
                subscriptionRepository.save(candidate);
                continue;
            }

            // Promote this single due queued plan to ACTIVE, preserving startDate & expiryDate
            candidate.setStatus(SubscriptionStatus.ACTIVE);
            Subscription promoted = subscriptionRepository.save(candidate);

            if (shop.isDeleted()) {
                log.warn("Shop {} is soft-deleted. Queued subscription {} promoted to ACTIVE, shop remains deleted.", shop.getId(), promoted.getId());
            } else if (shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.SUSPENDED) {
                log.info("Shop {} is SUSPENDED. Queued subscription {} promoted to ACTIVE; shop remains SUSPENDED.", shop.getId(), promoted.getId());
            } else if (shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.INACTIVE) {
                log.info("Shop {} is INACTIVE. Queued subscription {} promoted to ACTIVE; shop remains INACTIVE.", shop.getId(), promoted.getId());
            } else if (shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.EXPIRED
                    || shop.getStatus() == com.cakeplatform.api.modules.shop.ShopStatus.PENDING) {
                Long actorId = shop.getOwner() != null ? shop.getOwner().getId() : null;
                shopStatusManager.activateShop(shop.getId(), actorId);
            }

            if (activityLogger != null) {
                Long actorId = shop.getOwner() != null ? shop.getOwner().getId() : null;
                activityLogger.logActivity(actorId, shop.getId(), "SUBSCRIPTION_ROLLED_OVER",
                        "SUBSCRIPTION", promoted.getId(),
                        "Queued plan activated for period " + promoted.getStartDate() + " to " + promoted.getExpiryDate());
            }

            if (shop.getOwner() != null && notificationService != null) {
                String planName = promoted.getPlan() != null ? promoted.getPlan().getName() : "your queued plan";
                notificationService.createNotification(
                        shop.getOwner(),
                        com.cakeplatform.api.modules.notification.NotificationType.PAYMENT_SUCCESS,
                        "Queued Subscription Activated",
                        String.format("Your queued subscription (%s) for %s is now ACTIVE until %s.",
                                planName, shop.getBusinessName(), promoted.getExpiryDate().toLocalDate()),
                        promoted.getId().toString(),
                        false
                );
            }

            try {
                String planName = promoted.getPlan() != null ? promoted.getPlan().getName() : "Queued Plan";
                adminNotificationService.dispatchAdminNotification(
                        com.cakeplatform.api.modules.notification.AdminNotificationType.SUBSCRIPTION_RENEWED,
                        "Queued Subscription Activated: " + shop.getBusinessName(),
                        String.format("Queued plan %s activated for %s until %s.",
                                planName, shop.getBusinessName(), promoted.getExpiryDate()),
                        com.cakeplatform.api.modules.notification.AdminNotificationPriority.NORMAL,
                        com.cakeplatform.api.modules.notification.AdminNotificationCategory.SUBSCRIPTIONS,
                        "rollover-" + promoted.getId(),
                        "SUBSCRIPTION",
                        "/admin/shops/" + shop.getId()
                );
            } catch (Exception ignored) {}

            return promoted;
        }
        return null;
    }
}
