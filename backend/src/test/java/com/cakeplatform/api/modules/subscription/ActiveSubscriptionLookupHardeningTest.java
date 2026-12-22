package com.cakeplatform.api.modules.subscription;

import com.cakeplatform.api.exception.SubscriptionExpiredException;
import com.cakeplatform.api.modules.audit.ActivityLoggerService;
import com.cakeplatform.api.modules.notification.AdminNotificationService;
import com.cakeplatform.api.modules.notification.NotificationService;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.shop.ShopStatusManager;
import com.cakeplatform.api.modules.user.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class ActiveSubscriptionLookupHardeningTest {

    private static final Instant FIXED_INSTANT = Instant.parse("2026-12-22T06:00:00Z");
    private static final LocalDateTime NOW_UTC = LocalDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC);

    @Mock
    private SubscriptionRepository subscriptionRepository;
    @Mock
    private PaymentRepository paymentRepository;
    @Mock
    private ShopRepository shopRepository;
    @Mock
    private ShopStatusManager shopStatusManager;
    @Mock
    private ActivityLoggerService activityLogger;
    @Mock
    private NotificationService notificationService;
    @Mock
    private AdminNotificationService adminNotificationService;

    private SubscriptionService subscriptionService;
    private ShopAccessValidator shopAccessValidator;

    private User owner;
    private Shop activeShop;

    @BeforeEach
    void setUp() {
        subscriptionService = new SubscriptionService(
                subscriptionRepository,
                paymentRepository,
                shopRepository,
                shopStatusManager,
                activityLogger,
                notificationService,
                adminNotificationService
        );
        subscriptionService.setClock(FIXED_CLOCK);

        shopAccessValidator = new ShopAccessValidator(shopRepository, subscriptionRepository);
        shopAccessValidator.setClock(FIXED_CLOCK);

        owner = new User();
        owner.setId(42L);
        owner.setEmail("owner@cakestore.test");

        activeShop = new Shop();
        activeShop.setId(10L);
        activeShop.setBusinessName("Test Bakery");
        activeShop.setStatus(ShopStatus.ACTIVE);
        activeShop.setOwner(owner);
    }

    private Subscription sub(Long id, SubscriptionStatus status, LocalDateTime start, LocalDateTime expiry) {
        Subscription s = new Subscription();
        s.setId(id);
        s.setShop(activeShop);
        s.setStatus(status);
        s.setAmount(BigDecimal.valueOf(350));
        s.setStartDate(start);
        s.setExpiryDate(expiry);
        return s;
    }

    // -------------------------------------------------------------------------
    // D-3: SubscriptionService.getActiveSubscription() expiry-aware lookup
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("D-3.1: ACTIVE subscription with future expiry is returned and grants access")
    void activeFutureSubscription_returnedAndAllowed() {
        Subscription futureSub = sub(1L, SubscriptionStatus.ACTIVE, NOW_UTC.minusDays(5), NOW_UTC.plusSeconds(1));
        when(shopRepository.findByOwnerId(owner.getId())).thenReturn(List.of(activeShop));
        when(subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(activeShop.getId(), SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(futureSub));

        assertSame(futureSub, subscriptionService.getActiveSubscription(owner.getId()));
        assertSame(activeShop, shopAccessValidator.getValidShopForOwner(owner.getId()));
        assertSame(activeShop, shopAccessValidator.validateCatalogAccess(owner.getId()));
    }

    @Test
    @DisplayName("D-3.2: ACTIVE subscription expiring exactly at nowUtc is NOT valid")
    void activeExpiringExactlyNow_rejected() {
        Subscription exactBoundarySub = sub(2L, SubscriptionStatus.ACTIVE, NOW_UTC.minusDays(30), NOW_UTC);
        when(shopRepository.findByOwnerId(owner.getId())).thenReturn(List.of(activeShop));
        when(subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(activeShop.getId(), SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(exactBoundarySub));
        when(subscriptionRepository.findFirstByShopIdAndStatusOrderByCreatedAtDesc(activeShop.getId(), SubscriptionStatus.ACTIVE))
                .thenReturn(Optional.of(exactBoundarySub));
        when(subscriptionRepository.findFirstByShopIdOrderByCreatedAtDesc(activeShop.getId()))
                .thenReturn(Optional.of(exactBoundarySub));

        assertNull(subscriptionService.getActiveSubscription(owner.getId()));
        assertThrows(SubscriptionExpiredException.class, () -> shopAccessValidator.getValidShopForOwner(owner.getId()));
        assertThrows(SubscriptionExpiredException.class, () -> shopAccessValidator.validateCatalogAccess(owner.getId()));
    }

    @Test
    @DisplayName("D-3.3: ACTIVE subscription with past expiry before scheduler runs is NOT valid")
    void activePastExpiryBeforeScheduler_rejected() {
        Subscription overdueSub = sub(3L, SubscriptionStatus.ACTIVE, NOW_UTC.minusDays(31), NOW_UTC.minusMinutes(2));
        when(shopRepository.findByOwnerId(owner.getId())).thenReturn(List.of(activeShop));
        when(subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(activeShop.getId(), SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(overdueSub));
        when(subscriptionRepository.findFirstByShopIdAndStatusOrderByCreatedAtDesc(activeShop.getId(), SubscriptionStatus.ACTIVE))
                .thenReturn(Optional.of(overdueSub));
        when(subscriptionRepository.findFirstByShopIdOrderByCreatedAtDesc(activeShop.getId()))
                .thenReturn(Optional.of(overdueSub));

        assertNull(subscriptionService.getActiveSubscription(owner.getId()));
        assertThrows(SubscriptionExpiredException.class, () -> shopAccessValidator.getValidShopForOwner(owner.getId()));
        assertThrows(SubscriptionExpiredException.class, () -> shopAccessValidator.validateCatalogAccess(owner.getId()));
        // Read-only lookup must never mutate status in DB
        assertEquals(SubscriptionStatus.ACTIVE, overdueSub.getStatus());
        verify(subscriptionRepository, never()).save(any());
    }

    @Test
    @DisplayName("D-3.4: No valid ACTIVE subscription returns null and denies operational/catalog access")
    void noActiveSubscription_returnsNullAndDenied() {
        when(shopRepository.findByOwnerId(owner.getId())).thenReturn(List.of(activeShop));
        when(subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(activeShop.getId(), SubscriptionStatus.ACTIVE))
                .thenReturn(List.of());
        when(subscriptionRepository.findFirstByShopIdAndStatusOrderByCreatedAtDesc(activeShop.getId(), SubscriptionStatus.ACTIVE))
                .thenReturn(Optional.empty());
        when(subscriptionRepository.findFirstByShopIdOrderByCreatedAtDesc(activeShop.getId()))
                .thenReturn(Optional.empty());

        assertNull(subscriptionService.getActiveSubscription(owner.getId()));
        assertThrows(SubscriptionExpiredException.class, () -> shopAccessValidator.getValidShopForOwner(owner.getId()));
        assertThrows(SubscriptionExpiredException.class, () -> shopAccessValidator.validateCatalogAccess(owner.getId()));
    }

    // -------------------------------------------------------------------------
    // D-4: ShopAccessValidator prefers latest unexpired ACTIVE over newer rows
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("D-4.1: Older valid ACTIVE is NOT hidden by a newer PENDING subscription")
    void olderActiveWithNewerPending_allowsAccess() {
        Subscription olderActive = sub(10L, SubscriptionStatus.ACTIVE, NOW_UTC.minusDays(10), NOW_UTC.plusDays(20));
        when(shopRepository.findByOwnerId(owner.getId())).thenReturn(List.of(activeShop));
        when(subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(activeShop.getId(), SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(olderActive));

        assertSame(activeShop, shopAccessValidator.getValidShopForOwner(owner.getId()));
        assertSame(activeShop, shopAccessValidator.validateCatalogAccess(owner.getId()));
        // Never fell back to findFirstByShopIdOrderByCreatedAtDesc
        verify(subscriptionRepository, never()).findFirstByShopIdOrderByCreatedAtDesc(activeShop.getId());
    }

    @Test
    @DisplayName("D-4.2: Older valid ACTIVE is NOT hidden by a newer EXPIRED subscription")
    void olderActiveWithNewerExpired_allowsAccess() {
        Subscription olderActive = sub(11L, SubscriptionStatus.ACTIVE, NOW_UTC.minusDays(5), NOW_UTC.plusDays(25));
        when(shopRepository.findByOwnerId(owner.getId())).thenReturn(List.of(activeShop));
        when(subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(activeShop.getId(), SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(olderActive));

        assertSame(activeShop, shopAccessValidator.getValidShopForOwner(owner.getId()));
        assertSame(activeShop, shopAccessValidator.validateCatalogAccess(owner.getId()));
        verify(subscriptionRepository, never()).findFirstByShopIdOrderByCreatedAtDesc(activeShop.getId());
    }

    @Test
    @DisplayName("D-4.3: Multiple ACTIVE rows pick the latest unexpired ACTIVE subscription")
    void multipleActiveRows_picksLatestUnexpired() {
        Subscription newerExpiryActive = sub(22L, SubscriptionStatus.ACTIVE, NOW_UTC.minusDays(1), NOW_UTC.plusDays(29));
        Subscription shorterExpiryActive = sub(21L, SubscriptionStatus.ACTIVE, NOW_UTC.minusDays(15), NOW_UTC.plusDays(15));
        when(shopRepository.findByOwnerId(owner.getId())).thenReturn(List.of(activeShop));
        when(subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(activeShop.getId(), SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(newerExpiryActive, shorterExpiryActive));

        assertSame(newerExpiryActive, subscriptionService.getActiveSubscription(owner.getId()));
        assertSame(activeShop, shopAccessValidator.getValidShopForOwner(owner.getId()));
    }

    @Test
    @DisplayName("D-4.4: SUSPENDED shop remains blocked across operational, catalog, and dashboard access")
    void suspendedShop_remainsBlocked() {
        activeShop.setStatus(ShopStatus.SUSPENDED);
        when(shopRepository.findByOwnerId(owner.getId())).thenReturn(List.of(activeShop));

        assertThrows(SubscriptionExpiredException.class, () -> shopAccessValidator.getValidShopForOwner(owner.getId()));
        assertThrows(SubscriptionExpiredException.class, () -> shopAccessValidator.validateCatalogAccess(owner.getId()));
        assertThrows(SubscriptionExpiredException.class, () -> shopAccessValidator.validateDashboardAccess(owner.getId()));
    }

    @Test
    @DisplayName("D-4.5: INACTIVE shop is blocked for operational access but retains dashboard access")
    void inactiveShop_preservesExistingPolicy() {
        activeShop.setStatus(ShopStatus.INACTIVE);
        Subscription validSub = sub(30L, SubscriptionStatus.ACTIVE, NOW_UTC.minusDays(5), NOW_UTC.plusDays(25));
        when(shopRepository.findByOwnerId(owner.getId())).thenReturn(List.of(activeShop));
        when(subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(activeShop.getId(), SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(validSub));

        assertThrows(SubscriptionExpiredException.class, () -> shopAccessValidator.getValidShopForOwner(owner.getId()));
        assertSame(activeShop, shopAccessValidator.validateDashboardAccess(owner.getId()));
        assertSame(activeShop, shopAccessValidator.validateCatalogAccess(owner.getId()));
    }

    @Test
    @DisplayName("D-4.6: Queued plan rollover promotes due PENDING plan at fixed clock time")
    void queuedPlanRollover_activatesAtDueTime() {
        Subscription expiredActive = sub(40L, SubscriptionStatus.ACTIVE, NOW_UTC.minusDays(30), NOW_UTC);
        Subscription queuedDue = sub(41L, SubscriptionStatus.PENDING, NOW_UTC, NOW_UTC.plusDays(30));
        SubscriptionPlan plan = new SubscriptionPlan();
        plan.setId(2L);
        plan.setName("Annual Studio");
        queuedDue.setPlan(plan);

        when(shopRepository.findByIdWithLock(activeShop.getId())).thenReturn(Optional.of(activeShop));
        when(subscriptionRepository.findById(41L)).thenReturn(Optional.of(queuedDue));
        when(subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(activeShop.getId(), SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(expiredActive));
        when(subscriptionRepository.findByShopIdAndStatusOrderByStartDateAscIdAsc(activeShop.getId(), SubscriptionStatus.PENDING))
                .thenReturn(List.of(queuedDue));
        when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(inv -> inv.getArgument(0));

        boolean promoted = subscriptionService.activateDueQueuedSubscription(41L);

        assertTrue(promoted);
        assertEquals(SubscriptionStatus.EXPIRED, expiredActive.getStatus());
        assertEquals(SubscriptionStatus.ACTIVE, queuedDue.getStatus());
    }

    @Test
    @DisplayName("D-4.7: Renewal after expiry creates new ACTIVE subscription anchored to fixed UTC clock")
    void renewalAfterExpiry_createsActiveFromFixedClock() {
        activeShop.setStatus(ShopStatus.EXPIRED);
        Subscription overdue = sub(50L, SubscriptionStatus.ACTIVE, NOW_UTC.minusDays(31), NOW_UTC.minusDays(1));
        SubscriptionPlan plan = new SubscriptionPlan();
        plan.setId(1L);
        plan.setName("Monthly Studio");
        plan.setPrice(BigDecimal.valueOf(350));
        plan.setDurationDays(30);

        Payment payment = new Payment();
        payment.setId(900L);
        payment.setShop(activeShop);
        payment.setPlan(plan);
        payment.setAmount(BigDecimal.valueOf(350));
        payment.setStatus("PENDING");

        when(shopRepository.findByOwnerId(owner.getId())).thenReturn(List.of(activeShop));
        when(shopRepository.findByIdWithLock(activeShop.getId())).thenReturn(Optional.of(activeShop));
        when(paymentRepository.findByIdWithLock(900L)).thenReturn(Optional.of(payment));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(activeShop.getId(), SubscriptionStatus.ACTIVE))
                .thenReturn(List.of(overdue));
        when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(inv -> {
            Subscription s = inv.getArgument(0);
            if (s.getId() == null) s.setId(51L);
            return s;
        });

        Payment saved = subscriptionService.processSuccessfulPayment(owner.getId(), plan, "ord_900", "pay_900", payment);

        assertEquals("COMPLETED", saved.getStatus());
        assertEquals(SubscriptionStatus.EXPIRED, overdue.getStatus());
        assertNotNull(saved.getSubscription());
        assertEquals(SubscriptionStatus.ACTIVE, saved.getSubscription().getStatus());
        assertEquals(NOW_UTC, saved.getSubscription().getStartDate());
        assertEquals(NOW_UTC.plusDays(30), saved.getSubscription().getExpiryDate());
        verify(shopStatusManager).activateShop(activeShop.getId(), owner.getId());
    }
}
