package com.cakeplatform.api.modules.salesledger;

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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "app.demo-data.enabled=false")
@ActiveProfiles("test")
@Testcontainers
class V66PersistenceAndConcurrencyTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("cake_platform_v66_persist_test")
            .withUsername("postgres")
            .withPassword("postgres");

    @DynamicPropertySource
    static void registerDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private UserRepository userRepository;
    @Autowired private ShopRepository shopRepository;
    @Autowired private SalesImportBatchRepository batchRepository;
    @Autowired private SalesImportRowRepository rowRepository;
    @Autowired private SalesEntryRepository salesEntryRepository;
    @Autowired private SalesEntryCollectionRepository collectionRepository;
    @Autowired private SalesLedgerAdjustmentRepository adjustmentRepository;
    @Autowired private ExternalOrderFulfillmentRepository fulfillmentRepository;
    @Autowired private PlatformTransactionManager transactionManager;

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

    private SalesImportBatch newPreviewBatch(Shop shop, User owner, int total, int valid, int dup, int invalid) {
        SalesImportBatch batch = new SalesImportBatch();
        batch.setShop(shop);
        batch.setSourceChannel("ZOMATO");
        batch.setImportType(SalesImportType.SALES);
        batch.setFileName("zomato-test.csv");
        batch.setFileSha256("a".repeat(64));
        batch.setStatus(SalesImportBatchStatus.PREVIEW);
        batch.setTotalRows(total);
        batch.setPreviewValidRows(valid);
        batch.setPreviewDuplicateRows(dup);
        batch.setPreviewInvalidRows(invalid);
        batch.setCreatedByUser(owner);
        return batch;
    }

    @Test
    @DisplayName("M5.4: Persists and reloads V66 batches, rows, external sales, collections, refunds, and fulfillments")
    void persistsAndReloadsV66Entities() {
        User owner = createOwner("v66persist");
        Shop shop = createShop(owner, "V66 Persistence Bakery");

        SalesImportBatch batch = batchRepository.save(newPreviewBatch(shop, owner, 2, 2, 0, 0));

        SalesEntry entry = new SalesEntry();
        entry.setShop(shop);
        entry.setSourceChannel("ZOMATO");
        entry.setExternalReference("ZOM-" + UUID.randomUUID().toString().substring(0, 8));
        entry.setGrossAmount(new BigDecimal("1000.00"));
        entry.setNetRevenue(new BigDecimal("1000.00"));
        entry.setImportBatchId(batch.getId());
        entry.setImportedAt(Instant.now());
        entry.setCreatedByUser(owner);
        entry = salesEntryRepository.save(entry);

        SalesEntryCollection col = new SalesEntryCollection();
        col.setShop(shop);
        col.setSalesEntry(entry);
        col.setPaymentMethod("UPI");
        col.setCollectionSource(CollectionSource.ZOMATO.name());
        col.setSettlementProvider("ZOMATO");
        col.setAmount(new BigDecimal("1000.00"));
        col.setRecordedByUser(owner);
        col = collectionRepository.save(col);

        SalesLedgerAdjustment adj = new SalesLedgerAdjustment();
        adj.setShop(shop);
        adj.setSalesEntry(entry);
        adj.setAdjustmentType("REFUND");
        adj.setAmount(new BigDecimal("200.00"));
        adj.setReason("Owner refunded damaged box");
        adj.setRefundResponsibility("BAKERY_DIRECT");
        adj.setIssuedBy("OWNER");
        adj.setRefundPaymentMethod("UPI");
        adj.setRefundedAt(Instant.now());
        adj.setExternalRefundReference("RFND-" + UUID.randomUUID().toString().substring(0, 8));
        adj.setIsGoodwillOverride(false);
        adj.setRecordedByUser(owner);
        adj = adjustmentRepository.save(adj);

        SalesImportRow row1 = new SalesImportRow();
        row1.setBatch(batch);
        row1.setShop(shop);
        row1.setRowNumber(1);
        row1.setExternalReference(entry.getExternalReference());
        row1.setValidationStatus(SalesImportRowStatus.IMPORTED);
        row1.setSalesEntry(entry);
        rowRepository.save(row1);

        SalesImportRow row2 = new SalesImportRow();
        row2.setBatch(batch);
        row2.setShop(shop);
        row2.setRowNumber(2);
        row2.setExternalReference(adj.getExternalRefundReference());
        row2.setValidationStatus(SalesImportRowStatus.IMPORTED);
        row2.setAdjustment(adj);
        rowRepository.save(row2);

        // Manual external order fulfillment on a separate manual entry
        SalesEntry manualExternal = new SalesEntry();
        manualExternal.setShop(shop);
        manualExternal.setSourceChannel("SWIGGY");
        manualExternal.setGrossAmount(new BigDecimal("500.00"));
        manualExternal.setNetRevenue(new BigDecimal("500.00"));
        manualExternal.setCreatedByUser(owner);
        manualExternal = salesEntryRepository.save(manualExternal);

        ExternalOrderFulfillment fulfillment = new ExternalOrderFulfillment();
        fulfillment.setShop(shop);
        fulfillment.setSalesEntry(manualExternal);
        fulfillment.setPrepStatus(ExternalPrepStatus.NEW);
        fulfillment.setFulfillmentType("AGGREGATOR_PICKUP");
        fulfillment.setUpdatedByUser(owner);
        fulfillment = fulfillmentRepository.save(fulfillment);

        assertThat(batchRepository.findByIdAndShopId(batch.getId(), shop.getId())).isPresent();
        assertThat(rowRepository.findByBatchIdAndShopIdOrderByRowNumberAsc(batch.getId(), shop.getId())).hasSize(2);
        assertThat(collectionRepository.findById(col.getId()).orElseThrow().getCollectionSource()).isEqualTo("ZOMATO");
        assertThat(adjustmentRepository.findById(adj.getId()).orElseThrow().getRefundResponsibility()).isEqualTo("BAKERY_DIRECT");
        assertThat(fulfillmentRepository.findBySalesEntryIdAndShopId(manualExternal.getId(), shop.getId())).isPresent();
    }

    @Test
    @DisplayName("M5.4: Enforces channel CHECK, cross-shop composite FKs, RESTRICT deletes, and batch count invariants")
    void enforcesConstraintsAndTenantIsolation() {
        User ownerA = createOwner("v66tA");
        Shop shopA = createShop(ownerA, "Tenant A");
        User ownerB = createOwner("v66tB");
        Shop shopB = createShop(ownerB, "Tenant B");

        // Invalid source_channel rejected
        SalesEntry badChannel = new SalesEntry();
        badChannel.setShop(shopA);
        badChannel.setSourceChannel("INVALID_CHANNEL");
        badChannel.setGrossAmount(BigDecimal.TEN);
        badChannel.setNetRevenue(BigDecimal.TEN);
        assertThatThrownBy(() -> salesEntryRepository.saveAndFlush(badChannel))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Batch count invariant: preview counts must equal total_rows
        SalesImportBatch badCounts = newPreviewBatch(shopA, ownerA, 5, 2, 0, 0);
        assertThatThrownBy(() -> batchRepository.saveAndFlush(badCounts))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Batch count invariant: FAILED batch cannot have imported_rows > 0
        SalesImportBatch badFailed = newPreviewBatch(shopA, ownerA, 1, 1, 0, 0);
        badFailed.setStatus(SalesImportBatchStatus.FAILED);
        badFailed.setImportedRows(1);
        assertThatThrownBy(() -> batchRepository.saveAndFlush(badFailed))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Cross-shop composite FK: Shop B row cannot link to Shop A batch
        SalesImportBatch batchA = batchRepository.saveAndFlush(newPreviewBatch(shopA, ownerA, 1, 1, 0, 0));
        SalesImportRow crossShopRow = new SalesImportRow();
        crossShopRow.setBatch(batchA);
        crossShopRow.setShop(shopB);
        crossShopRow.setRowNumber(1);
        crossShopRow.setValidationStatus(SalesImportRowStatus.VALID);
        assertThatThrownBy(() -> rowRepository.saveAndFlush(crossShopRow))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Cross-shop composite FK: Shop B fulfillment cannot link to Shop A SalesEntry
        SalesEntry entryA = new SalesEntry();
        entryA.setShop(shopA);
        entryA.setSourceChannel("ZOMATO");
        entryA.setGrossAmount(new BigDecimal("400.00"));
        entryA.setNetRevenue(new BigDecimal("400.00"));
        entryA.setImportBatchId(batchA.getId());
        entryA = salesEntryRepository.saveAndFlush(entryA);

        ExternalOrderFulfillment crossFulfillment = new ExternalOrderFulfillment();
        crossFulfillment.setShop(shopB);
        crossFulfillment.setSalesEntry(entryA);
        crossFulfillment.setPrepStatus(ExternalPrepStatus.NEW);
        assertThatThrownBy(() -> fulfillmentRepository.saveAndFlush(crossFulfillment))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Duplicate fulfillment for same SalesEntry rejected
        ExternalOrderFulfillment f1 = new ExternalOrderFulfillment();
        f1.setShop(shopA);
        f1.setSalesEntry(entryA);
        f1.setPrepStatus(ExternalPrepStatus.NEW);
        fulfillmentRepository.saveAndFlush(f1);

        ExternalOrderFulfillment f2 = new ExternalOrderFulfillment();
        f2.setShop(shopA);
        f2.setSalesEntry(entryA);
        f2.setPrepStatus(ExternalPrepStatus.ACCEPTED);
        assertThatThrownBy(() -> fulfillmentRepository.saveAndFlush(f2))
                .isInstanceOf(DataIntegrityViolationException.class);

        // ON DELETE RESTRICT protects SalesImportBatch referenced by SalesEntry
        assertThatThrownBy(() -> {
            batchRepository.delete(batchA);
            batchRepository.flush();
        }).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("M5.4 Corrections: Enforces REFUND metadata, goodwill reason, explicit collectionSource, and exclusive row links")
    void enforcesRefundMetadataCollectionSourceAndRowLinkage() {
        User owner = createOwner("v66corr");
        Shop shop = createShop(owner, "V66 Corrections Bakery");

        SalesEntry entry = new SalesEntry();
        entry.setShop(shop);
        entry.setSourceChannel("ZOMATO");
        entry.setGrossAmount(new BigDecimal("1000.00"));
        entry.setNetRevenue(new BigDecimal("1000.00"));
        entry.setCreatedByUser(owner);
        final SalesEntry savedEntry = salesEntryRepository.saveAndFlush(entry);

        // 1. REFUND with missing refund_responsibility rejected
        SalesLedgerAdjustment missingResp = new SalesLedgerAdjustment();
        missingResp.setShop(shop);
        missingResp.setSalesEntry(savedEntry);
        missingResp.setAdjustmentType("REFUND");
        missingResp.setAmount(new BigDecimal("100.00"));
        missingResp.setIssuedBy("OWNER");
        missingResp.setRefundPaymentMethod("UPI");
        missingResp.setRefundedAt(Instant.now());
        assertThatThrownBy(() -> adjustmentRepository.saveAndFlush(missingResp))
                .isInstanceOf(DataIntegrityViolationException.class);

        // 2. REFUND with missing issued_by rejected
        SalesLedgerAdjustment missingIssuer = new SalesLedgerAdjustment();
        missingIssuer.setShop(shop);
        missingIssuer.setSalesEntry(savedEntry);
        missingIssuer.setAdjustmentType("REFUND");
        missingIssuer.setAmount(new BigDecimal("100.00"));
        missingIssuer.setRefundResponsibility("BAKERY_DIRECT");
        missingIssuer.setRefundPaymentMethod("UPI");
        missingIssuer.setRefundedAt(Instant.now());
        assertThatThrownBy(() -> adjustmentRepository.saveAndFlush(missingIssuer))
                .isInstanceOf(DataIntegrityViolationException.class);

        // 3. REFUND with missing refund_payment_method rejected
        SalesLedgerAdjustment missingMethod = new SalesLedgerAdjustment();
        missingMethod.setShop(shop);
        missingMethod.setSalesEntry(savedEntry);
        missingMethod.setAdjustmentType("REFUND");
        missingMethod.setAmount(new BigDecimal("100.00"));
        missingMethod.setRefundResponsibility("BAKERY_DIRECT");
        missingMethod.setIssuedBy("OWNER");
        missingMethod.setRefundedAt(Instant.now());
        assertThatThrownBy(() -> adjustmentRepository.saveAndFlush(missingMethod))
                .isInstanceOf(DataIntegrityViolationException.class);

        // 4. REFUND with missing refunded_at rejected
        SalesLedgerAdjustment missingRefundedAt = new SalesLedgerAdjustment();
        missingRefundedAt.setShop(shop);
        missingRefundedAt.setSalesEntry(savedEntry);
        missingRefundedAt.setAdjustmentType("REFUND");
        missingRefundedAt.setAmount(new BigDecimal("100.00"));
        missingRefundedAt.setRefundResponsibility("BAKERY_DIRECT");
        missingRefundedAt.setIssuedBy("OWNER");
        missingRefundedAt.setRefundPaymentMethod("CASH");
        assertThatThrownBy(() -> adjustmentRepository.saveAndFlush(missingRefundedAt))
                .isInstanceOf(DataIntegrityViolationException.class);

        // 4b. New REFUND cannot use LEGACY_UNKNOWN
        SalesLedgerAdjustment legacyAttempt = new SalesLedgerAdjustment();
        legacyAttempt.setShop(shop);
        legacyAttempt.setSalesEntry(savedEntry);
        legacyAttempt.setAdjustmentType("REFUND");
        legacyAttempt.setAmount(new BigDecimal("100.00"));
        legacyAttempt.setRefundResponsibility("LEGACY_UNKNOWN");
        legacyAttempt.setIssuedBy("LEGACY_UNKNOWN");
        legacyAttempt.setRefundPaymentMethod("LEGACY_UNKNOWN");
        legacyAttempt.setRefundedAt(Instant.now());
        assertThatThrownBy(() -> adjustmentRepository.saveAndFlush(legacyAttempt))
                .isInstanceOf(DataIntegrityViolationException.class);

        // 5. Non-refund adjustment retains nullable refund metadata
        SalesLedgerAdjustment correction = new SalesLedgerAdjustment();
        correction.setShop(shop);
        correction.setSalesEntry(savedEntry);
        correction.setAdjustmentType("CORRECTION");
        correction.setAmount(new BigDecimal("50.00"));
        correction.setReason("Price adjustment");
        correction = adjustmentRepository.saveAndFlush(correction);
        assertThat(correction.getRefundResponsibility()).isNull();
        assertThat(correction.getIssuedBy()).isNull();
        assertThat(correction.getRefundPaymentMethod()).isNull();
        assertThat(correction.getRefundedAt()).isNull();

        // 6. Goodwill override with blank reason rejected
        SalesLedgerAdjustment blankOverride = new SalesLedgerAdjustment();
        blankOverride.setShop(shop);
        blankOverride.setSalesEntry(savedEntry);
        blankOverride.setAdjustmentType("REFUND");
        blankOverride.setAmount(new BigDecimal("50.00"));
        blankOverride.setRefundResponsibility("BAKERY_DIRECT");
        blankOverride.setIssuedBy("OWNER");
        blankOverride.setRefundPaymentMethod("UPI");
        blankOverride.setRefundedAt(Instant.now());
        blankOverride.setIsGoodwillOverride(true);
        blankOverride.setReason("   ");
        assertThatThrownBy(() -> adjustmentRepository.saveAndFlush(blankOverride))
                .isInstanceOf(DataIntegrityViolationException.class);

        // 7 & 8. Collection without explicit collectionSource is rejected (cannot silently default to BAKERY_DIRECT)
        SalesEntryCollection missingSourceCol = new SalesEntryCollection();
        missingSourceCol.setShop(shop);
        missingSourceCol.setSalesEntry(savedEntry);
        missingSourceCol.setPaymentMethod("UPI");
        missingSourceCol.setAmount(new BigDecimal("200.00"));
        assertThatThrownBy(() -> collectionRepository.saveAndFlush(missingSourceCol))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Explicit aggregator source persists accurately
        SalesEntryCollection aggCol = new SalesEntryCollection();
        aggCol.setShop(shop);
        aggCol.setSalesEntry(savedEntry);
        aggCol.setPaymentMethod("UPI");
        aggCol.setCollectionSource("ZOMATO");
        aggCol.setSettlementProvider("ZOMATO");
        aggCol.setAmount(new BigDecimal("1000.00"));
        aggCol = collectionRepository.saveAndFlush(aggCol);
        assertThat(aggCol.getCollectionSource()).isEqualTo("ZOMATO");

        // 9. Import row cannot reference both sales_entry_id and adjustment_id
        SalesImportBatch batch = batchRepository.saveAndFlush(newPreviewBatch(shop, owner, 1, 1, 0, 0));
        SalesImportRow bothLinks = new SalesImportRow();
        bothLinks.setBatch(batch);
        bothLinks.setShop(shop);
        bothLinks.setRowNumber(1);
        bothLinks.setValidationStatus(SalesImportRowStatus.IMPORTED);
        bothLinks.setSalesEntry(savedEntry);
        bothLinks.setAdjustment(correction);
        assertThatThrownBy(() -> rowRepository.saveAndFlush(bothLinks))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("M5.4 Concurrency: FOR SHARE row lock blocks FOR UPDATE takeover; rotated token fences old worker")
    void verifiesForShareVsForUpdateLeaseOwnership() throws Exception {
        User owner = createOwner("v66conc");
        Shop shop = createShop(owner, "V66 Concurrency Bakery");

        SalesImportBatch batch = newPreviewBatch(shop, owner, 1, 1, 0, 0);
        batch.setStatus(SalesImportBatchStatus.CONFIRMING);
        batch.setProcessingToken("token-A");
        batch.setLeaseExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES)); // stale lease for takeover test
        final SalesImportBatch savedBatch = batchRepository.saveAndFlush(batch);

        // Temporarily set active lease for initial FOR SHARE check, then test takeover blocking
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        txTemplate.executeWithoutResult(status -> {
            SalesImportBatch b = batchRepository.findByIdAndShopIdWithLock(savedBatch.getId(), shop.getId()).orElseThrow();
            b.setLeaseExpiresAt(Instant.now().plus(2, ChronoUnit.MINUTES));
            batchRepository.saveAndFlush(b);
        });

        CountDownLatch shareLockAcquired = new CountDownLatch(1);
        CountDownLatch releaseShareLock = new CountDownLatch(1);
        CountDownLatch takeoverAcquired = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> rowWorkerFuture = pool.submit(() -> txTemplate.executeWithoutResult(status -> {
                Optional<Long> lockedId = batchRepository.findBatchIdWithShareLock(
                        savedBatch.getId(), shop.getId(), "token-A", Instant.now());
                assertThat(lockedId).contains(savedBatch.getId());
                shareLockAcquired.countDown();
                try {
                    assertThat(releaseShareLock.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
            }));

            assertThat(shareLockAcquired.await(5, TimeUnit.SECONDS)).isTrue();

            // Stale-lease takeover attempts FOR UPDATE while FOR SHARE is held
            Future<?> takeoverFuture = pool.submit(() -> txTemplate.executeWithoutResult(status -> {
                SalesImportBatch locked = batchRepository
                        .findByIdAndShopIdWithLock(savedBatch.getId(), shop.getId())
                        .orElseThrow();
                takeoverAcquired.countDown();
                locked.setProcessingToken("token-B");
                locked.setLeaseExpiresAt(Instant.now().plus(2, ChronoUnit.MINUTES));
                batchRepository.saveAndFlush(locked);
            }));

            // FOR UPDATE must wait while FOR SHARE is open
            assertThat(takeoverAcquired.await(300, TimeUnit.MILLISECONDS)).isFalse();

            // Release FOR SHARE -> takeover completes and rotates token to token-B
            releaseShareLock.countDown();
            rowWorkerFuture.get(5, TimeUnit.SECONDS);
            takeoverFuture.get(5, TimeUnit.SECONDS);
            assertThat(takeoverAcquired.getCount()).isZero();

            // Old worker with token-A is fenced out of both FOR SHARE row check and lease renewal
            txTemplate.executeWithoutResult(status -> {
                Optional<Long> oldWorkerLock = batchRepository.findBatchIdWithShareLock(
                        savedBatch.getId(), shop.getId(), "token-A", Instant.now());
                assertThat(oldWorkerLock).isEmpty();

                int renewed = batchRepository.renewLease(
                        savedBatch.getId(), shop.getId(), "token-A",
                        Instant.now().plus(2, ChronoUnit.MINUTES), Instant.now());
                assertThat(renewed).isZero();
            });
        } finally {
            pool.shutdownNow();
        }
    }
}
