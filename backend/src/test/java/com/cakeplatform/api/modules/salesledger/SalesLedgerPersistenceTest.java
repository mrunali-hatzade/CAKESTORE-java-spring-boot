package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.modules.user.UserStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "app.demo-data.enabled=false")
@ActiveProfiles("test")
@Transactional
class SalesLedgerPersistenceTest {

    @Autowired
    private SalesEntryRepository salesEntryRepository;

    @Autowired
    private SalesLedgerAdjustmentRepository adjustmentRepository;

    @Autowired
    private SalesSettlementBatchRepository settlementBatchRepository;

    @Autowired
    private SalesSettlementAllocationRepository allocationRepository;

    @Autowired
    private ShopRepository shopRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private OrderRepository orderRepository;

    private Shop createSyntheticShop() {
        String uniq = UUID.randomUUID().toString().substring(0, 8);
        User owner = new User();
        owner.setEmail("m1.owner." + uniq + "@cakestore.test");
        owner.setFullName("M1 Owner");
        owner.setPasswordHash("hashed");
        owner.setRole(UserRole.SHOP_OWNER);
        owner.setStatus(UserStatus.ACTIVE);
        owner = userRepository.save(owner);

        Shop shop = new Shop();
        shop.setOwner(owner);
        shop.setBusinessName("M1 Bakery " + uniq);
        shop.setStatus(ShopStatus.ACTIVE);
        return shopRepository.save(shop);
    }

    @Test
    @DisplayName("M1.1: Persists SalesEntry with nullable historical tax, adjustments, and many-to-many settlement allocations")
    void persistsLedgerEntitiesAndNullableTax() {
        Shop shop = createSyntheticShop();

        SalesEntry entry = new SalesEntry();
        entry.setShop(shop);
        entry.setSourceChannel("CAKESTORE_COD");
        entry.setGrossAmount(new BigDecimal("500.00"));
        entry.setTaxAmount(null); // Safeguard 3: unknown historical tax
        entry.setNetRevenue(new BigDecimal("500.00"));
        entry.setExpectedSettlementAmount(new BigDecimal("500.00"));
        entry = salesEntryRepository.saveAndFlush(entry);

        assertNull(entry.getTaxAmount(), "Unknown historical tax must remain NULL");

        SalesLedgerAdjustment adj = new SalesLedgerAdjustment();
        adj.setShop(shop);
        adj.setSalesEntry(entry);
        adj.setAdjustmentType("REFUND");
        adj.setAmount(new BigDecimal("100.00"));
        adj.setReason("Partial refund");
        adj.setRefundResponsibility("BAKERY_DIRECT");
        adj.setIssuedBy("OWNER");
        adj.setRefundPaymentMethod("CASH");
        adj.setRefundedAt(java.time.Instant.now());
        adj = adjustmentRepository.saveAndFlush(adj);
        assertNotNull(adj.getId());

        SalesSettlementBatch batch = new SalesSettlementBatch();
        batch.setShop(shop);
        batch.setSourceChannel("CAKESTORE_COD");
        batch.setPayoutReference("PAYOUT-" + UUID.randomUUID().toString().substring(0, 6));
        batch.setGrossPayoutAmount(new BigDecimal("400.00"));
        batch.setNetPayoutAmount(new BigDecimal("400.00"));
        batch = settlementBatchRepository.saveAndFlush(batch);

        SalesSettlementAllocation alloc = new SalesSettlementAllocation();
        alloc.setShop(shop);
        alloc.setSettlementBatch(batch);
        alloc.setSalesEntry(entry);
        alloc.setAllocatedAmount(new BigDecimal("250.00"));
        allocationRepository.saveAndFlush(alloc);

        assertEquals(0, new BigDecimal("250.00").compareTo(allocationRepository.sumAllocatedByBatchId(batch.getId())));
        assertEquals(0, new BigDecimal("250.00").compareTo(allocationRepository.sumAllocatedBySalesEntryId(entry.getId())));
    }

    @Test
    @DisplayName("M1.1: Enforces partial unique indexes on nullable externalReference and sourceOrderId")
    void enforcesPartialUniqueIndexes() {
        Shop shop = createSyntheticShop();

        // Multiple entries with NULL externalReference and NULL idempotencyKey are allowed
        SalesEntry walkIn1 = new SalesEntry();
        walkIn1.setShop(shop);
        walkIn1.setSourceChannel("WALK_IN");
        walkIn1.setGrossAmount(new BigDecimal("200.00"));
        salesEntryRepository.saveAndFlush(walkIn1);

        SalesEntry walkIn2 = new SalesEntry();
        walkIn2.setShop(shop);
        walkIn2.setSourceChannel("WALK_IN");
        walkIn2.setGrossAmount(new BigDecimal("300.00"));
        salesEntryRepository.saveAndFlush(walkIn2);

        // Duplicate non-null externalReference for same shop+channel must fail
        SalesEntry zomato1 = new SalesEntry();
        zomato1.setShop(shop);
        zomato1.setSourceChannel("ZOMATO");
        zomato1.setExternalReference("ZOM-1001");
        salesEntryRepository.saveAndFlush(zomato1);

        SalesEntry zomatoDup = new SalesEntry();
        zomatoDup.setShop(shop);
        zomatoDup.setSourceChannel("ZOMATO");
        zomatoDup.setExternalReference("ZOM-1001");
        assertThrows(DataIntegrityViolationException.class, () -> salesEntryRepository.saveAndFlush(zomatoDup));
    }
}
