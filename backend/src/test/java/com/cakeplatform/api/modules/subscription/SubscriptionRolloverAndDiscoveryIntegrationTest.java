package com.cakeplatform.api.modules.subscription;

import com.cakeplatform.api.exception.SubscriptionExpiredException;
import com.cakeplatform.api.modules.interaction.Feedback;
import com.cakeplatform.api.modules.interaction.FeedbackRepository;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.shop.VerificationStatus;
import com.cakeplatform.api.modules.storefront.CustomerStorefrontService;
import com.cakeplatform.api.modules.storefront.dto.PopularCityDTO;
import com.cakeplatform.api.modules.storefront.dto.StorefrontShopSummaryDTO;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.modules.user.UserStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SubscriptionRolloverAndDiscoveryIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SubscriptionScheduler subscriptionScheduler;

    @Autowired
    private SubscriptionService subscriptionService;

    @Autowired
    private SubscriptionRepository subscriptionRepository;

    @Autowired
    private SubscriptionPlanRepository planRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private ShopRepository shopRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private FeedbackRepository feedbackRepository;

    @Autowired
    private CustomerStorefrontService customerStorefrontService;

    @Autowired
    private ShopAccessValidator shopAccessValidator;

    private final List<Long> createdShopIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();
    private final List<Long> createdPlanIds = new ArrayList<>();

    private SubscriptionPlan planA;
    private SubscriptionPlan planB;

    @BeforeEach
    void setUp() {
        planA = new SubscriptionPlan();
        planA.setName("M4.3 Plan A " + UUID.randomUUID().toString().substring(0, 6));
        planA.setPrice(new BigDecimal("350.00"));
        planA.setDurationDays(30);
        planA.setBillingCycle("MONTHLY");
        planA.setIsActive(true);
        planA = planRepository.save(planA);
        createdPlanIds.add(planA.getId());

        planB = new SubscriptionPlan();
        planB.setName("M4.3 Plan B " + UUID.randomUUID().toString().substring(0, 6));
        planB.setPrice(new BigDecimal("3500.00"));
        planB.setDurationDays(365);
        planB.setBillingCycle("YEARLY");
        planB.setIsActive(true);
        planB = planRepository.save(planB);
        createdPlanIds.add(planB.getId());
    }

    @AfterEach
    void cleanup() {
        for (Long shopId : createdShopIds) {
            feedbackRepository.deleteAll(feedbackRepository.findByShopIdAndIsApprovedTrueAndDeletedAtIsNullOrderByCreatedAtDesc(shopId));
            paymentRepository.deleteAll(paymentRepository.findByShopId(shopId));
            subscriptionRepository.deleteAll(subscriptionRepository.findByShopId(shopId));
            shopRepository.findByIdIncludingDeleted(shopId).ifPresent(shopRepository::delete);
        }
        createdShopIds.clear();
        for (Long userId : createdUserIds) {
            userRepository.findById(userId).ifPresent(userRepository::delete);
        }
        createdUserIds.clear();
        for (Long planId : createdPlanIds) {
            planRepository.findById(planId).ifPresent(planRepository::delete);
        }
        createdPlanIds.clear();
    }

    private Shop createShop(String prefix, ShopStatus status, String city, boolean deleted) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        User owner = new User();
        owner.setEmail(prefix.toLowerCase() + "-" + suffix + "@cakestore.test");
        owner.setFullName(prefix + " Owner");
        owner.setPasswordHash("encoded");
        owner.setRole(UserRole.SHOP_OWNER);
        owner.setStatus(UserStatus.ACTIVE);
        owner = userRepository.save(owner);
        createdUserIds.add(owner.getId());

        Shop shop = new Shop();
        shop.setOwner(owner);
        shop.setBusinessName(prefix + " Bakery " + suffix);
        shop.setEmail(owner.getEmail());
        shop.setPhone("9876543210");
        shop.setAddress("123 Cake St");
        shop.setCity(city);
        shop.setState("Karnataka");
        shop.setPincode("560001");
        shop.setLatitude(12.9716);
        shop.setLongitude(77.5946);
        shop.setTimezone("Asia/Kolkata");
        shop.setStatus(status);
        shop.setVerificationStatus(VerificationStatus.VERIFIED);
        shop.setIsOwnerEnabled(true);
        shop.setIsMarketplaceRestricted(false);
        shop.setDeleted(deleted);
        shop = shopRepository.save(shop);
        createdShopIds.add(shop.getId());
        return shop;
    }

    private Subscription createSub(Shop shop, SubscriptionPlan plan, SubscriptionStatus status, LocalDateTime start, LocalDateTime expiry) {
        Subscription s = new Subscription();
        s.setShop(shop);
        s.setPlan(plan);
        s.setStatus(status);
        s.setAmount(plan.getPrice());
        s.setStartDate(start);
        s.setExpiryDate(expiry);
        return subscriptionRepository.save(s);
    }

    @Test
    @DisplayName("M4.3: Exact UTC expiry boundary & queued rollover with multiple queued plans and idempotent retry")
    void exactExpiryBoundaryAndMultiQueuedRollover() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);

        // 1. Just before expiry (now + 5 min on same UTC calendar day) must stay ACTIVE
        Shop stillValidShop = createShop("VALID", ShopStatus.ACTIVE, "M43City", false);
        Subscription stillValid = createSub(stillValidShop, planA, SubscriptionStatus.ACTIVE, now.minusDays(30), now.plusMinutes(5));
        Subscription futurePending = createSub(stillValidShop, planB, SubscriptionStatus.PENDING, now.plusMinutes(5), now.plusDays(365));

        // 2. Just after expiry (now - 5 sec) with two queued plans -> expires old, activates ONLY first queued plan
        Shop rolloverShop = createShop("ROLL", ShopStatus.ACTIVE, "M43City", false);
        Subscription expiredActive = createSub(rolloverShop, planA, SubscriptionStatus.ACTIVE, now.minusDays(30), now.minusSeconds(5));
        LocalDateTime q1Start = now.minusSeconds(5);
        LocalDateTime q1End = now.plusDays(365);
        Subscription queued1 = createSub(rolloverShop, planB, SubscriptionStatus.PENDING, q1Start, q1End);
        Subscription queued2 = createSub(rolloverShop, planA, SubscriptionStatus.PENDING, q1End, q1End.plusDays(30));

        // 3. No queued plan & expired -> shop becomes EXPIRED
        Shop plainExpiredShop = createShop("EXPIRE", ShopStatus.ACTIVE, "M43City", false);
        Subscription plainExpired = createSub(plainExpiredShop, planA, SubscriptionStatus.ACTIVE, now.minusDays(30), now.minusSeconds(2));

        subscriptionScheduler.processSubscriptionExpiries();

        // Verify shop 1 stayed ACTIVE and futurePending stayed PENDING (not prematurely activated)
        assertEquals(SubscriptionStatus.ACTIVE, subscriptionRepository.findById(stillValid.getId()).orElseThrow().getStatus());
        assertEquals(SubscriptionStatus.PENDING, subscriptionRepository.findById(futurePending.getId()).orElseThrow().getStatus());

        // Verify shop 2 rolled over cleanly
        assertEquals(SubscriptionStatus.EXPIRED, subscriptionRepository.findById(expiredActive.getId()).orElseThrow().getStatus());
        Subscription promoted = subscriptionRepository.findById(queued1.getId()).orElseThrow();
        assertEquals(SubscriptionStatus.ACTIVE, promoted.getStatus());
        assertEquals(q1Start, promoted.getStartDate());
        assertEquals(q1End, promoted.getExpiryDate());
        assertEquals(SubscriptionStatus.PENDING, subscriptionRepository.findById(queued2.getId()).orElseThrow().getStatus());
        assertEquals(ShopStatus.ACTIVE, shopRepository.findById(rolloverShop.getId()).orElseThrow().getStatus());
        assertEquals(1, subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(rolloverShop.getId(), SubscriptionStatus.ACTIVE).size());

        // Verify shop 3 expired
        assertEquals(SubscriptionStatus.EXPIRED, subscriptionRepository.findById(plainExpired.getId()).orElseThrow().getStatus());
        assertEquals(ShopStatus.EXPIRED, shopRepository.findById(plainExpiredShop.getId()).orElseThrow().getStatus());

        // Verify scheduler retry is idempotent
        subscriptionScheduler.processSubscriptionExpiries();
        assertEquals(1, subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(rolloverShop.getId(), SubscriptionStatus.ACTIVE).size());
        assertEquals(SubscriptionStatus.PENDING, subscriptionRepository.findById(queued2.getId()).orElseThrow().getStatus());
    }

    @Test
    @DisplayName("M4.3: Suspended and INACTIVE shops promote due queued plan without granting access or reactivating shop")
    void suspendedAndInactiveShopsPreserveRestrictionsOnRollover() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);

        Shop suspendedShop = createShop("SUSP", ShopStatus.SUSPENDED, "M43SuspCity", false);
        createSub(suspendedShop, planA, SubscriptionStatus.ACTIVE, now.minusDays(30), now.minusSeconds(10));
        LocalDateTime qExpiry = now.plusDays(365);
        Subscription suspQueued = createSub(suspendedShop, planB, SubscriptionStatus.PENDING, now.minusSeconds(10), qExpiry);

        Shop inactiveShop = createShop("INACT", ShopStatus.INACTIVE, "M43SuspCity", false);
        createSub(inactiveShop, planA, SubscriptionStatus.ACTIVE, now.minusDays(30), now.minusSeconds(10));
        Subscription inactQueued = createSub(inactiveShop, planB, SubscriptionStatus.PENDING, now.minusSeconds(10), qExpiry);

        subscriptionScheduler.processSubscriptionExpiries();

        Subscription promotedSusp = subscriptionRepository.findById(suspQueued.getId()).orElseThrow();
        assertEquals(SubscriptionStatus.ACTIVE, promotedSusp.getStatus());
        assertEquals(qExpiry, promotedSusp.getExpiryDate());
        assertEquals(ShopStatus.SUSPENDED, shopRepository.findById(suspendedShop.getId()).orElseThrow().getStatus());
        assertThrows(SubscriptionExpiredException.class, () -> shopAccessValidator.getValidShopForOwner(suspendedShop.getOwner().getId()));

        assertEquals(SubscriptionStatus.ACTIVE, subscriptionRepository.findById(inactQueued.getId()).orElseThrow().getStatus());
        assertEquals(ShopStatus.INACTIVE, shopRepository.findById(inactiveShop.getId()).orElseThrow().getStatus());
    }

    @Test
    @DisplayName("M4.3 Concurrency: Concurrent rollover/expiry and payment never produce duplicate ACTIVE rows")
    void concurrentExpiryAndPaymentStayConsistent() throws Exception {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        Shop shop = createShop("CONC", ShopStatus.ACTIVE, "M43ConcCity", false);
        Subscription expiring = createSub(shop, planA, SubscriptionStatus.ACTIVE, now.minusDays(30), now.minusSeconds(10));
        createSub(shop, planB, SubscriptionStatus.PENDING, now.minusSeconds(10), now.plusDays(365));

        Payment payment = new Payment();
        payment.setShop(shop);
        payment.setPlan(planA);
        payment.setAmount(planA.getPrice());
        payment.setCurrency("INR");
        payment.setProvider("RAZORPAY");
        payment.setProviderOrderId("order_m43_conc_" + UUID.randomUUID());
        payment.setStatus("PENDING");
        payment = paymentRepository.save(payment);

        Payment finalPayment = payment;
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<?> f1 = pool.submit(() -> {
                ready.countDown();
                go.await();
                subscriptionService.expireSubscription(expiring.getId());
                return null;
            });
            Future<?> f2 = pool.submit(() -> {
                ready.countDown();
                go.await();
                return subscriptionService.processSuccessfulPayment(
                        shop.getOwner().getId(), planA, finalPayment.getProviderOrderId(), "pay_m43_conc_1", finalPayment);
            });
            ready.await();
            go.countDown();
            f1.get();
            f2.get();

            List<Subscription> active = subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(shop.getId(), SubscriptionStatus.ACTIVE);
            assertEquals(1, active.size(), "Concurrent expiry + payment must result in exactly 1 ACTIVE subscription");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("M4.3: Public discovery (paged/non-geo/nearby/cities/counts) and feedback enforce ACTIVE unexpired subscription")
    void publicDiscoveryAndFeedbackFilterIneligibleShops() throws Exception {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        String uniqueCity = "DiscCity" + UUID.randomUUID().toString().substring(0, 6);

        // 1. Eligible: ACTIVE + future ACTIVE sub + future queued PENDING
        Shop eligible = createShop("ELIG", ShopStatus.ACTIVE, uniqueCity, false);
        createSub(eligible, planA, SubscriptionStatus.ACTIVE, now.minusDays(5), now.plusDays(25));
        createSub(eligible, planB, SubscriptionStatus.PENDING, now.plusDays(25), now.plusDays(390));

        // 2. Expired: ACTIVE shop status, but subscription already expired
        Shop expiredSubShop = createShop("EXPSUB", ShopStatus.ACTIVE, uniqueCity, false);
        createSub(expiredSubShop, planA, SubscriptionStatus.ACTIVE, now.minusDays(31), now.minusSeconds(30));

        // 3. PENDING-only: ACTIVE shop status, only PENDING sub
        Shop pendingOnlyShop = createShop("PEND", ShopStatus.ACTIVE, uniqueCity, false);
        createSub(pendingOnlyShop, planA, SubscriptionStatus.PENDING, now.plusDays(1), now.plusDays(31));

        // 4. SUSPENDED shop with active sub
        Shop suspendedShop = createShop("SUSPD", ShopStatus.SUSPENDED, uniqueCity, false);
        createSub(suspendedShop, planA, SubscriptionStatus.ACTIVE, now.minusDays(1), now.plusDays(29));

        // 5. INACTIVE shop with active sub
        Shop inactiveShop = createShop("INACTD", ShopStatus.INACTIVE, uniqueCity, false);
        createSub(inactiveShop, planA, SubscriptionStatus.ACTIVE, now.minusDays(1), now.plusDays(29));

        // 6. Soft-deleted shop with active sub
        Shop deletedShop = createShop("DELD", ShopStatus.ACTIVE, uniqueCity, true);
        createSub(deletedShop, planA, SubscriptionStatus.ACTIVE, now.minusDays(1), now.plusDays(29));

        for (Shop s : List.of(eligible, expiredSubShop, pendingOnlyShop, suspendedShop, inactiveShop, deletedShop)) {
            Feedback fb = new Feedback();
            fb.setShop(s);
            fb.setCustomerDisplayName("Tester");
            fb.setRating(5);
            fb.setComment("Great cakes!");
            fb.setIsApproved(true);
            feedbackRepository.save(fb);
        }

        // Non-geo paged discovery
        Page<StorefrontShopSummaryDTO> paged = customerStorefrontService.discoverShopsPaged(
                null, null, null, uniqueCity, null, null, null, null, null,
                null, null, null, "rating", false, null, 0, 20);
        assertEquals(1, paged.getTotalElements());
        assertEquals(1, paged.getContent().size());
        assertEquals(eligible.getId(), paged.getContent().get(0).getId());

        // Nearby geo paged discovery
        Page<StorefrontShopSummaryDTO> nearby = customerStorefrontService.discoverShopsPaged(
                null, null, null, uniqueCity, null, null, null, null, null,
                12.9716, 77.5946, 10.0, "distance", false, null, 0, 20);
        assertEquals(1, nearby.getTotalElements());
        assertEquals(1, nearby.getContent().size());
        assertEquals(eligible.getId(), nearby.getContent().get(0).getId());

        // Popular cities count
        List<PopularCityDTO> cities = shopRepository.findPopularCities().stream()
                .map(r -> PopularCityDTO.builder().cityName(r.getCityName()).stateName(r.getStateName()).activeBakeryCount(r.getActiveBakeryCount()).build())
                .filter(c -> uniqueCity.equalsIgnoreCase(c.getCityName()))
                .toList();
        assertEquals(1, cities.size());
        assertEquals(1L, cities.get(0).getActiveBakeryCount());

        // Feedback endpoint: eligible returns 200; all others return 4xx
        mockMvc.perform(get("/api/storefront/shops/" + eligible.getId() + "/feedback"))
                .andExpect(status().isOk());
        for (Shop blocked : List.of(expiredSubShop, pendingOnlyShop, suspendedShop, inactiveShop, deletedShop)) {
            mockMvc.perform(get("/api/storefront/shops/" + blocked.getId() + "/feedback"))
                    .andExpect(status().is4xxClientError());
        }
    }
}
