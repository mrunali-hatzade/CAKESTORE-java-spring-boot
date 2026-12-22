package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.exception.DuplicateResourceException;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class SalesSettlementService {

    private static final Set<String> AGGREGATOR_BATCH_CHANNELS = Set.of(
            "ZOMATO", "SWIGGY", "AGGREGATOR", "OTHER_AGGREGATOR", "ONLINE_GATEWAY"
    );
    private static final Set<String> CARD_ACQUIRER_BATCH_CHANNELS = Set.of(
            "CARD_ACQUIRER", "CARD", "CARD_POS", "ONLINE_GATEWAY", "WALK_IN", "WHATSAPP", "PHONE", "OTHER"
    );
    private static final Set<String> NATIVE_GATEWAY_BATCH_CHANNELS = Set.of(
            "CAKESTORE_ONLINE", "CAKESTORE_COD", "ONLINE_GATEWAY"
    );

    private final SalesSettlementBatchRepository batchRepository;
    private final SalesSettlementAllocationRepository allocationRepository;
    private final SalesEntryRepository salesEntryRepository;

    @Transactional
    public SalesSettlementBatch createSettlementBatch(
            Shop shop,
            String sourceChannel,
            String payoutReference,
            BigDecimal grossPayoutAmount,
            BigDecimal platformFeeDeducted,
            BigDecimal gatewayFeeDeducted,
            String notes,
            User actor
    ) {
        return createSettlementBatch(
                shop, sourceChannel, payoutReference, grossPayoutAmount,
                platformFeeDeducted, gatewayFeeDeducted, notes, null, actor
        );
    }

    @Transactional
    public SalesSettlementBatch createSettlementBatch(
            Shop shop,
            String sourceChannel,
            String payoutReference,
            BigDecimal grossPayoutAmount,
            BigDecimal platformFeeDeducted,
            BigDecimal gatewayFeeDeducted,
            String notes,
            String rawSettlementCategory,
            User actor
    ) {
        BigDecimal gross = nonNull(grossPayoutAmount);
        BigDecimal platformFee = nonNull(platformFeeDeducted);
        BigDecimal gatewayFee = nonNull(gatewayFeeDeducted);
        if (gross.compareTo(BigDecimal.ZERO) < 0 || platformFee.compareTo(BigDecimal.ZERO) < 0 || gatewayFee.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Settlement amounts cannot be negative");
        }

        BigDecimal netPayout = gross.subtract(platformFee).subtract(gatewayFee);
        if (netPayout.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Net payout cannot be negative");
        }

        String channel = sourceChannel != null ? sourceChannel.trim().toUpperCase(Locale.ROOT) : "";
        if (channel.isEmpty()) {
            throw new IllegalArgumentException("sourceChannel is required");
        }

        String category = resolveAndValidateBatchCategory(channel, rawSettlementCategory);

        SalesSettlementBatch batch = new SalesSettlementBatch();
        batch.setShop(shop);
        batch.setSourceChannel(channel);
        batch.setSettlementCategory(category);
        batch.setPayoutReference(payoutReference);
        batch.setGrossPayoutAmount(gross);
        batch.setPlatformFeeDeducted(platformFee);
        batch.setGatewayFeeDeducted(gatewayFee);
        batch.setNetPayoutAmount(netPayout);
        batch.setDiscrepancyAmount(netPayout);
        batch.setReconciliationStatus(netPayout.compareTo(BigDecimal.ZERO) == 0 ? "MATCHED" : "PENDING");
        batch.setNotes(notes);
        batch.setCreatedByUser(actor);
        return batchRepository.save(batch);
    }

    /**
     * Allocates payout from a settlement batch to a sales entry.
     * Consistent lock order: Batch first, then SalesEntry (Safeguard 2).
     */
    @Transactional
    public SalesSettlementAllocation allocateToSale(Long shopId, Long batchId, Long salesEntryId, BigDecimal amount) {
        return allocateToSale(shopId, batchId, salesEntryId, amount, null);
    }

    @Transactional
    public SalesSettlementAllocation allocateToSale(
            Long shopId,
            Long batchId,
            Long salesEntryId,
            BigDecimal amount,
            String rawIdempotencyKey
    ) {
        if (amount == null || amount.scale() > 2 || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Allocation amount must be positive with at most 2 decimal places");
        }

        String idempotencyKey = (rawIdempotencyKey != null && !rawIdempotencyKey.isBlank())
                ? rawIdempotencyKey.trim()
                : null;
        if (idempotencyKey != null) {
            Optional<SalesSettlementAllocation> existingByKey = allocationRepository
                    .findByShopIdAndIdempotencyKey(shopId, idempotencyKey);
            if (existingByKey.isPresent()) {
                SalesSettlementAllocation existing = existingByKey.get();
                if (!existing.getSettlementBatch().getId().equals(batchId)
                        || !existing.getSalesEntry().getId().equals(salesEntryId)
                        || existing.getAllocatedAmount().compareTo(amount) != 0) {
                    throw new DuplicateResourceException(
                            "Idempotency key has already been used for a different settlement allocation");
                }
                return existing;
            }
        }

        SalesSettlementBatch batch = batchRepository.findByIdAndShopIdWithLock(batchId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Settlement batch not found for shop: " + batchId));

        SalesEntry entry = salesEntryRepository.findByIdAndShopIdWithLock(salesEntryId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("SalesEntry not found for shop: " + salesEntryId));

        if (allocationRepository.findBySettlementBatchIdAndSalesEntryId(batchId, salesEntryId).isPresent()) {
            throw new IllegalStateException("Duplicate settlement allocation for batch " + batchId + " and sale " + salesEntryId);
        }

        String category = resolveAllocationCategory(batch);
        validateEntryCompatibility(entry, category);
        validateFeeAttributionSafety(entry, category);

        BigDecimal batchAllocated = nonNull(allocationRepository.sumAllocatedByBatchId(batchId));
        BigDecimal remainingBatch = nonNull(batch.getNetPayoutAmount()).subtract(batchAllocated);
        if (amount.compareTo(remainingBatch) > 0) {
            throw new IllegalArgumentException("Allocation exceeds remaining batch payout: " + remainingBatch);
        }

        BigDecimal totalSaleAllocated = nonNull(allocationRepository.sumAllocatedBySalesEntryId(salesEntryId));
        BigDecimal remainingEligible = computeRemainingEligibleForCategory(entry, category, totalSaleAllocated);
        if (amount.compareTo(remainingEligible) > 0) {
            throw new IllegalArgumentException(
                    "Allocation exceeds remaining " + category + " expected settlement: " + remainingEligible);
        }

        SalesSettlementAllocation allocation = new SalesSettlementAllocation();
        allocation.setShop(batch.getShop());
        allocation.setSettlementBatch(batch);
        allocation.setSalesEntry(entry);
        allocation.setAllocatedAmount(amount);
        allocation.setSettlementCategory(category);
        allocation.setIdempotencyKey(idempotencyKey);
        allocation = allocationRepository.saveAndFlush(allocation);

        // Atomically update cached projections
        entry.setActualSettlementAmount(totalSaleAllocated.add(amount));
        salesEntryRepository.save(entry);

        BigDecimal newBatchAllocated = batchAllocated.add(amount);
        BigDecimal discrepancy = nonNull(batch.getNetPayoutAmount()).subtract(newBatchAllocated);
        batch.setDiscrepancyAmount(discrepancy);
        batch.setReconciliationStatus(discrepancy.compareTo(BigDecimal.ZERO) == 0 ? "MATCHED" : "DISCREPANCY");
        batchRepository.save(batch);

        return allocation;
    }

    private String resolveAndValidateBatchCategory(String channel, String rawCategory) {
        if (rawCategory != null && !rawCategory.isBlank()) {
            String cat = rawCategory.trim().toUpperCase(Locale.ROOT);
            switch (cat) {
                case "AGGREGATOR" -> {
                    if (!AGGREGATOR_BATCH_CHANNELS.contains(channel)) {
                        throw new IllegalArgumentException("Channel " + channel + " is not compatible with AGGREGATOR settlement category");
                    }
                    return "AGGREGATOR";
                }
                case "CARD_ACQUIRER" -> {
                    if (!CARD_ACQUIRER_BATCH_CHANNELS.contains(channel)) {
                        throw new IllegalArgumentException("Channel " + channel + " is not compatible with CARD_ACQUIRER settlement category");
                    }
                    return "CARD_ACQUIRER";
                }
                case "NATIVE_GATEWAY" -> {
                    if (!NATIVE_GATEWAY_BATCH_CHANNELS.contains(channel)) {
                        throw new IllegalArgumentException("Channel " + channel + " is not compatible with NATIVE_GATEWAY settlement category");
                    }
                    return "NATIVE_GATEWAY";
                }
                default -> throw new IllegalArgumentException("Unsupported settlementCategory: " + cat);
            }
        }
        return deriveCategoryFromChannel(channel);
    }

    private String deriveCategoryFromChannel(String channel) {
        if ("ZOMATO".equals(channel) || "SWIGGY".equals(channel)
                || "AGGREGATOR".equals(channel) || "OTHER_AGGREGATOR".equals(channel)) {
            return "AGGREGATOR";
        }
        if ("CAKESTORE_ONLINE".equals(channel) || "CAKESTORE_COD".equals(channel)) {
            return "NATIVE_GATEWAY";
        }
        if ("CARD_ACQUIRER".equals(channel) || "CARD".equals(channel) || "CARD_POS".equals(channel)) {
            return "CARD_ACQUIRER";
        }
        return null;
    }

    private String resolveAllocationCategory(SalesSettlementBatch batch) {
        String explicit = batch.getSettlementCategory();
        if (explicit != null && !explicit.isBlank() && !"LEGACY_UNSPECIFIED".equalsIgnoreCase(explicit)) {
            return resolveAndValidateBatchCategory(
                    batch.getSourceChannel() != null ? batch.getSourceChannel().trim().toUpperCase(Locale.ROOT) : "",
                    explicit
            );
        }
        String derived = deriveCategoryFromChannel(
                batch.getSourceChannel() != null ? batch.getSourceChannel().trim().toUpperCase(Locale.ROOT) : ""
        );
        if (derived == null) {
            throw new IllegalStateException("Ambiguous settlement category for batch: " + batch.getId());
        }
        return derived;
    }

    private void validateEntryCompatibility(SalesEntry entry, String category) {
        if (entry.getSourceOrder() != null) {
            if (!"NATIVE_GATEWAY".equals(category)) {
                throw new IllegalArgumentException(
                        "Native order sales entries only accept NATIVE_GATEWAY settlement allocations, not " + category);
            }
        } else {
            if ("NATIVE_GATEWAY".equals(category)) {
                throw new IllegalArgumentException(
                        "External/POS sales entries cannot receive NATIVE_GATEWAY settlement allocations");
            }
        }
    }

    private void validateFeeAttributionSafety(SalesEntry entry, String category) {
        if (entry.getSourceOrder() != null) {
            return;
        }
        String status = entry.getFeeAttributionStatus();
        if ("EXPLICIT".equalsIgnoreCase(status)) {
            return;
        }
        BigDecimal legacyPlatformFee = nonNull(entry.getPlatformFeeAmount());
        BigDecimal legacyGatewayFee = nonNull(entry.getGatewayFeeAmount());
        if (legacyPlatformFee.compareTo(BigDecimal.ZERO) == 0
                && legacyGatewayFee.compareTo(BigDecimal.ZERO) == 0) {
            return;
        }
        boolean categoryHasReceivable = "AGGREGATOR".equals(category)
                ? nonNull(entry.getAggregatorCollected()).compareTo(BigDecimal.ZERO) > 0
                        || nonNull(entry.getExpectedAggregatorSettlement()).compareTo(BigDecimal.ZERO) > 0
                : nonNull(entry.getCardAcquirerCollected()).compareTo(BigDecimal.ZERO) > 0
                        || nonNull(entry.getExpectedCardAcquirerSettlement()).compareTo(BigDecimal.ZERO) > 0;
        if (categoryHasReceivable) {
            throw new DuplicateResourceException(
                    "Cannot allocate " + category + " settlement: historical fee attribution is unresolved (UNKNOWN_LEGACY). "
                            + "Resolve the historical fee attribution for this sales entry before allocating payout.");
        }
    }

    private BigDecimal computeRemainingEligibleForCategory(
            SalesEntry entry,
            String category,
            BigDecimal totalSaleAllocated
    ) {
        if (entry.getSourceOrder() != null) {
            return nonNull(entry.getExpectedSettlementAmount()).subtract(totalSaleAllocated);
        }
        BigDecimal remainingTotal = nonNull(entry.getExpectedSettlementAmount()).subtract(totalSaleAllocated);
        BigDecimal catExpected = "AGGREGATOR".equals(category)
                ? nonNull(entry.getExpectedAggregatorSettlement())
                : nonNull(entry.getExpectedCardAcquirerSettlement());
        BigDecimal catAllocated = nonNull(
                allocationRepository.sumAllocatedBySalesEntryIdAndCategory(entry.getId(), category));
        BigDecimal remainingCategory = catExpected.subtract(catAllocated);
        return remainingCategory.min(remainingTotal);
    }

    @Transactional(readOnly = true)
    public BigDecimal getRemainingBatchPayout(Long shopId, Long batchId) {
        SalesSettlementBatch batch = batchRepository.findByIdAndShopId(batchId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Settlement batch not found for shop: " + batchId));
        BigDecimal allocated = nonNull(allocationRepository.sumAllocatedByBatchId(batchId));
        return nonNull(batch.getNetPayoutAmount()).subtract(allocated);
    }

    @Transactional(readOnly = true)
    public BigDecimal getRemainingSaleSettlement(Long shopId, Long salesEntryId) {
        SalesEntry entry = salesEntryRepository.findByIdAndShopId(salesEntryId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("SalesEntry not found for shop: " + salesEntryId));
        BigDecimal allocated = nonNull(allocationRepository.sumAllocatedBySalesEntryId(salesEntryId));
        return nonNull(entry.getExpectedSettlementAmount()).subtract(allocated);
    }

    @Transactional(readOnly = true)
    public BigDecimal getRemainingSaleSettlementByCategory(Long shopId, Long salesEntryId, String category) {
        SalesEntry entry = salesEntryRepository.findByIdAndShopId(salesEntryId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("SalesEntry not found for shop: " + salesEntryId));
        BigDecimal totalAllocated = nonNull(allocationRepository.sumAllocatedBySalesEntryId(salesEntryId));
        return computeRemainingEligibleForCategory(entry, category.trim().toUpperCase(Locale.ROOT), totalAllocated);
    }

    @Transactional(readOnly = true)
    public List<SalesSettlementAllocation> getAllocationsForSale(Long shopId, Long salesEntryId) {
        return allocationRepository.findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(salesEntryId, shopId);
    }

    private BigDecimal nonNull(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }
}
