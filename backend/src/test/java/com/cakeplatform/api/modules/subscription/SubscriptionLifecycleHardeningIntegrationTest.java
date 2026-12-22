package com.cakeplatform.api.modules.subscription;

import com.cakeplatform.api.exception.SubscriptionExpiredException;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.payment.RazorpayService;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.shop.ShopStatusManager;
import com.cakeplatform.api.modules.shop.VerificationStatus;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.modules.user.UserStatus;
import com.cakeplatform.api.security.CustomUserDetails;
import com.cakeplatform.api.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SubscriptionLifecycleHardeningIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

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
    private ShopAccessValidator shopAccessValidator;

    @Autowired
    private ShopStatusManager shopStatusManager;

    @Autowired
    private RazorpayService razorpayService;

    @Autowired
    private JwtService jwtService;

    private final List<Long> createdShopIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();
    private final List<Long> createdPlanIds = new ArrayList<>();

    private SubscriptionPlan monthlyPlan;
    private SubscriptionPlan yearlyPlan;

    @BeforeEach
    void setUpPlans() {
        monthlyPlan = new SubscriptionPlan();
        monthlyPlan.setName("M4.2 Monthly " + UUID.randomUUID().toString().substring(0, 6));
        monthlyPlan.setDescription("Monthly test plan");
        monthlyPlan.setPrice(new BigDecimal("350.00"));
        monthlyPlan.setDurationDays(30);
        monthlyPlan.setBillingCycle("MONTHLY");
        monthlyPlan.setIsActive(true);
        monthlyPlan = planRepository.save(monthlyPlan);
        createdPlanIds.add(monthlyPlan.getId());

        yearlyPlan = new SubscriptionPlan();
        yearlyPlan.setName("M4.2 Yearly " + UUID.randomUUID().toString().substring(0, 6));
        yearlyPlan.setDescription("Yearly test plan");
        yearlyPlan.setPrice(new BigDecimal("3500.00"));
        yearlyPlan.setDurationDays(365);
        yearlyPlan.setBillingCycle("YEARLY");
        yearlyPlan.setIsActive(true);
        yearlyPlan = planRepository.save(yearlyPlan);
        createdPlanIds.add(yearlyPlan.getId());
    }

    @AfterEach
    void cleanup() {
        for (Long shopId : createdShopIds) {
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

    private Shop createShopWithOwner(String prefix, ShopStatus status) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        User owner = new User();
        owner.setEmail(prefix.toLowerCase() + "-" + suffix + "@cakestore.test");
        owner.setFullName(prefix + " Owner");
        owner.setPasswordHash("encoded-test-password");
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
        shop.setCity("Bengaluru");
        shop.setState("Karnataka");
        shop.setPincode("560001");
        shop.setTimezone("Asia/Kolkata");
        shop.setStatus(status);
        shop.setVerificationStatus(VerificationStatus.VERIFIED);
        shop = shopRepository.save(shop);
        createdShopIds.add(shop.getId());
        return shop;
    }

    private String ownerJwt(User owner) {
        return jwtService.generateToken(new CustomUserDetails(owner));
    }

    private Payment createPendingPayment(Shop shop, SubscriptionPlan plan, String orderId) {
        Payment p = new Payment();
        p.setShop(shop);
        p.setPlan(plan);
        p.setAmount(plan.getPrice());
        p.setCurrency("INR");
        p.setProvider("RAZORPAY");
        p.setProviderOrderId(orderId);
        p.setStatus("PENDING");
        return paymentRepository.save(p);
    }

    private Subscription createSubscription(Shop shop, SubscriptionPlan plan, SubscriptionStatus status, LocalDateTime start, LocalDateTime expiry) {
        Subscription sub = new Subscription();
        sub.setShop(shop);
        sub.setPlan(plan);
        sub.setStatus(status);
        sub.setAmount(plan.getPrice());
        sub.setStartDate(start);
        sub.setExpiryDate(expiry);
        return subscriptionRepository.save(sub);
    }

    @Test
    @DisplayName("M4.2: Same-plan early renewal extends expiry and clears scheduled cancellation without duplicate ACTIVE rows")
    void samePlanEarlyRenewalExtendsExpiryAndClearsCancellation() {
        Shop shop = createShopWithOwner("EARLY", ShopStatus.ACTIVE);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        LocalDateTime initialExpiry = now.plusDays(12);

        Subscription sub = createSubscription(shop, monthlyPlan, SubscriptionStatus.ACTIVE, now.minusDays(18), initialExpiry);
        sub.setCancelledAt(now.minusHours(2));
        sub.setCancellationReason("Testing renewal");
        subscriptionRepository.save(sub);

        Payment p = createPendingPayment(shop, monthlyPlan, "order_early_" + UUID.randomUUID());
        subscriptionService.processSuccessfulPayment(shop.getOwner().getId(), monthlyPlan, p.getProviderOrderId(), "pay_early_1", p);

        List<Subscription> activeSubs = subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(shop.getId(), SubscriptionStatus.ACTIVE);
        assertEquals(1, activeSubs.size(), "Must not create duplicate ACTIVE subscriptions");
        Subscription updated = activeSubs.get(0);
        assertEquals(initialExpiry.plusDays(30), updated.getExpiryDate());
        assertNull(updated.getCancelledAt(), "Scheduled cancellation must be cleared on renewal");
        assertNull(updated.getCancellationReason());
    }

    @Test
    @DisplayName("M4.2: Different-plan purchase before expiry queues PENDING plan without interrupting ACTIVE access")
    void differentPlanBeforeExpiryIsQueued() {
        Shop shop = createShopWithOwner("QUEUE", ShopStatus.ACTIVE);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        LocalDateTime activeExpiry = now.plusDays(10);
        Subscription active = createSubscription(shop, monthlyPlan, SubscriptionStatus.ACTIVE, now.minusDays(20), activeExpiry);

        Payment p = createPendingPayment(shop, yearlyPlan, "order_queue_" + UUID.randomUUID());
        subscriptionService.processSuccessfulPayment(shop.getOwner().getId(), yearlyPlan, p.getProviderOrderId(), "pay_queue_1", p);

        List<Subscription> activeSubs = subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(shop.getId(), SubscriptionStatus.ACTIVE);
        assertEquals(1, activeSubs.size());
        assertEquals(active.getId(), activeSubs.get(0).getId());
        assertEquals(activeExpiry, activeSubs.get(0).getExpiryDate());

        List<Subscription> queuedSubs = subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(shop.getId(), SubscriptionStatus.PENDING);
        assertEquals(1, queuedSubs.size());
        assertEquals(yearlyPlan.getId(), queuedSubs.get(0).getPlan().getId());
        assertEquals(activeExpiry, queuedSubs.get(0).getStartDate());
        assertEquals(activeExpiry.plusDays(365), queuedSubs.get(0).getExpiryDate());

        // Operational access must still succeed while underlying ACTIVE subscription is valid
        assertNotNull(shopAccessValidator.getValidShopForOwner(shop.getOwner().getId()));
        assertNotNull(shopAccessValidator.validateCatalogAccess(shop.getOwner().getId()));
    }

    @Test
    @DisplayName("M4.2: Renewal after expiry restores ShopStatus.ACTIVE and creates new ACTIVE subscription")
    void renewalAfterExpiryRestoresActiveShop() {
        Shop shop = createShopWithOwner("EXPIRED", ShopStatus.EXPIRED);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        createSubscription(shop, monthlyPlan, SubscriptionStatus.EXPIRED, now.minusDays(35), now.minusDays(5));

        Payment p = createPendingPayment(shop, monthlyPlan, "order_exp_" + UUID.randomUUID());
        subscriptionService.processSuccessfulPayment(shop.getOwner().getId(), monthlyPlan, p.getProviderOrderId(), "pay_exp_1", p);

        Shop refreshed = shopRepository.findById(shop.getId()).orElseThrow();
        assertEquals(ShopStatus.ACTIVE, refreshed.getStatus());
        List<Subscription> activeSubs = subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(shop.getId(), SubscriptionStatus.ACTIVE);
        assertEquals(1, activeSubs.size());
        assertTrue(activeSubs.get(0).getExpiryDate().isAfter(now.plusDays(29)));
    }

    @Test
    @DisplayName("M4.2: Cancel, idempotent repeat cancel, resume, idempotent resume, and post-expiry rejection via API")
    void cancelAndResumeApiLifecycle() throws Exception {
        Shop shop = createShopWithOwner("API", ShopStatus.ACTIVE);
        Shop otherShop = createShopWithOwner("OTHER", ShopStatus.ACTIVE);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        LocalDateTime originalExpiry = now.plusDays(15);
        createSubscription(shop, monthlyPlan, SubscriptionStatus.ACTIVE, now.minusDays(15), originalExpiry);

        String token = ownerJwt(shop.getOwner());
        String otherToken = ownerJwt(otherShop.getOwner());

        // 1. Cancel happy path
        mockMvc.perform(post("/api/owner/subscriptions/cancel")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Closing for renovation\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.cancellationReason").value("Closing for renovation"));

        // 2. Repeated cancel is idempotent (preserves original reason)
        mockMvc.perform(post("/api/owner/subscriptions/cancel")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Second reason\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancellationReason").value("Closing for renovation"));

        // 3. Cross-tenant: Other owner cannot cancel/resume Shop A (no active sub on otherShop -> 400/409)
        mockMvc.perform(post("/api/owner/subscriptions/resume")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().is4xxClientError());
        Subscription stillCancelled = subscriptionRepository.findFirstByShopIdAndStatusOrderByCreatedAtDesc(shop.getId(), SubscriptionStatus.ACTIVE).orElseThrow();
        assertNotNull(stillCancelled.getCancelledAt());

        // 4. Resume clears cancellation metadata and preserves expiryDate
        mockMvc.perform(post("/api/owner/subscriptions/resume")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.cancelledAt").doesNotExist());

        Subscription resumed = subscriptionRepository.findFirstByShopIdAndStatusOrderByCreatedAtDesc(shop.getId(), SubscriptionStatus.ACTIVE).orElseThrow();
        assertNull(resumed.getCancelledAt());
        assertNull(resumed.getCancellationReason());
        assertEquals(originalExpiry, resumed.getExpiryDate());

        // 5. Repeated resume is idempotent
        mockMvc.perform(post("/api/owner/subscriptions/resume")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        // 6. Reversal after expiry is rejected
        resumed.setExpiryDate(now.minusMinutes(1));
        subscriptionRepository.save(resumed);
        assertThrows(IllegalStateException.class, () -> subscriptionService.resumeSubscription(shop.getOwner().getId()));
        assertThrows(IllegalStateException.class, () -> subscriptionService.cancelSubscription(shop.getOwner().getId(), "Too late"));
    }

    @Test
    @DisplayName("M4.2: Suspended owner can cancel without lifting suspension or granting operational access")
    void suspendedOwnerCanCancelWithoutLiftingSuspension() throws Exception {
        Shop shop = createShopWithOwner("SUSP", ShopStatus.SUSPENDED);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        createSubscription(shop, monthlyPlan, SubscriptionStatus.ACTIVE, now.minusDays(5), now.plusDays(25));

        mockMvc.perform(post("/api/owner/subscriptions/cancel")
                        .header("Authorization", "Bearer " + ownerJwt(shop.getOwner()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Owner cancelling while suspended\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelledAt").exists());

        Shop refreshed = shopRepository.findById(shop.getId()).orElseThrow();
        assertEquals(ShopStatus.SUSPENDED, refreshed.getStatus());
        assertThrows(SubscriptionExpiredException.class, () -> shopAccessValidator.getValidShopForOwner(shop.getOwner().getId()));
    }

    @Test
    @DisplayName("M4.2: Admin activation rejects expired ACTIVE subscription; PENDING-only rejects operational access")
    void adminActivationAndPendingAccessRestrictions() {
        Shop shop = createShopWithOwner("ADMINACT", ShopStatus.EXPIRED);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);

        // Overdue ACTIVE row (before scheduler runs) must still be rejected by ShopStatusManager.activateShop
        createSubscription(shop, monthlyPlan, SubscriptionStatus.ACTIVE, now.minusDays(31), now.minusSeconds(5));
        assertThrows(RuntimeException.class, () -> shopStatusManager.activateShop(shop.getId(), shop.getOwner().getId()));

        // PENDING-only subscription must be rejected from operational & catalog access
        Shop pendingShop = createShopWithOwner("PENDONLY", ShopStatus.ACTIVE);
        createSubscription(pendingShop, monthlyPlan, SubscriptionStatus.PENDING, now.plusDays(1), now.plusDays(31));
        assertThrows(SubscriptionExpiredException.class, () -> shopAccessValidator.getValidShopForOwner(pendingShop.getOwner().getId()));
        assertThrows(SubscriptionExpiredException.class, () -> shopAccessValidator.validateCatalogAccess(pendingShop.getOwner().getId()));
    }

    @Test
    @DisplayName("M4.4: GET /api/owner/subscriptions/queued returns tenant-isolated ordered PENDING plans without mixing into /current")
    void queuedEndpointEnforcesTenantIsolationAndChronologicalOrder() throws Exception {
        Shop shopA = createShopWithOwner("QA", ShopStatus.ACTIVE);
        Shop shopB = createShopWithOwner("QB", ShopStatus.ACTIVE);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        String tokenA = ownerJwt(shopA.getOwner());
        String tokenB = ownerJwt(shopB.getOwner());

        // Empty list when no queued plan exists
        mockMvc.perform(get("/api/owner/subscriptions/queued")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // Active + two queued plans for Shop A (inserted out of chronological order to verify ORDER BY startDate ASC)
        Subscription activeA = createSubscription(shopA, monthlyPlan, SubscriptionStatus.ACTIVE, now.minusDays(10), now.plusDays(20));
        createSubscription(shopA, monthlyPlan, SubscriptionStatus.PENDING, now.plusDays(385), now.plusDays(415));
        createSubscription(shopA, yearlyPlan, SubscriptionStatus.PENDING, now.plusDays(20), now.plusDays(385));

        mockMvc.perform(get("/api/owner/subscriptions/queued")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].planName").value(yearlyPlan.getName()))
                .andExpect(jsonPath("$[0].status").value("PENDING"))
                .andExpect(jsonPath("$[1].planName").value(monthlyPlan.getName()))
                .andExpect(jsonPath("$[1].status").value("PENDING"));

        // /current must return only the ACTIVE subscription
        mockMvc.perform(get("/api/owner/subscriptions/current")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(activeA.getId()))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // Tenant isolation: Shop B must see empty list
        mockMvc.perform(get("/api/owner/subscriptions/queued")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @DisplayName("M4.2: Subscription webhook security, idempotency, FAILED protection, and tenant/amount checks")
    void subscriptionWebhookHardening() throws Exception {
        Shop shopA = createShopWithOwner("WH-A", ShopStatus.EXPIRED);
        Shop shopB = createShopWithOwner("WH-B", ShopStatus.EXPIRED);
        String orderId = "order_wh_" + UUID.randomUUID();
        Payment payment = createPendingPayment(shopA, monthlyPlan, orderId);

        String secret = razorpayService.getActiveWebhookSecret();
        if (secret == null || secret.isBlank()) {
            secret = razorpayService.getWebhookSecret();
        }
        assertNotNull(secret);

        String validBody = """
                {
                  "event": "payment.captured",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "pay_wh_1",
                        "order_id": "%s",
                        "amount": 35000,
                        "currency": "INR",
                        "notes": {
                          "subscription_shop_id": "%d",
                          "plan_id": "%d"
                        }
                      }
                    }
                  }
                }
                """.formatted(orderId, shopA.getId(), monthlyPlan.getId());
        String sig = razorpayService.calculateHmacSha256(validBody, secret);

        // 1. Invalid signature rejected
        mockMvc.perform(post("/api/webhooks/razorpay")
                        .header("X-Razorpay-Signature", "bad_sig")
                        .header("X-Razorpay-Event-Id", "evt_bad_" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isBadRequest());

        // 2. Tenant mismatch rejected
        String wrongTenantBody = validBody.replace(
                "\"subscription_shop_id\": \"" + shopA.getId() + "\"",
                "\"subscription_shop_id\": \"" + shopB.getId() + "\"");
        mockMvc.perform(post("/api/webhooks/razorpay")
                        .header("X-Razorpay-Signature", razorpayService.calculateHmacSha256(wrongTenantBody, secret))
                        .header("X-Razorpay-Event-Id", "evt_tenant_" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wrongTenantBody))
                .andExpect(status().isBadRequest());

        // 3. Amount mismatch rejected
        String wrongAmountBody = validBody.replace("\"amount\": 35000", "\"amount\": 100");
        mockMvc.perform(post("/api/webhooks/razorpay")
                        .header("X-Razorpay-Signature", razorpayService.calculateHmacSha256(wrongAmountBody, secret))
                        .header("X-Razorpay-Event-Id", "evt_amt_" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wrongAmountBody))
                .andExpect(status().isBadRequest());

        // 4. Currency mismatch rejected
        String wrongCurrBody = validBody.replace("\"currency\": \"INR\"", "\"currency\": \"USD\"");
        mockMvc.perform(post("/api/webhooks/razorpay")
                        .header("X-Razorpay-Signature", razorpayService.calculateHmacSha256(wrongCurrBody, secret))
                        .header("X-Razorpay-Event-Id", "evt_curr_" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wrongCurrBody))
                .andExpect(status().isBadRequest());

        // 5. Valid webhook activates subscription
        String eventId = "evt_ok_" + UUID.randomUUID();
        mockMvc.perform(post("/api/webhooks/razorpay")
                        .header("X-Razorpay-Signature", sig)
                        .header("X-Razorpay-Event-Id", eventId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isOk());

        assertEquals("COMPLETED", paymentRepository.findById(payment.getId()).orElseThrow().getStatus());
        assertEquals(ShopStatus.ACTIVE, shopRepository.findById(shopA.getId()).orElseThrow().getStatus());

        // 6. Duplicate webhook event idempotency (same eventId)
        mockMvc.perform(post("/api/webhooks/razorpay")
                        .header("X-Razorpay-Signature", sig)
                        .header("X-Razorpay-Event-Id", eventId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isOk());
        assertEquals(1, subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(shopA.getId(), SubscriptionStatus.ACTIVE).size());

        // 7. COMPLETED payment cannot be processed twice even with a new eventId
        LocalDateTime expiryAfterFirst = subscriptionRepository
                .findFirstByShopIdAndStatusOrderByCreatedAtDesc(shopA.getId(), SubscriptionStatus.ACTIVE)
                .orElseThrow().getExpiryDate();
        mockMvc.perform(post("/api/webhooks/razorpay")
                        .header("X-Razorpay-Signature", sig)
                        .header("X-Razorpay-Event-Id", "evt_dup_pay_" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isOk());
        assertEquals(expiryAfterFirst, subscriptionRepository
                .findFirstByShopIdAndStatusOrderByCreatedAtDesc(shopA.getId(), SubscriptionStatus.ACTIVE)
                .orElseThrow().getExpiryDate());

        // 8. FAILED payment cannot be overwritten by webhook
        String failedOrderId = "order_fail_" + UUID.randomUUID();
        Payment failedPayment = createPendingPayment(shopB, monthlyPlan, failedOrderId);
        failedPayment.setStatus("FAILED");
        paymentRepository.save(failedPayment);
        String failedBody = """
                {
                  "event": "payment.captured",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "pay_fail_1",
                        "order_id": "%s",
                        "amount": 35000,
                        "currency": "INR",
                        "notes": {
                          "subscription_shop_id": "%d",
                          "plan_id": "%d"
                        }
                      }
                    }
                  }
                }
                """.formatted(failedOrderId, shopB.getId(), monthlyPlan.getId());
        mockMvc.perform(post("/api/webhooks/razorpay")
                        .header("X-Razorpay-Signature", razorpayService.calculateHmacSha256(failedBody, secret))
                        .header("X-Razorpay-Event-Id", "evt_fail_" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(failedBody))
                .andExpect(status().isBadRequest());
        assertEquals("FAILED", paymentRepository.findById(failedPayment.getId()).orElseThrow().getStatus());
    }

    @Test
    @DisplayName("M4.2 Concurrency: Concurrent renewals, duplicate activation, and cancel+renewal never create duplicate ACTIVE rows")
    void concurrencyPreventsDuplicateActiveAndLostExtensions() throws Exception {
        // 1. Concurrent renewal attempts (2 distinct payments for same shop)
        Shop shop = createShopWithOwner("CONC-REN", ShopStatus.ACTIVE);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        LocalDateTime initialExpiry = now.plusDays(10);
        createSubscription(shop, monthlyPlan, SubscriptionStatus.ACTIVE, now.minusDays(20), initialExpiry);

        Payment p1 = createPendingPayment(shop, monthlyPlan, "order_c1_" + UUID.randomUUID());
        Payment p2 = createPendingPayment(shop, monthlyPlan, "order_c2_" + UUID.randomUUID());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            Callable<Payment> task1 = () -> {
                ready.countDown();
                go.await();
                return subscriptionService.processSuccessfulPayment(shop.getOwner().getId(), monthlyPlan, p1.getProviderOrderId(), "pay_c1_" + UUID.randomUUID(), p1);
            };
            Callable<Payment> task2 = () -> {
                ready.countDown();
                go.await();
                return subscriptionService.processSuccessfulPayment(shop.getOwner().getId(), monthlyPlan, p2.getProviderOrderId(), "pay_c2_" + UUID.randomUUID(), p2);
            };
            Future<Payment> f1 = pool.submit(task1);
            Future<Payment> f2 = pool.submit(task2);
            ready.await();
            go.countDown();
            f1.get();
            f2.get();

            List<Subscription> active = subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(shop.getId(), SubscriptionStatus.ACTIVE);
            assertEquals(1, active.size(), "Concurrent renewals must never create duplicate ACTIVE rows");
            assertEquals(initialExpiry.plusDays(60), active.get(0).getExpiryDate(), "Both 30-day extensions must be preserved under Shop lock");

            // 2. Duplicate activation prevention on the SAME payment
            Shop dupShop = createShopWithOwner("CONC-DUP", ShopStatus.EXPIRED);
            Payment samePay = createPendingPayment(dupShop, monthlyPlan, "order_dup_" + UUID.randomUUID());
            String payId = "pay_dup_" + UUID.randomUUID();
            CountDownLatch ready2 = new CountDownLatch(2);
            CountDownLatch go2 = new CountDownLatch(1);
            Future<Payment> d1 = pool.submit(() -> {
                ready2.countDown();
                go2.await();
                return subscriptionService.processSuccessfulPayment(dupShop.getOwner().getId(), monthlyPlan, samePay.getProviderOrderId(), payId, samePay);
            });
            Future<Payment> d2 = pool.submit(() -> {
                ready2.countDown();
                go2.await();
                return subscriptionService.processSuccessfulPayment(dupShop.getOwner().getId(), monthlyPlan, samePay.getProviderOrderId(), payId, samePay);
            });
            ready2.await();
            go2.countDown();
            d1.get();
            d2.get();
            assertEquals(1, subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(dupShop.getId(), SubscriptionStatus.ACTIVE).size());

            // 3. Concurrent cancellation and renewal
            Shop crShop = createShopWithOwner("CONC-CR", ShopStatus.ACTIVE);
            LocalDateTime crExpiry = now.plusDays(15);
            createSubscription(crShop, monthlyPlan, SubscriptionStatus.ACTIVE, now.minusDays(15), crExpiry);
            Payment crPay = createPendingPayment(crShop, monthlyPlan, "order_cr_" + UUID.randomUUID());
            CountDownLatch ready3 = new CountDownLatch(2);
            CountDownLatch go3 = new CountDownLatch(1);
            Future<?> cf = pool.submit(() -> {
                ready3.countDown();
                go3.await();
                return subscriptionService.cancelSubscription(crShop.getOwner().getId(), "Concurrent cancel");
            });
            Future<?> rf = pool.submit(() -> {
                ready3.countDown();
                go3.await();
                return subscriptionService.processSuccessfulPayment(crShop.getOwner().getId(), monthlyPlan, crPay.getProviderOrderId(), "pay_cr_" + UUID.randomUUID(), crPay);
            });
            ready3.await();
            go3.countDown();
            cf.get();
            rf.get();

            List<Subscription> crActive = subscriptionRepository.findByShopIdAndStatusOrderByExpiryDateDesc(crShop.getId(), SubscriptionStatus.ACTIVE);
            assertEquals(1, crActive.size());
            assertEquals(crExpiry.plusDays(30), crActive.get(0).getExpiryDate());
        } finally {
            pool.shutdownNow();
        }
    }
}
