package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.salesledger.dto.SalesLedgerDtos.*;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.security.CustomUserDetails;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/owner/sales-ledger")
@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")
@RequiredArgsConstructor
public class OwnerSalesLedgerController {

    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("saleDate", "grossAmount", "netRevenue", "id");

    private final ShopAccessValidator shopAccessValidator;
    private final SalesEntryRepository salesEntryRepository;
    private final SalesLedgerAdjustmentRepository adjustmentRepository;
    private final SalesSettlementBatchRepository settlementBatchRepository;
    private final SalesSettlementAllocationRepository allocationRepository;
    private final OrderPaymentTransactionRepository paymentTransactionRepository;
    private final OrderRepository orderRepository;
    private final SalesLedgerService salesLedgerService;

    @GetMapping
    public ResponseEntity<Page<SalesEntrySummaryDTO>> listSalesEntries(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "saleDate") String sortBy,
            @RequestParam(defaultValue = "DESC") String sortDir,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String search
    ) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination parameters");
        }
        if (!ALLOWED_SORT_FIELDS.contains(sortBy)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported sort field");
        }
        Sort.Direction direction;
        try {
            direction = Sort.Direction.fromString(sortDir);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported sort direction");
        }

        Instant fromInstant = parseInstant(from);
        Instant toInstant = parseInstant(to);
        if (fromInstant != null && toInstant != null && fromInstant.isAfter(toInstant)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'from' date must not be after 'to' date");
        }

        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());
        Pageable pageable = PageRequest.of(page, size, Sort.by(direction, sortBy));

        Page<SalesEntry> entries = salesEntryRepository.searchByShopId(
                shop.getId(),
                blankToNull(channel),
                blankToNull(status),
                fromInstant != null ? fromInstant : Instant.EPOCH,
                toInstant != null ? toInstant : Instant.parse("2099-12-31T23:59:59Z"),
                search == null ? "" : search.trim(),
                pageable
        );

        return ResponseEntity.ok(entries.map(this::toSummaryDTO));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SalesEntryDetailDTO> getSalesEntryDetail(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long id
    ) {
        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());
        SalesEntry entry = salesEntryRepository.findByIdAndShopId(id, shop.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sales entry not found"));

        List<CollectionEventDTO> collections = List.of();
        if (entry.getSourceOrder() != null) {
            collections = paymentTransactionRepository
                    .findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(entry.getSourceOrder().getId(), shop.getId())
                    .stream()
                    .filter(tx -> "COLLECTION".equalsIgnoreCase(tx.getEntryType()))
                    .map(tx -> new CollectionEventDTO(
                            tx.getId(),
                            tx.getTransactionRef(),
                            tx.getPaymentMethod(),
                            tx.getAmount(),
                            tx.getEffectiveAt(),
                            tx.getProvenance()
                    ))
                    .toList();
        }

        List<AdjustmentEventDTO> adjustments = adjustmentRepository
                .findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(entry.getId(), shop.getId())
                .stream()
                .map(a -> new AdjustmentEventDTO(
                        a.getId(),
                        a.getAdjustmentType(),
                        a.getAmount(),
                        a.getSourceTransaction() != null ? a.getSourceTransaction().getId() : null,
                        a.getReason(),
                        a.getCreatedAt()
                ))
                .toList();

        List<SettlementAllocationItemDTO> allocations = allocationRepository
                .findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(entry.getId(), shop.getId())
                .stream()
                .map(al -> new SettlementAllocationItemDTO(
                        al.getId(),
                        al.getSettlementBatch().getId(),
                        al.getSettlementBatch().getPayoutReference(),
                        al.getSettlementBatch().getPayoutDate(),
                        al.getAllocatedAmount(),
                        al.getSettlementBatch().getReconciliationStatus()
                ))
                .toList();

        return ResponseEntity.ok(new SalesEntryDetailDTO(
                toSummaryDTO(entry),
                nonNull(entry.getPlatformFeeAmount()),
                nonNull(entry.getGatewayFeeAmount()),
                collections,
                adjustments,
                allocations
        ));
    }

    @GetMapping("/summary")
    public ResponseEntity<SalesLedgerSummaryDTO> getSummary(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to
    ) {
        Instant fromInstant = parseInstant(from);
        Instant toInstant = parseInstant(to);
        if (fromInstant != null && toInstant != null && fromInstant.isAfter(toInstant)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'from' date must not be after 'to' date");
        }

        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());
        List<SalesEntry> entries = salesEntryRepository.findAllForSummary(
                shop.getId(),
                blankToNull(channel),
                fromInstant != null ? fromInstant : Instant.EPOCH,
                toInstant != null ? toInstant : Instant.parse("2099-12-31T23:59:59Z")
        );

        BigDecimal gross = BigDecimal.ZERO;
        BigDecimal discounts = BigDecimal.ZERO;
        BigDecimal refunds = BigDecimal.ZERO;
        BigDecimal netRevenue = BigDecimal.ZERO;
        BigDecimal knownTax = BigDecimal.ZERO;
        long unknownTaxCount = 0;
        BigDecimal delivery = BigDecimal.ZERO;
        BigDecimal platformFees = BigDecimal.ZERO;
        BigDecimal gatewayFees = BigDecimal.ZERO;
        BigDecimal collections = BigDecimal.ZERO;
        BigDecimal expectedSettlement = BigDecimal.ZERO;
        BigDecimal actualSettlement = BigDecimal.ZERO;

        for (SalesEntry e : entries) {
            gross = gross.add(nonNull(e.getGrossAmount()));
            discounts = discounts.add(nonNull(e.getDiscountAmount()));
            refunds = refunds.add(nonNull(e.getRefundAmount()));
            netRevenue = netRevenue.add(nonNull(e.getNetRevenue()));
            if (e.getTaxAmount() != null) {
                knownTax = knownTax.add(e.getTaxAmount());
            } else {
                unknownTaxCount++;
            }
            delivery = delivery.add(nonNull(e.getDeliveryCharge()));
            platformFees = platformFees.add(nonNull(e.getPlatformFeeAmount()));
            gatewayFees = gatewayFees.add(nonNull(e.getGatewayFeeAmount()));
            collections = collections.add(nonNull(e.getCollectedAmount()));
            expectedSettlement = expectedSettlement.add(nonNull(e.getExpectedSettlementAmount()));
            actualSettlement = actualSettlement.add(nonNull(e.getActualSettlementAmount()));
        }

        BigDecimal outstanding = expectedSettlement.subtract(actualSettlement).max(BigDecimal.ZERO);
        BigDecimal overSettled = actualSettlement.subtract(expectedSettlement).max(BigDecimal.ZERO);

        return ResponseEntity.ok(new SalesLedgerSummaryDTO(
                entries.size(),
                gross,
                discounts,
                refunds,
                netRevenue,
                knownTax,
                unknownTaxCount,
                delivery,
                platformFees,
                gatewayFees,
                collections,
                expectedSettlement,
                actualSettlement,
                outstanding,
                overSettled
        ));
    }

    @GetMapping("/channels")
    public ResponseEntity<List<ChannelOptionDTO>> getSupportedChannels(
            @AuthenticationPrincipal CustomUserDetails userDetails
    ) {
        shopAccessValidator.getValidShopForOwner(userDetails.getId());
        return ResponseEntity.ok(List.of(
                new ChannelOptionDTO("CAKESTORE_ONLINE", "CakeStore Online"),
                new ChannelOptionDTO("CAKESTORE_COD", "CakeStore Cash on Delivery")
        ));
    }

    @GetMapping("/settlements")
    public ResponseEntity<Page<SettlementBatchSummaryDTO>> listSettlements(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination parameters");
        }
        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());
        Page<SalesSettlementBatch> batches = settlementBatchRepository
                .findByShopIdOrderByPayoutDateDescIdDesc(shop.getId(), PageRequest.of(page, size));

        return ResponseEntity.ok(batches.map(this::toBatchSummaryDTO));
    }

    @GetMapping("/settlements/{id}")
    public ResponseEntity<SettlementBatchDetailDTO> getSettlementDetail(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long id
    ) {
        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());
        SalesSettlementBatch batch = settlementBatchRepository.findByIdAndShopId(id, shop.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Settlement batch not found"));

        List<BatchAllocationDetailDTO> allocations = allocationRepository
                .findBySettlementBatchIdAndShopIdOrderByCreatedAtAscIdAsc(batch.getId(), shop.getId())
                .stream()
                .map(al -> new BatchAllocationDetailDTO(
                        al.getId(),
                        al.getSalesEntry().getId(),
                        al.getSalesEntry().getSourceOrder() != null ? al.getSalesEntry().getSourceOrder().getId() : null,
                        al.getSalesEntry().getExternalReference(),
                        al.getAllocatedAmount()
                ))
                .toList();

        return ResponseEntity.ok(new SettlementBatchDetailDTO(toBatchSummaryDTO(batch), allocations));
    }

    @PostMapping("/reconcile-orders")
    public ResponseEntity<ReconcileOrdersResponseDTO> reconcileOrders(
            @AuthenticationPrincipal CustomUserDetails userDetails
    ) {
        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());
        List<Order> orders = orderRepository.findByShopIdOrderByCreatedAtDesc(shop.getId());

        int processed = 0;
        int skipped = 0;
        int failed = 0;
        List<String> errors = new ArrayList<>();

        for (Order order : orders) {
            try {
                boolean existed = salesEntryRepository.findByShopIdAndSourceOrderId(shop.getId(), order.getId()).isPresent();
                salesLedgerService.reconcileOrder(shop.getId(), order.getId(), userDetails.getUser());
                if (existed) {
                    skipped++;
                } else {
                    processed++;
                }
            } catch (Exception ex) {
                failed++;
                errors.add("Order " + order.getId() + " reconciliation failed");
            }
        }

        return ResponseEntity.ok(new ReconcileOrdersResponseDTO(processed, skipped, failed, errors));
    }

    @PostMapping("/{id}/settlement-deduction")
    public ResponseEntity<SalesEntrySummaryDTO> recordSettlementDeduction(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long id,
            @Valid @RequestBody SettlementAdjustmentRequest request
    ) {
        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());
        SalesEntry updated = salesLedgerService.recordSettlementDeduction(
                shop.getId(),
                id,
                request.amount(),
                request.settlementCategory(),
                request.settlementProvider(),
                request.reason(),
                request.idempotencyKey(),
                userDetails.getUser()
        );
        return ResponseEntity.ok(toSummaryDTO(updated));
    }

    @PostMapping("/{id}/settlement-recovery")
    public ResponseEntity<SalesEntrySummaryDTO> recordSettlementRecovery(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long id,
            @Valid @RequestBody SettlementAdjustmentRequest request
    ) {
        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());
        SalesEntry updated = salesLedgerService.recordSettlementRecovery(
                shop.getId(),
                id,
                request.amount(),
                request.settlementCategory(),
                request.settlementProvider(),
                request.reason(),
                request.idempotencyKey(),
                userDetails.getUser()
        );
        return ResponseEntity.ok(toSummaryDTO(updated));
    }

    private SalesEntrySummaryDTO toSummaryDTO(SalesEntry e) {
        BigDecimal expected = nonNull(e.getExpectedSettlementAmount());
        BigDecimal actual = nonNull(e.getActualSettlementAmount());
        BigDecimal outstanding = expected.subtract(actual).max(BigDecimal.ZERO);
        return new SalesEntrySummaryDTO(
                e.getId(),
                e.getSourceChannel(),
                e.getSourceOrder() != null ? e.getSourceOrder().getId() : null,
                e.getSourceOrder() != null ? e.getSourceOrder().getOrderNumber() : null,
                e.getExternalReference(),
                e.getSaleDate(),
                e.getStatus(),
                nonNull(e.getGrossAmount()),
                nonNull(e.getDiscountAmount()),
                e.getTaxAmount(),
                nonNull(e.getDeliveryCharge()),
                nonNull(e.getRefundAmount()),
                nonNull(e.getNetRevenue()),
                nonNull(e.getCollectedAmount()),
                expected,
                actual,
                outstanding,
                nonNull(e.getBakeryDirectCollected()),
                nonNull(e.getAggregatorCollected()),
                nonNull(e.getCardAcquirerCollected()),
                nonNull(e.getExpectedAggregatorSettlement()),
                nonNull(e.getExpectedCardAcquirerSettlement()),
                e.getCurrency()
        );
    }

    private SettlementBatchSummaryDTO toBatchSummaryDTO(SalesSettlementBatch b) {
        return new SettlementBatchSummaryDTO(
                b.getId(),
                b.getSourceChannel(),
                b.getPayoutReference(),
                b.getPayoutDate(),
                nonNull(b.getGrossPayoutAmount()),
                nonNull(b.getPlatformFeeDeducted()),
                nonNull(b.getGatewayFeeDeducted()),
                nonNull(b.getNetPayoutAmount()),
                nonNull(b.getDiscrepancyAmount()),
                b.getReconciliationStatus(),
                b.getNotes()
        );
    }

    private Instant parseInstant(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return Instant.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid ISO-8601 date parameter");
        }
    }

    private String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    private BigDecimal nonNull(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }
}
