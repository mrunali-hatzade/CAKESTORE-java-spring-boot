package com.cakeplatform.api.config.e2e;

import com.cakeplatform.api.config.E2eDatabaseGuard;
import com.cakeplatform.api.modules.product.Product;
import com.cakeplatform.api.modules.product.ProductAddon;
import com.cakeplatform.api.modules.product.ProductRepository;
import com.cakeplatform.api.modules.product.ProductVariant;
import com.cakeplatform.api.modules.shop.BusinessType;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopDeliveryConfig;
import com.cakeplatform.api.modules.shop.ShopDeliveryConfigRepository;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.shop.VerificationStatus;
import com.cakeplatform.api.modules.subscription.Subscription;
import com.cakeplatform.api.modules.subscription.SubscriptionPlan;
import com.cakeplatform.api.modules.subscription.SubscriptionPlanRepository;
import com.cakeplatform.api.modules.subscription.SubscriptionRepository;
import com.cakeplatform.api.modules.subscription.SubscriptionStatus;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.modules.user.UserStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Provisions deterministic synthetic ADMIN, SHOP_OWNER, bakery, subscription,
 * and catalog records strictly inside the isolated cake_platform_e2e database.
 */
@Service
@Profile("e2e")
@RequiredArgsConstructor
@Slf4j
public class E2eAccountProvisioner {

    private static final String E2E_PLAN_NAME = "E2E Synthetic Plan";

    private final Environment environment;
    private final DataSource dataSource;
    private final UserRepository userRepository;
    private final ShopRepository shopRepository;
    private final ShopDeliveryConfigRepository deliveryConfigRepository;
    private final SubscriptionPlanRepository subscriptionPlanRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final ProductRepository productRepository;
    private final PasswordEncoder passwordEncoder;

    @Value("${e2e.accounts.admin-email:e2e-admin@e2e.cakestore.test}")
    private String adminEmail;

    @Value("${e2e.accounts.admin-password:E2eAdminPass!2026}")
    private String adminPassword;

    @Value("${e2e.accounts.owner-email:e2e-owner@e2e.cakestore.test}")
    private String ownerEmail;

    @Value("${e2e.accounts.owner-password:E2eOwnerPass!2026}")
    private String ownerPassword;

    @Value("${e2e.accounts.owner-mobile:9990000001}")
    private String ownerMobile;

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void provisionOnReady() {
        ensureSyntheticAccounts();
    }

    @Transactional
    public Map<String, Object> ensureSyntheticAccounts() {
        E2eDatabaseGuard.verifyIsolatedE2eDatabase(environment, dataSource);

        User admin = ensureUser(adminEmail, adminPassword, UserRole.ADMIN, "E2E Platform Admin", "9990000000");
        User owner = ensureUser(ownerEmail, ownerPassword, UserRole.SHOP_OWNER, "E2E Bakery Owner", ownerMobile);
        User owner2 = ensureUser(
                "e2e-owner2@e2e.cakestore.test",
                ownerPassword,
                UserRole.SHOP_OWNER,
                "E2E Second Bakery Owner",
                "9990000002"
        );

        SubscriptionPlan syntheticPlan = ensureSyntheticPlan();
        Shop primaryShop = ensureShop(owner, "E2E Artisan Bakery", ownerEmail, ownerMobile, syntheticPlan);
        Shop secondaryShop = ensureShop(
                owner2,
                "E2E Second Bakery",
                "e2e-owner2@e2e.cakestore.test",
                "9990000002",
                syntheticPlan
        );

        Product truffle = ensureTruffleWithVariantsAndAddon(primaryShop);
        Product soldOut = ensureSimpleProduct(
                primaryShop,
                "E2E Sold Out Red Velvet",
                "Currently sold out synthetic cake for availability checks",
                BigDecimal.valueOf(700),
                false,
                false
        );
        Product secondaryProduct = ensureSimpleProduct(
                secondaryShop,
                "E2E Mango Mousse Cake",
                "Synthetic second-bakery cake for single-shop cart conflict checks",
                BigDecimal.valueOf(480),
                true,
                true
        );

        log.info("[E2E_PROVISIONER] Verified synthetic E2E accounts & catalog (adminId={}, ownerId={}, shopId={}, secondShopId={}).",
                admin.getId(), owner.getId(), primaryShop.getId(), secondaryShop.getId());

        return Map.of(
                "adminEmail", admin.getEmail(),
                "ownerEmail", owner.getEmail(),
                "shopId", primaryShop.getId(),
                "shopName", primaryShop.getBusinessName(),
                "secondShopId", secondaryShop.getId(),
                "secondShopName", secondaryShop.getBusinessName(),
                "truffleProductId", truffle.getId(),
                "soldOutProductId", soldOut.getId(),
                "secondShopProductId", secondaryProduct.getId()
        );
    }

    private SubscriptionPlan ensureSyntheticPlan() {
        return subscriptionPlanRepository.findAll().stream()
                .filter(p -> E2E_PLAN_NAME.equals(p.getName()))
                .findFirst()
                .orElseGet(() -> {
                    SubscriptionPlan plan = new SubscriptionPlan();
                    plan.setName(E2E_PLAN_NAME);
                    plan.setDescription("Synthetic plan for E2E isolation only");
                    plan.setBillingCycle("monthly");
                    plan.setPrice(BigDecimal.valueOf(999));
                    plan.setCurrency("INR");
                    plan.setDurationDays(365);
                    plan.setFeatures("E2E Synthetic Access");
                    plan.setIsActive(true);
                    plan.setDisplayOrder(999);
                    return subscriptionPlanRepository.save(plan);
                });
    }

    private Shop ensureShop(User owner, String businessName, String email, String phone, SubscriptionPlan plan) {
        Shop shop = shopRepository.findByOwnerId(owner.getId()).stream().findFirst().orElse(null);
        if (shop == null) {
            shop = new Shop();
            shop.setOwner(owner);
            shop.setBusinessName(businessName);
            shop.setDescription("Synthetic bakery for Playwright E2E validation");
            shop.setEmail(email);
            shop.setPhone(phone);
            shop.setAddress("100 E2E Test Lane");
            shop.setAddressLine1("100 E2E Test Lane");
            shop.setCity("Bengaluru");
            shop.setState("Karnataka");
            shop.setPincode("560001");
            shop.setBusinessType(BusinessType.HOME_BAKERY);
            shop.setStatus(ShopStatus.ACTIVE);
            shop.setVerificationStatus(VerificationStatus.VERIFIED);
            shop.setIsOwnerEnabled(true);
            shop.setIsMarketplaceRestricted(false);
            shop = shopRepository.save(shop);
        }

        if (deliveryConfigRepository.findByShopId(shop.getId()).isEmpty()) {
            ShopDeliveryConfig config = ShopDeliveryConfig.builder()
                    .shop(shop)
                    .deliveryEnabled(true)
                    .deliveryChargeType("FIXED")
                    .fixedChargeAmount(BigDecimal.valueOf(50))
                    .build();
            deliveryConfigRepository.save(config);
        }

        if (subscriptionRepository.findFirstByShopIdAndStatusOrderByCreatedAtDesc(shop.getId(), SubscriptionStatus.ACTIVE).isEmpty()) {
            Subscription sub = new Subscription();
            sub.setShop(shop);
            sub.setPlan(plan);
            sub.setStatus(SubscriptionStatus.ACTIVE);
            sub.setAmount(plan.getPrice());
            sub.setStartDate(LocalDateTime.now().minusDays(1));
            sub.setExpiryDate(LocalDateTime.now().plusDays(30));
            sub.setAutoRenew(false);
            subscriptionRepository.save(sub);
        }

        return shop;
    }

    private Product ensureTruffleWithVariantsAndAddon(Shop shop) {
        List<Product> existing = productRepository.findByShopId(shop.getId());
        for (Product p : existing) {
            if ("E2E Belgian Truffle Cake".equals(p.getName())) {
                return p;
            }
        }

        Product product = new Product();
        product.setShop(shop);
        product.setName("E2E Belgian Truffle Cake");
        product.setDescription("Rich dark chocolate ganache sponge for E2E testing");
        product.setPrice(BigDecimal.valueOf(550));
        product.setIsEggless(true);
        product.setAvailability(true);
        product.setStatus("ACTIVE");

        ProductVariant small = new ProductVariant();
        small.setProduct(product);
        small.setName("500g");
        small.setPrice(BigDecimal.valueOf(550));
        small.setVariantType("WEIGHT");
        small.setDisplayOrder(0);
        small.setIsAvailable(true);

        ProductVariant large = new ProductVariant();
        large.setProduct(product);
        large.setName("1 kg");
        large.setPrice(BigDecimal.valueOf(950));
        large.setVariantType("WEIGHT");
        large.setDisplayOrder(1);
        large.setIsAvailable(true);

        ProductAddon topper = new ProductAddon();
        topper.setProduct(product);
        topper.setName("Gold Birthday Topper");
        topper.setPrice(BigDecimal.valueOf(99));
        topper.setIsAvailable(true);

        product.getVariants().add(small);
        product.getVariants().add(large);
        product.getAddons().add(topper);
        return productRepository.save(product);
    }

    private Product ensureSimpleProduct(
            Shop shop,
            String name,
            String description,
            BigDecimal price,
            boolean isEggless,
            boolean available
    ) {
        List<Product> existing = productRepository.findByShopId(shop.getId());
        for (Product p : existing) {
            if (name.equals(p.getName())) {
                return p;
            }
        }
        Product product = new Product();
        product.setShop(shop);
        product.setName(name);
        product.setDescription(description);
        product.setPrice(price);
        product.setIsEggless(isEggless);
        product.setAvailability(available);
        product.setStatus("ACTIVE");
        return productRepository.save(product);
    }

    private User ensureUser(String email, String rawPassword, UserRole role, String fullName, String mobile) {
        User existing = userRepository.findByEmail(email).orElse(null);
        if (existing != null) {
            return existing;
        }
        User user = new User();
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        user.setRole(role);
        user.setFullName(fullName);
        user.setMobile(mobile);
        user.setStatus(UserStatus.ACTIVE);
        user.setDeleted(false);
        return userRepository.save(user);
    }
}
