package com.cakeplatform.api.modules.subscription;

import com.cakeplatform.api.modules.notification.NotificationRepository;
import com.cakeplatform.api.modules.notification.NotificationService;
import com.cakeplatform.api.modules.notification.NotificationType;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
@EnableScheduling
@RequiredArgsConstructor
@Slf4j
public class SubscriptionScheduler {

    static final int BATCH_SIZE = 100;

    private final SubscriptionRepository subscriptionRepository;
    private final SubscriptionService subscriptionService;
    private final NotificationService notificationService;
    private final com.cakeplatform.api.modules.notification.AdminNotificationService adminNotificationService;

    @Autowired(required = false)
    private NotificationRepository notificationRepository;

    @Scheduled(cron = "0 */5 * * * ?", zone = "UTC")
    public void processSubscriptionExpiries() {
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
        log.debug("Running 5-minute UTC subscription expiry and rollover check at {}", nowUtc);

        long afterActiveId = 0L;
        while (true) {
            List<Long> dueExpiredIds = subscriptionRepository.findDueExpiredActiveIdsAfter(
                    nowUtc, afterActiveId, PageRequest.of(0, BATCH_SIZE));
            if (dueExpiredIds == null || dueExpiredIds.isEmpty()) {
                break;
            }
            for (Long subId : dueExpiredIds) {
                try {
                    subscriptionService.expireSubscription(subId);
                } catch (Exception ex) {
                    log.error("Failed to process expiration for subscription ID {}: {}", subId, ex.getMessage(), ex);
                }
            }
            afterActiveId = dueExpiredIds.get(dueExpiredIds.size() - 1);
            if (dueExpiredIds.size() < BATCH_SIZE) {
                break;
            }
        }

        long afterPendingId = 0L;
        while (true) {
            List<Long> dueQueuedIds = subscriptionRepository.findDueQueuedPendingIdsAfter(
                    nowUtc, afterPendingId, PageRequest.of(0, BATCH_SIZE));
            if (dueQueuedIds == null || dueQueuedIds.isEmpty()) {
                break;
            }
            for (Long queuedId : dueQueuedIds) {
                try {
                    subscriptionService.activateDueQueuedSubscription(queuedId);
                } catch (Exception ex) {
                    log.error("Failed to activate queued subscription ID {}: {}", queuedId, ex.getMessage(), ex);
                }
            }
            afterPendingId = dueQueuedIds.get(dueQueuedIds.size() - 1);
            if (dueQueuedIds.size() < BATCH_SIZE) {
                break;
            }
        }
    }

    @Scheduled(cron = "0 0 0 * * ?", zone = "UTC")
    public void sendDailyExpiryReminders() {
        log.info("Running daily UTC subscription expiry reminder check...");
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
        int page = 0;

        while (true) {
            Page<Subscription> activePage = subscriptionRepository.findByStatus(
                    SubscriptionStatus.ACTIVE, PageRequest.of(page, BATCH_SIZE));
            if (activePage == null || activePage.isEmpty()) {
                break;
            }

            for (Subscription sub : activePage.getContent()) {
                try {
                    if (sub.getExpiryDate() == null || !sub.getExpiryDate().isAfter(nowUtc)) {
                        continue;
                    }
                    long daysUntilExpiry = ChronoUnit.DAYS.between(nowUtc.toLocalDate(), sub.getExpiryDate().toLocalDate());
                    if (daysUntilExpiry == 7 || daysUntilExpiry == 5 || daysUntilExpiry == 3 || daysUntilExpiry == 1) {
                        if (sub.getCancelledAt() == null) {
                            sendExpiringNotification(sub, daysUntilExpiry);
                        } else {
                            log.debug("Skipping expiring notification for cancelled subscription ID {}", sub.getId());
                        }
                    }
                } catch (Exception ex) {
                    log.error("Failed to send reminder for subscription ID {}: {}", sub.getId(), ex.getMessage(), ex);
                }
            }

            if (!activePage.hasNext()) {
                break;
            }
            page++;
        }
    }

    private void sendExpiringNotification(Subscription sub, long daysLeft) {
        Shop shop = sub.getShop();
        User owner = shop.getOwner();
        if (owner == null) {
            return;
        }
        String dayFragment = "in " + daysLeft + " days";
        if (notificationRepository != null && notificationRepository
                .existsByRecipientIdAndTypeAndReferenceIdAndMessageContaining(
                        owner.getId(), NotificationType.SUBSCRIPTION_EXPIRING, sub.getId().toString(), dayFragment)) {
            log.debug("Skipping duplicate {}-day reminder for subscription ID {}", daysLeft, sub.getId());
            return;
        }

        String message = String.format("Your subscription for %s is expiring in %d days. Please renew to avoid service interruption.",
                shop.getBusinessName(), daysLeft);

        notificationService.createNotification(
                owner,
                NotificationType.SUBSCRIPTION_EXPIRING,
                "Subscription Expiring Soon",
                message,
                sub.getId().toString(),
                true
        );

        try {
            adminNotificationService.dispatchAdminNotification(
                    com.cakeplatform.api.modules.notification.AdminNotificationType.SUBSCRIPTION_EXPIRING,
                    "Subscription Expiring: " + shop.getBusinessName(),
                    String.format("Subscription for %s is expiring in %d day(s).", shop.getBusinessName(), daysLeft),
                    com.cakeplatform.api.modules.notification.AdminNotificationPriority.HIGH,
                    com.cakeplatform.api.modules.notification.AdminNotificationCategory.SUBSCRIPTIONS,
                    sub.getId() + "-expiring-" + daysLeft,
                    "SUBSCRIPTION",
                    "/admin/shops/" + shop.getId()
            );
        } catch (Exception ignored) {}

        log.info("Sent expiring notification to Shop ID {}", shop.getId());
    }
}
