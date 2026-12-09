package com.cakeplatform.api.config.e2e;

import com.cakeplatform.api.config.E2eDatabaseGuard;
import com.cakeplatform.api.modules.product.Product;
import com.cakeplatform.api.modules.product.ProductAddon;
import com.cakeplatform.api.modules.product.ProductRepository;
import com.cakeplatform.api.modules.product.ProductVariant;
import com.cakeplatform.api.modules.shop.BusinessDocument;
import com.cakeplatform.api.modules.shop.BusinessDocumentRepository;
import com.cakeplatform.api.modules.shop.BusinessType;
import com.cakeplatform.api.modules.shop.DocumentType;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopDeliveryConfig;
import com.cakeplatform.api.modules.shop.ShopDeliveryConfigRepository;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.shop.VerificationStatus;
import jakarta.persistence.EntityManager;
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
    private final BusinessDocumentRepository businessDocumentRepository;
    private final EntityManager entityManager;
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
        User expiredOwner = ensureUser(
                "e2e-expired-owner@e2e.cakestore.test",
                ownerPassword,
                UserRole.SHOP_OWNER,
                "E2E Expired Bakery Owner",
                "9990000003"
        );
        User pendingKycOwner = ensureUser(
                "e2e-pending-kyc-owner@e2e.cakestore.test",
                ownerPassword,
                UserRole.SHOP_OWNER,
                "E2E Pending KYC Owner",
                "9990000004"
        );
        User lifecycleOwner = ensureUser(
                "e2e-lifecycle-owner@e2e.cakestore.test",
                ownerPassword,
                UserRole.SHOP_OWNER,
                "E2E Lifecycle Owner",
                "9990000005"
        );
        User deletedOwner = ensureUser(
                "e2e-deleted-owner@e2e.cakestore.test",
                ownerPassword,
                UserRole.SHOP_OWNER,
                "E2E Deleted Owner",
                "9990000006"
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
        Shop expiredShop = ensureExpiredShop(
                expiredOwner,
                "E2E Expired Bakery",
                "e2e-expired-owner@e2e.cakestore.test",
                "9990000003",
                syntheticPlan
        );
        Shop pendingKycShop = ensurePendingKycShop(
                pendingKycOwner,
                "E2E Pending KYC Bakery",
                "e2e-pending-kyc-owner@e2e.cakestore.test",
                "9990000004",
                syntheticPlan
        );
        Shop lifecycleShop = ensureShop(
                lifecycleOwner,
                "E2E Lifecycle Bakery",
                "e2e-lifecycle-owner@e2e.cakestore.test",
                "9990000005",
                syntheticPlan
        );
        lifecycleShop.setStatus(ShopStatus.ACTIVE);
        lifecycleShop.setVerificationStatus(VerificationStatus.VERIFIED);
        lifecycleShop.setInactiveReason(null);
        lifecycleShop = shopRepository.save(lifecycleShop);
        Long deletedShopId = ensureDeletedShopId(
                deletedOwner,
                "E2E Deleted Bakery",
                "e2e-deleted-owner@e2e.cakestore.test",
                "9990000006"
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

        log.info("[E2E_PROVISIONER] Verified synthetic E2E accounts & catalog (adminId={}, ownerId={}, shopId={}, secondShopId={}, expiredShopId={}, pendingKycShopId={}, lifecycleShopId={}, deletedShopId={}).",
                admin.getId(), owner.getId(), primaryShop.getId(), secondaryShop.getId(), expiredShop.getId(), pendingKycShop.getId(), lifecycleShop.getId(), deletedShopId);

        return Map.ofEntries(
                Map.entry("adminEmail", admin.getEmail()),
                Map.entry("ownerEmail", owner.getEmail()),
                Map.entry("owner2Email", owner2.getEmail()),
                Map.entry("expiredOwnerEmail", expiredOwner.getEmail()),
                Map.entry("shopId", primaryShop.getId()),
                Map.entry("shopName", primaryShop.getBusinessName()),
                Map.entry("secondShopId", secondaryShop.getId()),
                Map.entry("secondShopName", secondaryShop.getBusinessName()),
                Map.entry("expiredShopId", expiredShop.getId()),
                Map.entry("pendingKycShopId", pendingKycShop.getId()),
                Map.entry("pendingKycShopName", pendingKycShop.getBusinessName()),
                Map.entry("lifecycleShopId", lifecycleShop.getId()),
                Map.entry("lifecycleShopName", lifecycleShop.getBusinessName()),
                Map.entry("deletedShopId", deletedShopId),
                Map.entry("syntheticPlanId", syntheticPlan.getId()),
                Map.entry("syntheticPlanName", syntheticPlan.getName()),
                Map.entry("truffleProductId", truffle.getId()),
                Map.entry("soldOutProductId", soldOut.getId()),
                Map.entry("secondShopProductId", secondaryProduct.getId())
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

    private Shop ensurePendingKycShop(User owner, String businessName, String email, String phone, SubscriptionPlan plan) {
        Shop shop = shopRepository.findByOwnerId(owner.getId()).stream().findFirst().orElse(null);
        if (shop == null) {
            shop = new Shop();
            shop.setOwner(owner);
            shop.setBusinessName(businessName);
            shop.setDescription("Synthetic pending KYC bakery for Playwright E2E admin verification checks");
            shop.setEmail(email);
            shop.setPhone(phone);
            shop.setAddress("300 E2E KYC Lane");
            shop.setAddressLine1("300 E2E KYC Lane");
            shop.setCity("Bengaluru");
            shop.setState("Karnataka");
            shop.setPincode("560001");
            shop.setFssaiRegistration("11223344556677");
            shop.setBusinessType(BusinessType.HOME_BAKERY);
            shop.setIsOwnerEnabled(true);
            shop.setIsMarketplaceRestricted(false);
        }
        shop.setStatus(ShopStatus.PENDING);
        shop.setVerificationStatus(VerificationStatus.PROCESSING);
        shop.setInactiveReason(null);
        shop = shopRepository.save(shop);

        List<BusinessDocument> docs = businessDocumentRepository.findByShopId(shop.getId());
        if (docs.isEmpty()) {
            BusinessDocument doc = new BusinessDocument();
            doc.setShop(shop);
            doc.setDocumentType(DocumentType.FSSAI_CERTIFICATE);
            doc.setFileUrl("/uploads/documents/e2e-synthetic-fssai.pdf");
            doc.setStatus(VerificationStatus.PROCESSING);
            businessDocumentRepository.save(doc);
        } else {
            for (BusinessDocument doc : docs) {
                doc.setStatus(VerificationStatus.PROCESSING);
                businessDocumentRepository.save(doc);
            }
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

    private Long ensureDeletedShopId(User owner, String businessName, String email, String phone) {
        @SuppressWarnings("unchecked")
        List<Number> existingIds = entityManager
                .createNativeQuery("SELECT id FROM shops WHERE owner_id = :ownerId ORDER BY id ASC LIMIT 1")
                .setParameter("ownerId", owner.getId())
                .getResultList();
        if (!existingIds.isEmpty()) {
            return existingIds.get(0).longValue();
        }
        Shop shop = new Shop();
        shop.setOwner(owner);
        shop.setBusinessName(businessName);
        shop.setDescription("Synthetic soft-deleted bakery for read-only inspection E2E checks");
        shop.setEmail(email);
        shop.setPhone(phone);
        shop.setAddress("400 E2E Deleted Lane");
        shop.setAddressLine1("400 E2E Deleted Lane");
        shop.setCity("Bengaluru");
        shop.setState("Karnataka");
        shop.setPincode("560001");
        shop.setBusinessType(BusinessType.HOME_BAKERY);
        shop.setStatus(ShopStatus.INACTIVE);
        shop.setVerificationStatus(VerificationStatus.VERIFIED);
        shop.setIsOwnerEnabled(false);
        shop.setIsMarketplaceRestricted(false);
        shop.setDeleted(true);
        shop = shopRepository.save(shop);
        return shop.getId();
    }

    private Shop ensureExpiredShop(User owner, String businessName, String email, String phone, SubscriptionPlan plan) {
        Shop shop = shopRepository.findByOwnerId(owner.getId()).stream().findFirst().orElse(null);
        if (shop == null) {
            shop = new Shop();
            shop.setOwner(owner);
            shop.setBusinessName(businessName);
            shop.setDescription("Synthetic expired bakery for Playwright E2E subscription enforcement checks");
            shop.setEmail(email);
            shop.setPhone(phone);
            shop.setAddress("200 E2E Expired Lane");
            shop.setAddressLine1("200 E2E Expired Lane");
            shop.setCity("Bengaluru");
            shop.setState("Karnataka");
            shop.setPincode("560001");
            shop.setBusinessType(BusinessType.HOME_BAKERY);
            shop.setStatus(ShopStatus.EXPIRED);
            shop.setVerificationStatus(VerificationStatus.VERIFIED);
            shop.setIsOwnerEnabled(true);
            shop.setIsMarketplaceRestricted(false);
            shop = shopRepository.save(shop);
        }

        if (subscriptionRepository.findFirstByShopIdOrderByCreatedAtDesc(shop.getId()).isEmpty()) {
            Subscription sub = new Subscription();
            sub.setShop(shop);
            sub.setPlan(plan);
            sub.setStatus(SubscriptionStatus.EXPIRED);
            sub.setAmount(plan.getPrice());
            sub.setStartDate(LocalDateTime.now().minusDays(40));
            sub.setExpiryDate(LocalDateTime.now().minusDays(5));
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
