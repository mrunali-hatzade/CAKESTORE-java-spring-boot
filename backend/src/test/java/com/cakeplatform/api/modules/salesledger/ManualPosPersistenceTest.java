package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.modules.user.UserStatus;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "app.demo-data.enabled=false")
@ActiveProfiles("test")
@Transactional
class ManualPosPersistenceTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ShopRepository shopRepository;

    @Autowired
    private SalesEntryRepository salesEntryRepository;

    @Autowired
    private SalesEntryItemRepository salesEntryItemRepository;

    @Autowired
    private SalesEntryCollectionRepository salesEntryCollectionRepository;

    @Autowired
    private EntityManager entityManager;

    private User createOwner(String prefix) {
        String uniq = UUID.randomUUID().toString().substring(0, 8);
        User u = new User();
        u.setEmail(prefix + "." + uniq + "@cakestore.test");
        u.setFullName(prefix + " Owner");
        u.setPasswordHash("hashed");
        u.setRole(UserRole.SHOP_OWNER);
        u.setStatus(UserStatus.ACTIVE);
        return userRepository.save(u);
    }

    private Shop createShop(User owner, String name) {
        Shop s = new Shop();
        s.setOwner(owner);
        s.setBusinessName(name);
        s.setStatus(ShopStatus.ACTIVE);
        return shopRepository.save(s);
    }

    @Test
    @DisplayName("M2.1: Persists QUICK_TOTAL sale without items and split CASH+UPI collections")
    void persistsQuickTotalAndSplitCollections() {
        User owner = createOwner("m21quick");
        Shop shop = createShop(owner, "M2.1 Quick Bakery");

        SalesEntry entry = new SalesEntry();
        entry.setShop(shop);
        entry.setSourceChannel("WALK_IN");
        entry.setEntryMode("QUICK_TOTAL");
        entry.setCustomerName("Walk-in Guest");
        entry.setCustomerPhone("9876543210");
        entry.setGrossAmount(new BigDecimal("800.00"));
        entry.setNetRevenue(new BigDecimal("800.00"));
        entry.setCollectedAmount(new BigDecimal("800.00"));
        entry.setExpectedSettlementAmount(BigDecimal.ZERO);
        entry.setActualSettlementAmount(BigDecimal.ZERO);
        entry.setIdempotencyKey("POS-QUICK-1");
        entry.setCreatedByUser(owner);
        entry = salesEntryRepository.save(entry);

        SalesEntryCollection cash = new SalesEntryCollection();
        cash.setShop(shop);
        cash.setSalesEntry(entry);
        cash.setPaymentMethod("CASH");
        cash.setCollectionSource("BAKERY_DIRECT");
        cash.setAmount(new BigDecimal("500.00"));
        cash.setRecordedByUser(owner);
        cash.setIdempotencyKey("COL-CASH-1");
        salesEntryCollectionRepository.save(cash);

        SalesEntryCollection upi = new SalesEntryCollection();
        upi.setShop(shop);
        upi.setSalesEntry(entry);
        upi.setPaymentMethod("UPI");
        upi.setCollectionSource("BAKERY_DIRECT");
        upi.setAmount(new BigDecimal("300.00"));
        upi.setPaymentReference("UPI-REF-123");
        upi.setRecordedByUser(owner);
        upi.setIdempotencyKey("COL-UPI-1");
        salesEntryCollectionRepository.save(upi);

        entityManager.flush();
        entityManager.clear();

        List<SalesEntryItem> items = salesEntryItemRepository.findBySalesEntryIdAndShopIdOrderByIdAsc(entry.getId(), shop.getId());
        assertThat(items).isEmpty();

        List<SalesEntryCollection> collections = salesEntryCollectionRepository
                .findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(entry.getId(), shop.getId());
        assertThat(collections).hasSize(2);
        assertThat(collections).extracting(SalesEntryCollection::getPaymentMethod).containsExactly("CASH", "UPI");
    }

    @Test
    @DisplayName("M2.1: Persists ITEM_WISE historical snapshots and enforces collection idempotency")
    void persistsItemSnapshotsAndEnforcesCollectionIdempotency() {
        User owner = createOwner("m21item");
        Shop shop = createShop(owner, "M2.1 Item Bakery");

        SalesEntry entry = new SalesEntry();
        entry.setShop(shop);
        entry.setSourceChannel("WALK_IN");
        entry.setEntryMode("ITEM_WISE");
        entry.setGrossAmount(new BigDecimal("650.00"));
        entry.setNetRevenue(new BigDecimal("650.00"));
        entry.setCollectedAmount(new BigDecimal("650.00"));
        entry.setIdempotencyKey("POS-ITEM-1");
        entry = salesEntryRepository.save(entry);

        SalesEntryItem item = new SalesEntryItem();
        item.setSalesEntry(entry);
        item.setShop(shop);
        item.setProductId(999999L); // Historical reference; does not require live catalogue row
        item.setProductNameSnapshot("Belgian Chocolate Truffle");
        item.setVariantNameSnapshot("1 Kg");
        item.setAddonsSnapshot("[{\"name\":\"Gold Topper\",\"price\":50.00}]");
        item.setQuantity(1);
        item.setUnitPrice(new BigDecimal("600.00"));
        item.setDiscountAmount(BigDecimal.ZERO);
        item.setLineTotal(new BigDecimal("650.00"));
        salesEntryItemRepository.save(item);

        SalesEntryCollection c1 = new SalesEntryCollection();
        c1.setShop(shop);
        c1.setSalesEntry(entry);
        c1.setPaymentMethod("CARD");
        c1.setCollectionSource("BAKERY_DIRECT");
        c1.setAmount(new BigDecimal("650.00"));
        c1.setIdempotencyKey("DUP-COL-KEY");
        salesEntryCollectionRepository.saveAndFlush(c1);

        SalesEntryCollection c2 = new SalesEntryCollection();
        c2.setShop(shop);
        c2.setSalesEntry(entry);
        c2.setPaymentMethod("CARD");
        c2.setCollectionSource("BAKERY_DIRECT");
        c2.setAmount(new BigDecimal("650.00"));
        c2.setIdempotencyKey("DUP-COL-KEY");

        assertThatThrownBy(() -> salesEntryCollectionRepository.saveAndFlush(c2))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
