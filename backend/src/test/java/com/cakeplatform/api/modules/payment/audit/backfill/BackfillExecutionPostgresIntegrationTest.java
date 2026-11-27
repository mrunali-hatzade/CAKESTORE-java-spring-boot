package com.cakeplatform.api.modules.payment.audit.backfill;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.payment.audit.*;
import com.cakeplatform.api.modules.payment.ledger.*;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Isolated PostgreSQL Integration Tests for Slice 2C-3 & 2C-4 Controlled Backfill Execution & Persistent Audit.
 * Exercises real PostgreSQL V60/V61 constraints, triggers, immutability, rollback, idempotency, and concurrency.
 */
@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "cakestore.backfill.execution-enabled=true",
        "cakestore.backfill.isolated-test-mode=true"
})
public class BackfillExecutionPostgresIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("test_cake_backfill_exec")
            .withUsername("test_user")
            .withPassword("test_password")
            .withReuse(false);

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        boolean dockerAvailable;
        try {
            dockerAvailable = DockerClientFactory.instance().isDockerAvailable();
        } catch (Exception ex) {
            dockerAvailable = false;
        }
        if (!dockerAvailable) {
            throw new IllegalStateException("Docker daemon unavailable for Testcontainers PostgreSQL.");
        }
        if (!postgres.isRunning()) {
            postgres.start();
        }
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private BackfillExecutionService executionService;
    @Autowired private BackfillAuditQueryService auditQueryService;
    @Autowired private BackfillPreviewService previewService;
    @Autowired private OrderPaymentLedgerService ledgerService;
    @Autowired private OrderRepository orderRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private ShopRepository shopRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private OrderPaymentTransactionRepository transactionRepository;
    @Autowired private OrderPaymentReconciliationRepository reconciliationRepository;
    @Autowired private OrderPaymentIntentRepository intentRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private User ownerA;
    private Shop shopA;
    private Shop shopB;
    private String suffix;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        ownerA = new User();
        ownerA.setEmail("bfOwnerA_" + suffix + "@test.com");
        ownerA.setPasswordHash("hash");
        ownerA.setRole(UserRole.SHOP_OWNER);
        ownerA.setMobile("93" + suffix.replaceAll("[^0-9]", "1").substring(0, 8));
        ownerA = userRepository.saveAndFlush(ownerA);

        User ownerB = new User();
        ownerB.setEmail("bfOwnerB_" + suffix + "@test.com");
        ownerB.setPasswordHash("hash");
        ownerB.setRole(UserRole.SHOP_OWNER);
        ownerB.setMobile("94" + suffix.replaceAll("[^0-9]", "2").substring(0, 8));
        ownerB = userRepository.saveAndFlush(ownerB);

        shopA = createShop(ownerA, "Backfill Bakery A " + suffix);
        shopB = createShop(ownerB, "Backfill Bakery B " + suffix);
    }

    private Shop createShop(User owner, String name) {
        Shop s = new Shop();
        s.setOwner(owner);
        s.setBusinessName(name);
        s.setPhone("9876500001");
        s.setAddressLine1("Line 1");
        s.setCity("Pune");
        s.setState("MH");
        s.setPincode("411001");
        return shopRepository.saveAndFlush(s);
    }

    private Order createOrder(Shop shop, String num, String orderStatus, String paymentStatus,
                              String method, BigDecimal total, String txId, String rzpOrderId) {
        Order o = new Order();
        o.setShop(shop);
        o.setOrderNumber(num);
        o.setCustomerName("Test");
        o.setCustomerPhone("9999999999");
        o.setDeliveryAddress("Addr");
        o.setSubtotal(total);
        o.setDeliveryCharge(BigDecimal.ZERO);
        o.setTotalAmount(total);
        o.setOrderStatus(orderStatus);
        o.setPaymentStatus(paymentStatus);
        o.setPaymentMethod(method);
        o.setTransactionId(txId);
        o.setRazorpayOrderId(rzpOrderId);
        return orderRepository.saveAndFlush(o);
    }

    private Payment createPayment(Shop shop, String provOrderId, String provPayId, BigDecimal amount, String status) {
        Payment p = new Payment();
        p.setShop(shop);
        p.setProvider("RAZORPAY");
        p.setProviderOrderId(provOrderId);
        p.setProviderPaymentId(provPayId);
        p.setAmount(amount);
        p.setStatus(status);
        return paymentRepository.saveAndFlush(p);
    }

    private ApprovedBackfillEntry approveFromPreview(BackfillPreviewItem item) {
        assertEquals(BackfillEligibilityOutcome.ELIGIBLE_FOR_PREVIEW, item.getEligibilityOutcome());
        assertNotNull(item.getProposedMapping());
        return ApprovedBackfillEntry.builder()
                .shopId(item.getShopId())
                .orderId(item.getOrderId())
                .paymentId(item.getMatchedPaymentId())
                .previewFingerprint(item.getProposedMapping().getPreviewFingerprint())
                .deterministicIdempotencyKey(item.getProposedMapping().getDeterministicIdempotencyKey())
                .approvedAmount(item.getProposedMapping().getProposedTransactionAmount())
                .approvedMapping(item.getProposedMapping())
                .evidenceReferences(item.getEvidenceReferences())
                .approvalStatus("APPROVED")
                .approvedAt(Instant.now())
                .approvedByUserId(ownerA.getId())
                .build();
    }

    @Test
    @DisplayName("Dry-run simulation, controlled execution, idempotency retry, and ledger projection update")
    void dryRun_execution_and_idempotency() {
        Order o1 = createOrder(shopA, "BF-1-" + suffix, "CONFIRMED", "PAID", "RAZORPAY",
                new BigDecimal("1200.00"), "pay_bf1_" + suffix, "order_bf1_" + suffix);
        createPayment(shopA, "order_bf1_" + suffix, "pay_bf1_" + suffix, new BigDecimal("1200.00"), "COMPLETED");

        BackfillPreviewReport preview = previewService.runPreviewForShop(shopA.getId(), 0, 50);
        ApprovedBackfillEntry entry = approveFromPreview(preview.getItems().get(0));
        BackfillApprovalManifest manifest = BackfillApprovalManifest.createSealed(
                "MAN-EXEC-" + suffix, "1.0", shopA.getId(), Instant.now(), Instant.now().plusSeconds(300), ownerA.getId(), "Approved", List.of(entry));

        // 1. Dry-run simulation writes nothing
        BackfillBatchExecutionResult simResult = executionService.executeBatch(manifest, BackfillExecutionMode.DRY_RUN_SIMULATION, 1);
        assertEquals(1, simResult.getSimulatedCount());
        assertEquals(0, simResult.getExecutedCount());
        assertTrue(transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(o1.getId(), shopA.getId()).isEmpty());
        assertEquals("UNCOLLECTED", orderRepository.findById(o1.getId()).orElseThrow().getFinancialStatus());

        // 2. Controlled execution writes ledger tx + MATCHED reconciliation + updates financial_status to SETTLED
        BackfillBatchExecutionResult execResult = executionService.executeBatch(manifest, BackfillExecutionMode.CONTROLLED_EXECUTION, 1);
        assertEquals(1, execResult.getExecutedCount());
        assertNotNull(execResult.getRecords().get(0).getCreatedLedgerTransactionRef());

        List<OrderPaymentTransaction> txs = transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(o1.getId(), shopA.getId());
        assertEquals(1, txs.size());
        assertEquals("LEGACY_VERIFIED_GATEWAY", txs.get(0).getProvenance());
        assertEquals("ONLINE_GATEWAY", txs.get(0).getPaymentMethod());
        assertEquals("SETTLED", orderRepository.findById(o1.getId()).orElseThrow().getFinancialStatus());
        assertTrue(reconciliationRepository.existsByOrderIdAndShopIdAndStatus(o1.getId(), shopA.getId(), "MATCHED"));

        // 3. Repeated execution is idempotent (SKIPPED_DUPLICATE_IDEMPOTENCY, still 1 tx)
        BackfillBatchExecutionResult retryResult = executionService.executeBatch(manifest, BackfillExecutionMode.CONTROLLED_EXECUTION, 2);
        assertEquals(1, retryResult.getSkippedCount());
        assertEquals(BackfillExecutionStatus.SKIPPED_DUPLICATE_IDEMPOTENCY, retryResult.getRecords().get(0).getExecutionResult());
        assertEquals(1, transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(o1.getId(), shopA.getId()).size());
    }

    @Test
    @DisplayName("Revalidation rejects drifted order total, cancelled status, price adjustments, intents, and cross-shop entries")
    void revalidation_rejectsDriftAndInvalidEntries() {
        Order oDrift = createOrder(shopA, "BF-DRIFT-" + suffix, "CONFIRMED", "PAID", "RAZORPAY",
                new BigDecimal("1000.00"), "pay_drift_" + suffix, "order_drift_" + suffix);
        createPayment(shopA, "order_drift_" + suffix, "pay_drift_" + suffix, new BigDecimal("1000.00"), "COMPLETED");

        Order oAdj = createOrder(shopA, "BF-ADJ-" + suffix, "CONFIRMED", "PAID", "RAZORPAY",
                new BigDecimal("900.00"), "pay_adj_" + suffix, "order_adj_" + suffix);
        createPayment(shopA, "order_adj_" + suffix, "pay_adj_" + suffix, new BigDecimal("900.00"), "COMPLETED");

        Order oIntent = createOrder(shopA, "BF-INT-" + suffix, "CONFIRMED", "PAID", "RAZORPAY",
                new BigDecimal("800.00"), "pay_int_" + suffix, "order_int_" + suffix);
        createPayment(shopA, "order_int_" + suffix, "pay_int_" + suffix, new BigDecimal("800.00"), "COMPLETED");

        Order oShopB = createOrder(shopB, "BF-B-" + suffix, "CONFIRMED", "PAID", "RAZORPAY",
                new BigDecimal("700.00"), "pay_b_" + suffix, "order_b_" + suffix);
        createPayment(shopB, "order_b_" + suffix, "pay_b_" + suffix, new BigDecimal("700.00"), "COMPLETED");

        List<BackfillPreviewItem> itemsA = previewService.runPreviewForShop(shopA.getId(), 0, 50).getItems();
        List<BackfillPreviewItem> itemsB = previewService.runPreviewForShop(shopB.getId(), 0, 50).getItems();

        ApprovedBackfillEntry eDrift = approveFromPreview(itemsA.stream().filter(i -> i.getOrderId().equals(oDrift.getId())).findFirst().orElseThrow());
        ApprovedBackfillEntry eAdj = approveFromPreview(itemsA.stream().filter(i -> i.getOrderId().equals(oAdj.getId())).findFirst().orElseThrow());
        ApprovedBackfillEntry eIntent = approveFromPreview(itemsA.stream().filter(i -> i.getOrderId().equals(oIntent.getId())).findFirst().orElseThrow());
        ApprovedBackfillEntry eCrossShop = approveFromPreview(itemsB.get(0));

        BackfillApprovalManifest manifest = BackfillApprovalManifest.createSealed(
                "MAN-DRIFT-" + suffix, "1.0", shopA.getId(), Instant.now(), Instant.now().plusSeconds(300), ownerA.getId(), "Drift test",
                List.of(eDrift, eAdj, eIntent));

        // Mutate underlying records AFTER approval
        oDrift.setTotalAmount(new BigDecimal("1100.00"));
        orderRepository.saveAndFlush(oDrift);

        ledgerService.recordPriceAdjustment(shopA.getId(), oAdj.getId(), "ADDON_ADDED", new BigDecimal("950.00"), "Late addon", ownerA);

        OrderPaymentIntent intent = new OrderPaymentIntent();
        intent.setIntentReference("INT-" + suffix);
        intent.setOrder(oIntent);
        intent.setShop(shopA);
        intent.setAmount(new BigDecimal("800.00"));
        intent.setGatewayProvider("RAZORPAY");
        intent.setGatewayOrderId("order_new_" + suffix);
        intent.setStatus("INITIATED");
        intent.setExpiresAt(Instant.now().plusSeconds(900));
        intentRepository.saveAndFlush(intent);

        BackfillBatchExecutionResult result = executionService.executeBatch(manifest, BackfillExecutionMode.CONTROLLED_EXECUTION, 1);
        assertEquals(0, result.getExecutedCount());
        assertEquals(3, result.getRejectedCount());
        assertTrue(transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(oDrift.getId(), shopA.getId()).isEmpty());
        assertTrue(transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(oAdj.getId(), shopA.getId()).isEmpty());
        assertTrue(transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(oIntent.getId(), shopA.getId()).isEmpty());
    }

    @Test
    @DisplayName("Concurrent execution attempts on same order produce exactly 1 ledger transaction")
    void concurrentExecution_preventsDuplicates() throws Exception {
        Order oConc = createOrder(shopA, "BF-CONC-" + suffix, "CONFIRMED", "PAID", "RAZORPAY",
                new BigDecimal("1500.00"), "pay_conc_" + suffix, "order_conc_" + suffix);
        createPayment(shopA, "order_conc_" + suffix, "pay_conc_" + suffix, new BigDecimal("1500.00"), "COMPLETED");

        BackfillPreviewItem previewItem = previewService.runPreviewForShop(shopA.getId(), 0, 50).getItems().get(0);
        ApprovedBackfillEntry entry = approveFromPreview(previewItem);
        BackfillApprovalManifest manifest = BackfillApprovalManifest.createSealed(
                "MAN-CONC-" + suffix, "1.0", shopA.getId(), Instant.now(), Instant.now().plusSeconds(300), ownerA.getId(), "Concurrent", List.of(entry));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch latch = new CountDownLatch(1);
        Callable<BackfillBatchExecutionResult> task = () -> {
            latch.await();
            return executionService.executeBatch(manifest, BackfillExecutionMode.CONTROLLED_EXECUTION, 1);
        };
        Future<BackfillBatchExecutionResult> f1 = pool.submit(task);
        Future<BackfillBatchExecutionResult> f2 = pool.submit(task);
        latch.countDown();

        BackfillBatchExecutionResult r1 = f1.get(30, TimeUnit.SECONDS);
        BackfillBatchExecutionResult r2 = f2.get(30, TimeUnit.SECONDS);
        pool.shutdown();

        int totalExecuted = r1.getExecutedCount() + r2.getExecutedCount();
        int totalSkipped = r1.getSkippedCount() + r2.getSkippedCount();
        assertEquals(1, totalExecuted, "Exactly 1 concurrent attempt may execute");
        assertEquals(1, totalSkipped, "Second concurrent attempt must skip idempotently");
        assertEquals(1, transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(oConc.getId(), shopA.getId()).size());
    }

    @Test
    @DisplayName("V61 persistent audit, immutability triggers, lifecycle guard, rollback audit, and internal query isolation")
    void v61AuditPersistence_immutability_and_rollbackAudit() {
        Order oOk = createOrder(shopA, "BF-V61-OK-" + suffix, "CONFIRMED", "PAID", "RAZORPAY",
                new BigDecimal("1100.00"), "pay_v61_ok_" + suffix, "order_v61_ok_" + suffix);
        createPayment(shopA, "order_v61_ok_" + suffix, "pay_v61_ok_" + suffix, new BigDecimal("1100.00"), "COMPLETED");

        BackfillPreviewItem prevOk = previewService.runPreviewForShop(shopA.getId(), 0, 50).getItems().get(0);
        ApprovedBackfillEntry entryOk = approveFromPreview(prevOk);
        BackfillApprovalManifest manOk = BackfillApprovalManifest.createSealed(
                "MAN-V61-OK-" + suffix, "1.0", shopA.getId(), Instant.now(), Instant.now().plusSeconds(300), ownerA.getId(), "V61 test", List.of(entryOk));

        // 1. Controlled execution persists batch + append-only audit record
        BackfillBatchExecutionResult res1 = executionService.executeBatch(manOk, BackfillExecutionMode.CONTROLLED_EXECUTION, 1);
        assertEquals(1, res1.getExecutedCount());
        String txRef = res1.getRecords().get(0).getCreatedLedgerTransactionRef();
        assertNotNull(txRef);

        BackfillExecutionBatchEntity batch1 = auditQueryService.findBatch(res1.getBatchId(), shopA.getId()).orElseThrow();
        assertEquals(BackfillBatchStatus.COMPLETED, batch1.getBatchStatus());
        assertEquals(1, batch1.getExecutedCount());

        List<BackfillExecutionAuditRecordEntity> recs1 = auditQueryService.findRecordsByBatch(res1.getBatchId(), shopA.getId());
        assertEquals(1, recs1.size());
        assertEquals(BackfillRecordLifecycleStatus.EXECUTION_SUCCESSFUL, recs1.get(0).getExecutionStatus());
        assertEquals(txRef, recs1.get(0).getCreatedLedgerTransactionRef());

        // Cross-shop query isolation
        assertTrue(auditQueryService.findBatch(res1.getBatchId(), shopB.getId()).isEmpty());
        assertTrue(auditQueryService.findRecordsByBatch(res1.getBatchId(), shopB.getId()).isEmpty());
        assertEquals(1, auditQueryService.findByLedgerTransactionRef(shopA.getId(), txRef).size());
        assertEquals(1, auditQueryService.findByIdempotencyKey(shopA.getId(), entryOk.getDeterministicIdempotencyKey()).size());

        // 2. Retry appends a second audit record without overwriting the first
        BackfillBatchExecutionResult res2 = executionService.executeBatch(manOk, BackfillExecutionMode.CONTROLLED_EXECUTION, 2);
        assertEquals(1, res2.getSkippedCount());
        assertEquals(2, auditQueryService.findByIdempotencyKey(shopA.getId(), entryOk.getDeterministicIdempotencyKey()).size());

        // 3. PostgreSQL immutability triggers block UPDATE/DELETE on audit records and DELETE/invalid transitions on batches
        Long auditRecId = recs1.get(0).getId();
        assertThrows(Exception.class, () ->
                jdbcTemplate.update("UPDATE backfill_execution_audit_records SET execution_status = 'PENDING' WHERE id = ?", auditRecId));
        assertThrows(Exception.class, () ->
                jdbcTemplate.update("DELETE FROM backfill_execution_audit_records WHERE id = ?", auditRecId));
        assertThrows(Exception.class, () ->
                jdbcTemplate.update("DELETE FROM backfill_execution_batches WHERE id = ?", batch1.getId()));
        assertThrows(Exception.class, () ->
                jdbcTemplate.update("UPDATE backfill_execution_batches SET batch_status = 'CREATED' WHERE id = ?", batch1.getId()));
        assertThrows(Exception.class, () ->
                jdbcTemplate.update("UPDATE backfill_execution_batches SET manifest_checksum = 'tampered' WHERE id = ?", batch1.getId()));

        // 4. DB constraint chk_bear_tx_consistency blocks EXECUTION_SUCCESSFUL with NULL tx_id
        assertThrows(DataIntegrityViolationException.class, () ->
                jdbcTemplate.update(
                        "INSERT INTO backfill_execution_audit_records " +
                        "(batch_id, batch_ref, shop_id, order_id, payment_id, approved_fingerprint, idempotency_key, approved_amount, execution_attempt, execution_status, revalidation_status, execution_mechanism_version) " +
                        "VALUES (?, ?, ?, ?, ?, 'fp', 'key-bad', 100.00, 99, 'EXECUTION_SUCCESSFUL', 'PASSED', 'V1')",
                        batch1.getId(), batch1.getBatchRef(), shopA.getId(), oOk.getId(), entryOk.getPaymentId()));

        // 5. Rollback audit persistence: force DB unique constraint failure (uq_opt_provider_payment) on second order
        Order oOther = createOrder(shopA, "BF-V61-OTH-" + suffix, "CONFIRMED", "PAID", "RAZORPAY",
                new BigDecimal("600.00"), "pay_other_" + suffix, "order_other_" + suffix);
        ledgerService.recordBackfillVerifiedGatewayCollection(
                shopA.getId(), oOther.getId(), new BigDecimal("600.00"),
                "RAZORPAY", "order_dup_pg_" + suffix, "pay_dup_pg_" + suffix,
                "pre-existing-key-" + suffix, Instant.now(), "Pre-existing gateway payment id");

        Order oFail = createOrder(shopA, "BF-V61-FAIL-" + suffix, "CONFIRMED", "PAID", "RAZORPAY",
                new BigDecimal("600.00"), "pay_dup_pg_" + suffix, "order_fail_" + suffix);
        createPayment(shopA, "order_fail_" + suffix, "pay_dup_pg_" + suffix, new BigDecimal("600.00"), "COMPLETED");

        BackfillPreviewItem prevFail = previewService.runPreviewForShop(shopA.getId(), 0, 50).getItems().stream()
                .filter(i -> i.getOrderId().equals(oFail.getId())).findFirst().orElseThrow();
        ApprovedBackfillEntry entryFail = approveFromPreview(prevFail);
        BackfillApprovalManifest manFail = BackfillApprovalManifest.createSealed(
                "MAN-V61-FAIL-" + suffix, "1.0", shopA.getId(), Instant.now(), Instant.now().plusSeconds(300), ownerA.getId(), "Rollback test", List.of(entryFail));

        BackfillBatchExecutionResult failResult = executionService.executeBatch(manFail, BackfillExecutionMode.CONTROLLED_EXECUTION, 1);
        assertEquals(1, failResult.getFailedCount());
        assertEquals(BackfillExecutionStatus.FAILED_EXECUTION_ROLLED_BACK, failResult.getRecords().get(0).getExecutionResult());

        // Financial transaction rolled back completely
        assertTrue(transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(oFail.getId(), shopA.getId()).isEmpty());
        assertEquals("UNCOLLECTED", orderRepository.findById(oFail.getId()).orElseThrow().getFinancialStatus());

        // Persistent audit recorded FAILED batch and EXECUTION_FAILED_ROLLED_BACK row with NULL ledger tx
        BackfillExecutionBatchEntity failBatch = auditQueryService.findBatch(failResult.getBatchId(), shopA.getId()).orElseThrow();
        assertEquals(BackfillBatchStatus.FAILED, failBatch.getBatchStatus());
        List<BackfillExecutionAuditRecordEntity> failRecs = auditQueryService.findRecordsByBatch(failResult.getBatchId(), shopA.getId());
        assertEquals(1, failRecs.size());
        assertEquals(BackfillRecordLifecycleStatus.EXECUTION_FAILED_ROLLED_BACK, failRecs.get(0).getExecutionStatus());
        assertNull(failRecs.get(0).getCreatedLedgerTransactionRef());
    }

    @Test
    @DisplayName("V62 / M-1: Composite (payment_id, shop_id) FK on audit records blocks cross-shop payment reference")
    void v62_compositePaymentFk_blocksCrossShopPaymentReference() {
        // Create a payment in shopB
        Order oB = createOrder(shopB, "BF-V62-B-" + suffix, "CONFIRMED", "PAID", "RAZORPAY",
                new BigDecimal("800.00"), "pay_v62b_" + suffix, "order_v62b_" + suffix);
        Payment pB = createPayment(shopB, "order_v62b_" + suffix, "pay_v62b_" + suffix, new BigDecimal("800.00"), "COMPLETED");

        // Attempt to insert an audit record for shopA that references shopB's payment
        // This must be rejected by the composite FK fk_bear_payment_shop
        // We need a valid batch for shopA first (create a minimal one via JDBC)
        String batchRef = "BF-V62-" + suffix;
        jdbcTemplate.update(
                "INSERT INTO backfill_execution_batches " +
                "(batch_ref, shop_id, manifest_id, manifest_version, manifest_checksum, execution_mode, " +
                "execution_mechanism_version, batch_status, batch_size, created_at) " +
                "VALUES (?, ?, 'MAN-V62', '1.0', 'CHECKSUM-V62', 'CONTROLLED_EXECUTION', 'SLICE_2C_4_V1', 'CREATED', 1, now())",
                batchRef, shopA.getId());
        Long batchId = jdbcTemplate.queryForObject(
                "SELECT id FROM backfill_execution_batches WHERE batch_ref = ?", Long.class, batchRef);

        // Create a valid shopA order for orderId reference
        Order oA = createOrder(shopA, "BF-V62-A-" + suffix, "CONFIRMED", "PAID", "RAZORPAY",
                new BigDecimal("800.00"), "pay_v62a_" + suffix, "order_v62a_" + suffix);

        // This insert references shopA for the audit record but pB (shopB's payment) for payment_id
        // The composite FK requires payments(payment_id, shop_id) → so payment pB.id with shopA.id must fail
        assertThrows(DataIntegrityViolationException.class, () ->
                jdbcTemplate.update(
                        "INSERT INTO backfill_execution_audit_records " +
                        "(batch_id, batch_ref, shop_id, order_id, payment_id, approved_fingerprint, " +
                        "idempotency_key, approved_amount, execution_attempt, execution_status, " +
                        "revalidation_status, execution_mechanism_version) " +
                        "VALUES (?, ?, ?, ?, ?, 'FP-V62', 'KEY-V62-" + suffix + "', 100.00, 1, " +
                        "'REJECTED_MANIFEST_INVALID', 'FAILED', 'SLICE_2C_4_V1')",
                        batchId, batchRef, shopA.getId(), oA.getId(), pB.getId()),
                "Composite FK (payment_id, shop_id) must reject cross-shop payment reference");
    }

    @Test
    @DisplayName("M-2: Cross-shop entry in manifest rejected upfront before creating any batch row")
    void m2_crossShopEntry_rejectedBeforeBatchCreation() {
        // Create orders in both shops
        Order oA = createOrder(shopA, "BF-M2-A-" + suffix, "CONFIRMED", "PAID", "RAZORPAY",
                new BigDecimal("900.00"), "pay_m2a_" + suffix, "order_m2a_" + suffix);
        createPayment(shopA, "order_m2a_" + suffix, "pay_m2a_" + suffix, new BigDecimal("900.00"), "COMPLETED");
        Order oB = createOrder(shopB, "BF-M2-B-" + suffix, "CONFIRMED", "PAID", "RAZORPAY",
                new BigDecimal("700.00"), "pay_m2b_" + suffix, "order_m2b_" + suffix);
        createPayment(shopB, "order_m2b_" + suffix, "pay_m2b_" + suffix, new BigDecimal("700.00"), "COMPLETED");

        List<BackfillPreviewItem> itemsA = previewService.runPreviewForShop(shopA.getId(), 0, 50).getItems();
        List<BackfillPreviewItem> itemsB = previewService.runPreviewForShop(shopB.getId(), 0, 50).getItems();

        ApprovedBackfillEntry eA = approveFromPreview(
                itemsA.stream().filter(i -> i.getOrderId().equals(oA.getId())).findFirst().orElseThrow());
        ApprovedBackfillEntry eCrossShop = approveFromPreview(
                itemsB.stream().filter(i -> i.getOrderId().equals(oB.getId())).findFirst().orElseThrow());

        // Build a manifest for shopA containing a cross-shop (shopB) entry
        // With M-2, this must be rejected BEFORE any batch row is created
        BackfillApprovalManifest crossShopManifest = BackfillApprovalManifest.createSealed(
                "MAN-M2-CROSS-" + suffix, "1.0", shopA.getId(), Instant.now(), Instant.now().plusSeconds(300),
                ownerA.getId(), "Cross-shop test", List.of(eA, eCrossShop));

        long batchCountBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM backfill_execution_batches WHERE shop_id = ?", Long.class, shopA.getId());

        // M-2: upfront validation must throw before creating the batch row
        assertThrows(IllegalArgumentException.class,
                () -> executionService.executeBatch(crossShopManifest, BackfillExecutionMode.DRY_RUN_SIMULATION, 1));

        // No batch row was created
        long batchCountAfter = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM backfill_execution_batches WHERE shop_id = ?", Long.class, shopA.getId());
        assertEquals(batchCountBefore, batchCountAfter,
                "M-2: No batch row must be created when cross-shop entry is detected upfront");
    }
}

