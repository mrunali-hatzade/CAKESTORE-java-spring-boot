package com.cakeplatform.api.modules.subscription;

import com.cakeplatform.api.modules.notification.AdminNotificationService;
import com.cakeplatform.api.modules.notification.NotificationRepository;
import com.cakeplatform.api.modules.notification.NotificationService;
import com.cakeplatform.api.modules.notification.NotificationType;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SubscriptionSchedulerTest {

    @Mock
    private SubscriptionRepository subscriptionRepository;

    @Mock
    private SubscriptionService subscriptionService;

    @Mock
    private NotificationService notificationService;

    @Mock
    private AdminNotificationService adminNotificationService;

    @Mock
    private NotificationRepository notificationRepository;

    @InjectMocks
    private SubscriptionScheduler subscriptionScheduler;

    @Test
    void testSchedulesConfiguredCorrectly() throws NoSuchMethodException {
        Method expiryMethod = SubscriptionScheduler.class.getMethod("processSubscriptionExpiries");
        Scheduled expiryScheduled = expiryMethod.getAnnotation(Scheduled.class);
        assertNotNull(expiryScheduled);
        assertEquals("0 */5 * * * ?", expiryScheduled.cron());
        assertEquals("UTC", expiryScheduled.zone());

        Method reminderMethod = SubscriptionScheduler.class.getMethod("sendDailyExpiryReminders");
        Scheduled reminderScheduled = reminderMethod.getAnnotation(Scheduled.class);
        assertNotNull(reminderScheduled);
        assertEquals("0 0 0 * * ?", reminderScheduled.cron());
        assertEquals("UTC", reminderScheduled.zone());
    }

    @Test
    void testBoundedBatchingAndFailureIsolation() {
        List<Long> batch1 = new ArrayList<>();
        for (long i = 1; i <= SubscriptionScheduler.BATCH_SIZE; i++) {
            batch1.add(i);
        }
        List<Long> batch2 = List.of(101L, 102L);

        when(subscriptionRepository.findDueExpiredActiveIdsAfter(any(LocalDateTime.class), eq(0L), eq(PageRequest.of(0, SubscriptionScheduler.BATCH_SIZE))))
                .thenReturn(batch1);
        when(subscriptionRepository.findDueExpiredActiveIdsAfter(any(LocalDateTime.class), eq(100L), eq(PageRequest.of(0, SubscriptionScheduler.BATCH_SIZE))))
                .thenReturn(batch2);
        when(subscriptionRepository.findDueQueuedPendingIdsAfter(any(LocalDateTime.class), eq(0L), eq(PageRequest.of(0, SubscriptionScheduler.BATCH_SIZE))))
                .thenReturn(List.of(201L));

        doThrow(new RuntimeException("Simulated DB error on sub 1")).when(subscriptionService).expireSubscription(1L);

        subscriptionScheduler.processSubscriptionExpiries();

        verify(subscriptionService).expireSubscription(1L);
        verify(subscriptionService).expireSubscription(100L);
        verify(subscriptionService).expireSubscription(101L);
        verify(subscriptionService).expireSubscription(102L);
        verify(subscriptionService).activateDueQueuedSubscription(201L);
    }

    @Test
    void testDailyRemindersSuppressCancelledAndDeduplicate() {
        ReflectionTestUtils.setField(subscriptionScheduler, "notificationRepository", notificationRepository);

        Shop shop = new Shop();
        shop.setId(1L);
        shop.setBusinessName("Sweet Delights");
        User owner = new User();
        owner.setId(99L);
        shop.setOwner(owner);

        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);

        Subscription cancelledExpiring = new Subscription();
        cancelledExpiring.setId(30L);
        cancelledExpiring.setStatus(SubscriptionStatus.ACTIVE);
        cancelledExpiring.setExpiryDate(nowUtc.plusDays(3).plusHours(1));
        cancelledExpiring.setCancelledAt(nowUtc.minusDays(2));
        cancelledExpiring.setShop(shop);

        Subscription activeExpiring = new Subscription();
        activeExpiring.setId(31L);
        activeExpiring.setStatus(SubscriptionStatus.ACTIVE);
        activeExpiring.setExpiryDate(nowUtc.plusDays(3).plusHours(1));
        activeExpiring.setCancelledAt(null);
        activeExpiring.setShop(shop);

        Subscription alreadyReminded = new Subscription();
        alreadyReminded.setId(32L);
        alreadyReminded.setStatus(SubscriptionStatus.ACTIVE);
        alreadyReminded.setExpiryDate(nowUtc.plusDays(3).plusHours(1));
        alreadyReminded.setCancelledAt(null);
        alreadyReminded.setShop(shop);

        when(subscriptionRepository.findByStatus(SubscriptionStatus.ACTIVE, PageRequest.of(0, SubscriptionScheduler.BATCH_SIZE)))
                .thenReturn(new PageImpl<>(List.of(cancelledExpiring, activeExpiring, alreadyReminded)));
        when(notificationRepository.existsByRecipientIdAndTypeAndReferenceIdAndMessageContaining(
                eq(99L), eq(NotificationType.SUBSCRIPTION_EXPIRING), eq("31"), eq("in 3 days")))
                .thenReturn(false);
        when(notificationRepository.existsByRecipientIdAndTypeAndReferenceIdAndMessageContaining(
                eq(99L), eq(NotificationType.SUBSCRIPTION_EXPIRING), eq("32"), eq("in 3 days")))
                .thenReturn(true);

        subscriptionScheduler.sendDailyExpiryReminders();

        verify(notificationService, times(1)).createNotification(
                eq(owner),
                eq(NotificationType.SUBSCRIPTION_EXPIRING),
                eq("Subscription Expiring Soon"),
                contains("in 3 days"),
                eq("31"),
                eq(true)
        );
        verify(notificationService, never()).createNotification(any(), any(), any(), any(), eq("30"), anyBoolean());
        verify(notificationService, never()).createNotification(any(), any(), any(), any(), eq("32"), anyBoolean());
    }
}
