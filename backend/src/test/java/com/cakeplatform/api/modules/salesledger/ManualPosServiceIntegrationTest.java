package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.product.*;
import com.cakeplatform.api.modules.salesledger.dto.ManualPosCommands.*;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.modules.user.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
class ManualPosServiceIntegrationTest {

    @Autowired private SalesLedgerService salesLedgerService;
    @Autowired private UserRepository userRepository;
    @Autowired private ShopRepository shopRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private ProductAddonRepository addonRepository;
    @Autowired private SalesEntryItemRepository itemRepository;
    @Autowired private SalesEntryCollectionRepository collectionRepository;
    @Autowired private SalesLedgerAdjustmentRepository adjustmentRepository;

    private User ownerA;
    private Shop shopA;
    private Shop shopB;
    private Product productA;
    private ProductVariant variantA;
    private ProductAddon addonA;
    private Product productB;

    @BeforeEach
    void setUp() {
        String uniq = UUID.randomUUID().toString().substring(0, 8);
        ownerA = new User();
        ownerA.setEmail("m22ownera." + uniq + "@cakestore.test");
        ownerA.setFullName("Owner A");
        ownerA.setPasswordHash("hashed");
        ownerA.setRole(UserRole.SHOP_OWNER);
        ownerA.setStatus(UserStatus.ACTIVE);
        ownerA = userRepository.save(ownerA);

        User ownerB = new User();
        ownerB.setEmail("m22ownerb." + uniq + "@cakestore.test");
        ownerB.setFullName("Owner B");
        ownerB.setPasswordHash("hashed");
        ownerB.setRole(UserRole.SHOP_OWNER);
        ownerB.setStatus(UserStatus.ACTIVE);
        ownerB = userRepository.save(ownerB);

        shopA = new Shop();
        shopA.setOwner(ownerA);
        shopA.setBusinessName("M2.2 Bakery A");
        shopA.setStatus(ShopStatus.ACTIVE);
        shopA = shopRepository.save(shopA);

        shopB = new Shop();
        shopB.setOwner(ownerB);
        shopB.setBusinessName("M2.2 Bakery B");
        shopB.setStatus(ShopStatus.ACTIVE);
        shopB = shopRepository.save(shopB);

        productA = new Product();
        productA.setShop(shopA);
        productA.setName("Truffle Cake");
        productA.setPrice(new BigDecimal("500.00"));
        productA = productRepository.save(productA);

        variantA = new ProductVariant();
        variantA.setProduct(productA);
        variantA.setName("1 Kg");
        variantA.setPrice(new BigDecimal("600.00"));
        variantA = variantRepository.save(variantA);

        addonA = new ProductAddon();
        addonA.setProduct(productA);
        addonA.setName("Gold Topper");
        addonA.setPrice(new BigDecimal("50.00"));
        addonA = addonRepository.save(addonA);

        productB = new Product();
        productB.setShop(shopB);
        productB.setName("Shop B Cake");
        productB.setPrice(new BigDecimal("400.00"));
        productB = productRepository.save(productB);
    }

    @Test
    @DisplayName("M2.2: QUICK_TOTAL & ITEM_WISE creation, validation, and snapshots")
    void quickTotalAndItemWiseCreationAndValidation() {
        // 1. QUICK_TOTAL with zero items
        SalesEntry quick = salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "QUICK_TOTAL", "Guest", "9876543210",
                        new BigDecimal("800.00"), BigDecimal.ZERO, null, "Q-1", List.of(), List.of()),
                ownerA);
        assertThat(quick.getEntryMode()).isEqualTo("QUICK_TOTAL");
        assertThat(quick.getTaxAmount()).isNull();
        assertThat(itemRepository.findBySalesEntryIdAndShopIdOrderByIdAsc(quick.getId(), shopA.getId())).isEmpty();

        // 2. ITEM_WISE with variant + addon
        SalesEntry itemSale = salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "ITEM_WISE", null, null,
                        null, BigDecimal.ZERO, null, "I-1",
                        List.of(new PosSaleItemCommand(productA.getId(), variantA.getId(), List.of(addonA.getId()), 2, new BigDecimal("100.00"))),
                        List.of()),
                ownerA);
        // (600 + 50) * 2 - 100 = 1200.00
        assertThat(itemSale.getGrossAmount()).isEqualByComparingTo("1300.00");
        assertThat(itemSale.getDiscountAmount()).isEqualByComparingTo("100.00");
        assertThat(itemSale.getNetRevenue()).isEqualByComparingTo("1200.00");
        assertThat(itemRepository.findBySalesEntryIdAndShopIdOrderByIdAsc(itemSale.getId(), shopA.getId())).hasSize(1);

        // 3. ITEM_WISE without items rejected
        assertThatThrownBy(() -> salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "ITEM_WISE", null, null,
                        new BigDecimal("100.00"), BigDecimal.ZERO, null, "I-EMPTY", List.of(), List.of()),
                ownerA)).isInstanceOf(IllegalArgumentException.class);

        // 4. QUICK_TOTAL with items rejected
        assertThatThrownBy(() -> salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "QUICK_TOTAL", null, null,
                        new BigDecimal("100.00"), BigDecimal.ZERO, null, "Q-ITEMS",
                        List.of(new PosSaleItemCommand(productA.getId(), null, List.of(), 1, BigDecimal.ZERO)), List.of()),
                ownerA)).isInstanceOf(IllegalArgumentException.class);

        // 5. Cross-shop product rejected
        assertThatThrownBy(() -> salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "ITEM_WISE", null, null,
                        null, BigDecimal.ZERO, null, "CROSS-1",
                        List.of(new PosSaleItemCommand(productB.getId(), null, List.of(), 1, BigDecimal.ZERO)), List.of()),
                ownerA)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("M2.2: Split CASH+UPI collections, partial collection, idempotency, and over-collection guard")
    void splitPartialIdempotentAndBoundedCollections() {
        SalesEntry sale = salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "QUICK_TOTAL", null, null,
                        new BigDecimal("800.00"), BigDecimal.ZERO, null, "COL-SALE-1", List.of(), List.of()),
                ownerA);

        salesLedgerService.recordManualCollection(shopA.getId(), sale.getId(),
                new RecordCollectionCommand("CASH", new BigDecimal("500.00"), null, "COL-1"), ownerA);
        salesLedgerService.recordManualCollection(shopA.getId(), sale.getId(),
                new RecordCollectionCommand("UPI", new BigDecimal("300.00"), "UPI-123", "COL-2"), ownerA);
        // Duplicate idempotency key is a no-op
        salesLedgerService.recordManualCollection(shopA.getId(), sale.getId(),
                new RecordCollectionCommand("UPI", new BigDecimal("300.00"), "UPI-123", "COL-2"), ownerA);

        assertThat(collectionRepository.findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(sale.getId(), shopA.getId())).hasSize(2);

        // Over-collection rejected
        assertThatThrownBy(() -> salesLedgerService.recordManualCollection(shopA.getId(), sale.getId(),
                new RecordCollectionCommand("CASH", new BigDecimal("1.00"), null, "COL-OVER"), ownerA))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("M2.2: VOID, REFUND limits, and positive/negative CORRECTION adjustments")
    void voidRefundAndCorrectionWorkflows() {
        SalesEntry sale = salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("PHONE", "QUICK_TOTAL", null, null,
                        new BigDecimal("500.00"), BigDecimal.ZERO, null, "ADJ-SALE-1", List.of(),
                        List.of(new RecordCollectionCommand("CASH", new BigDecimal("500.00"), null, "ADJ-COL-1"))),
                ownerA);

        // Positive correction (+100)
        sale = salesLedgerService.correctManualPosSale(shopA.getId(), sale.getId(),
                new BigDecimal("100.00"), "Extra tier", "CORR-1", ownerA);
        assertThat(sale.getGrossAmount()).isEqualByComparingTo("600.00");
        assertThat(sale.getNetRevenue()).isEqualByComparingTo("600.00");

        // Refund 200
        sale = salesLedgerService.recordManualRefund(shopA.getId(), sale.getId(),
                new BigDecimal("200.00"), "Partial refund", "REF-1", ownerA);
        assertThat(sale.getRefundAmount()).isEqualByComparingTo("200.00");
        assertThat(sale.getNetRevenue()).isEqualByComparingTo("400.00");

        // Over-refund rejected (collected=500, refunded=200, remaining=300)
        final Long saleId = sale.getId();
        assertThatThrownBy(() -> salesLedgerService.recordManualRefund(shopA.getId(), saleId,
                new BigDecimal("301.00"), "Too much", "REF-OVER", ownerA))
                .isInstanceOf(IllegalArgumentException.class);

        // VOID after collection
        sale = salesLedgerService.voidManualPosSale(shopA.getId(), saleId, "Order cancelled", "VOID-1", ownerA);
        assertThat(sale.getStatus()).isEqualTo("VOIDED");
        assertThat(sale.getNetRevenue()).isEqualByComparingTo("0.00");
        assertThat(adjustmentRepository.findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(saleId, shopA.getId())).hasSize(3);

        // Repeated VOID rejected
        assertThatThrownBy(() -> salesLedgerService.voidManualPosSale(shopA.getId(), saleId, "Again", "VOID-2", ownerA))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("M2.2 Hardening: VOID before/after partial collection, full refund, and correction sign conventions")
    void hardeningVoidRefundAndCorrectionScenarios() {
        // A. VOID before collection
        SalesEntry voidBefore = salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "QUICK_TOTAL", null, null,
                        new BigDecimal("800.00"), BigDecimal.ZERO, null, "H-VOID-0", List.of(), List.of()),
                ownerA);
        voidBefore = salesLedgerService.voidManualPosSale(shopA.getId(), voidBefore.getId(), "Cancelled before pay", "HV-0", ownerA);
        assertThat(voidBefore.getStatus()).isEqualTo("VOIDED");
        assertThat(voidBefore.getNetRevenue()).isEqualByComparingTo("0.00");
        assertThat(voidBefore.getRefundAmount()).isEqualByComparingTo("0.00");

        // B. VOID after partial collection (300 of 800)
        SalesEntry voidPartial = salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "QUICK_TOTAL", null, null,
                        new BigDecimal("800.00"), BigDecimal.ZERO, null, "H-VOID-P", List.of(),
                        List.of(new RecordCollectionCommand("CASH", new BigDecimal("300.00"), null, "HVP-COL"))),
                ownerA);
        voidPartial = salesLedgerService.voidManualPosSale(shopA.getId(), voidPartial.getId(), "Cancelled after advance", "HV-P", ownerA);
        assertThat(voidPartial.getCollectedAmount()).isEqualByComparingTo("300.00");
        assertThat(voidPartial.getNetRevenue()).isEqualByComparingTo("0.00");

        // C. Full refund + duplicate refund idempotency
        SalesEntry fullRef = salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "QUICK_TOTAL", null, null,
                        new BigDecimal("500.00"), BigDecimal.ZERO, null, "H-FREF", List.of(),
                        List.of(new RecordCollectionCommand("UPI", new BigDecimal("500.00"), "U1", "HFR-COL"))),
                ownerA);
        fullRef = salesLedgerService.recordManualRefund(shopA.getId(), fullRef.getId(), new BigDecimal("500.00"), "Full refund", "HFR-1", ownerA);
        // Duplicate idempotency key does not double-refund
        fullRef = salesLedgerService.recordManualRefund(shopA.getId(), fullRef.getId(), new BigDecimal("500.00"), "Full refund", "HFR-1", ownerA);
        assertThat(fullRef.getRefundAmount()).isEqualByComparingTo("500.00");
        assertThat(fullRef.getNetRevenue()).isEqualByComparingTo("0.00");

        // D. Corrections: 800 -> 600 before collection, 800 -> 600 after 800 collected, 800 -> 1000 after 800 collected
        SalesEntry corrDownBefore = salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "QUICK_TOTAL", null, null,
                        new BigDecimal("800.00"), BigDecimal.ZERO, null, "H-CD-B", List.of(), List.of()),
                ownerA);
        corrDownBefore = salesLedgerService.correctManualPosSale(shopA.getId(), corrDownBefore.getId(),
                new BigDecimal("-200.00"), "Price correction", "HCDB-1", ownerA);
        assertThat(corrDownBefore.getGrossAmount()).isEqualByComparingTo("600.00");
        assertThat(corrDownBefore.getNetRevenue()).isEqualByComparingTo("600.00");

        SalesEntry corrDownAfter = salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "QUICK_TOTAL", null, null,
                        new BigDecimal("800.00"), BigDecimal.ZERO, null, "H-CD-A", List.of(),
                        List.of(new RecordCollectionCommand("CASH", new BigDecimal("800.00"), null, "HCDA-COL"))),
                ownerA);
        final Long corrDownAfterId = corrDownAfter.getId();
        assertThatThrownBy(() -> salesLedgerService.correctManualPosSale(shopA.getId(), corrDownAfterId,
                new BigDecimal("-200.00"), "Overcharged", "HCDA-1", ownerA))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("collected amount");

        SalesEntry corrUpAfter = salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "QUICK_TOTAL", null, null,
                        new BigDecimal("800.00"), BigDecimal.ZERO, null, "H-CU-A", List.of(),
                        List.of(new RecordCollectionCommand("CASH", new BigDecimal("800.00"), null, "HCUA-COL"))),
                ownerA);
        corrUpAfter = salesLedgerService.correctManualPosSale(shopA.getId(), corrUpAfter.getId(),
                new BigDecimal("200.00"), "Extra item", "HCUA-1", ownerA);
        // Duplicate correction idempotency
        corrUpAfter = salesLedgerService.correctManualPosSale(shopA.getId(), corrUpAfter.getId(),
                new BigDecimal("200.00"), "Extra item", "HCUA-1", ownerA);
        assertThat(corrUpAfter.getNetRevenue()).isEqualByComparingTo("1000.00");
        // Additional 200 collection now succeeds
        salesLedgerService.recordManualCollection(shopA.getId(), corrUpAfter.getId(),
                new RecordCollectionCommand("UPI", new BigDecimal("200.00"), "U2", "HCUA-COL-2"), ownerA);
        assertThat(collectionRepository.findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(corrUpAfter.getId(), shopA.getId())).hasSize(2);
    }

    @Test
    @DisplayName("C1: Negative tax rejected, void retry idempotent, cross-entry key rejected, voided entry immutable")
    void stageC1_guardsAndIdempotency() {
        assertThatThrownBy(() -> salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "QUICK_TOTAL", null, null,
                        new BigDecimal("500.00"), BigDecimal.ZERO, new BigDecimal("-10.00"), "C1-NEG-TAX", List.of(), List.of()),
                ownerA))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Tax amount");

        SalesEntry zeroTax = salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "QUICK_TOTAL", null, null,
                        new BigDecimal("500.00"), BigDecimal.ZERO, BigDecimal.ZERO, "C1-ZERO-TAX", List.of(), List.of()),
                ownerA);
        assertThat(zeroTax.getTaxAmount()).isEqualByComparingTo("0.00");

        SalesEntry voided = salesLedgerService.voidManualPosSale(shopA.getId(), zeroTax.getId(), "Void once", "C1-VOID-KEY", ownerA);
        SalesEntry voidRetry = salesLedgerService.voidManualPosSale(shopA.getId(), zeroTax.getId(), "Void once", "C1-VOID-KEY", ownerA);
        assertThat(voidRetry.getId()).isEqualTo(voided.getId());
        assertThat(voidRetry.getStatus()).isEqualTo("VOIDED");

        assertThatThrownBy(() -> salesLedgerService.correctManualPosSale(shopA.getId(), zeroTax.getId(),
                new BigDecimal("50.00"), "Edit voided", "C1-CORR-VOID", ownerA))
                .isInstanceOf(IllegalStateException.class);

        SalesEntry other = salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "QUICK_TOTAL", null, null,
                        new BigDecimal("400.00"), BigDecimal.ZERO, null, "C1-OTHER", List.of(), List.of()),
                ownerA);
        assertThatThrownBy(() -> salesLedgerService.voidManualPosSale(shopA.getId(), other.getId(),
                "Cross-entry key", "C1-VOID-KEY", ownerA))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("different sales entry");
    }

    @Test
    @DisplayName("C2 Corrective: Mixed POS CARD+CASH+UPI settlement and subsequent CARD collection with idempotency")
    void stageC2_posCardSettlementAndSubsequentCollection() {
        // Test 1: Mixed POS collection methods (CARD 1000 + CASH 500 + UPI 200 = 1700)
        SalesEntry mixedPos = salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "QUICK_TOTAL", null, null,
                        new BigDecimal("1700.00"), BigDecimal.ZERO, null, "C2-POS-MIXED", List.of(),
                        List.of(
                                new RecordCollectionCommand("CARD", new BigDecimal("1000.00"), "CARD-1", "C2-COL-CARD"),
                                new RecordCollectionCommand("CASH", new BigDecimal("500.00"), null, "C2-COL-CASH"),
                                new RecordCollectionCommand("UPI", new BigDecimal("200.00"), "UPI-1", "C2-COL-UPI")
                        )),
                ownerA);
        assertThat(mixedPos.getGrossAmount()).isEqualByComparingTo("1700.00");
        assertThat(mixedPos.getCollectedAmount()).isEqualByComparingTo("1700.00");
        assertThat(mixedPos.getExpectedSettlementAmount()).isEqualByComparingTo("1000.00");
        assertThat(collectionRepository.findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(mixedPos.getId(), shopA.getId())).hasSize(3);

        // Test 2: Subsequent manual CARD collection + idempotent retry
        SalesEntry cashFirst = salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "QUICK_TOTAL", null, null,
                        new BigDecimal("800.00"), BigDecimal.ZERO, null, "C2-POS-SUBSEQ", List.of(),
                        List.of(new RecordCollectionCommand("CASH", new BigDecimal("500.00"), null, "C2-SUB-CASH"))),
                ownerA);
        assertThat(cashFirst.getExpectedSettlementAmount()).isEqualByComparingTo("0.00");

        salesLedgerService.recordManualCollection(shopA.getId(), cashFirst.getId(),
                new RecordCollectionCommand("CARD", new BigDecimal("300.00"), "CARD-2", "C2-SUB-CARD"), ownerA);
        // Idempotent retry
        salesLedgerService.recordManualCollection(shopA.getId(), cashFirst.getId(),
                new RecordCollectionCommand("CARD", new BigDecimal("300.00"), "CARD-2", "C2-SUB-CARD"), ownerA);

        SalesEntry reloaded = salesLedgerService.getSalesEntry(shopA.getId(), cashFirst.getId());
        assertThat(reloaded.getCollectedAmount()).isEqualByComparingTo("800.00");
        assertThat(reloaded.getExpectedSettlementAmount()).isEqualByComparingTo("300.00");
        assertThat(collectionRepository.findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(cashFirst.getId(), shopA.getId())).hasSize(2);
    }
}
