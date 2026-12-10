package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

@Service
@RequiredArgsConstructor
public class SalesSettlementService {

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

        SalesSettlementBatch batch = new SalesSettlementBatch();
        batch.setShop(shop);
        batch.setSourceChannel(sourceChannel);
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
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Allocation amount must be positive");
        }

        SalesSettlementBatch batch = batchRepository.findByIdAndShopIdWithLock(batchId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Settlement batch not found for shop: " + batchId));

        SalesEntry entry = salesEntryRepository.findByIdAndShopIdWithLock(salesEntryId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("SalesEntry not found for shop: " + salesEntryId));

        if (allocationRepository.findBySettlementBatchIdAndSalesEntryId(batchId, salesEntryId).isPresent()) {
            throw new IllegalStateException("Duplicate settlement allocation for batch " + batchId + " and sale " + salesEntryId);
        }

        BigDecimal batchAllocated = nonNull(allocationRepository.sumAllocatedByBatchId(batchId));
        BigDecimal remainingBatch = nonNull(batch.getNetPayoutAmount()).subtract(batchAllocated);
        if (amount.compareTo(remainingBatch) > 0) {
            throw new IllegalArgumentException("Allocation exceeds remaining batch payout: " + remainingBatch);
        }

        BigDecimal saleAllocated = nonNull(allocationRepository.sumAllocatedBySalesEntryId(salesEntryId));
        BigDecimal remainingSale = nonNull(entry.getExpectedSettlementAmount()).subtract(saleAllocated);
        if (amount.compareTo(remainingSale) > 0) {
            throw new IllegalArgumentException("Allocation exceeds remaining sale expected settlement: " + remainingSale);
        }

        SalesSettlementAllocation allocation = new SalesSettlementAllocation();
        allocation.setShop(batch.getShop());
        allocation.setSettlementBatch(batch);
        allocation.setSalesEntry(entry);
        allocation.setAllocatedAmount(amount);
        allocation = allocationRepository.saveAndFlush(allocation);

        // Atomically update cached projections
        entry.setActualSettlementAmount(saleAllocated.add(amount));
        salesEntryRepository.save(entry);

        BigDecimal newBatchAllocated = batchAllocated.add(amount);
        BigDecimal discrepancy = nonNull(batch.getNetPayoutAmount()).subtract(newBatchAllocated);
        batch.setDiscrepancyAmount(discrepancy);
        batch.setReconciliationStatus(discrepancy.compareTo(BigDecimal.ZERO) == 0 ? "MATCHED" : "DISCREPANCY");
        batchRepository.save(batch);

        return allocation;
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
    public List<SalesSettlementAllocation> getAllocationsForSale(Long shopId, Long salesEntryId) {
        return allocationRepository.findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(salesEntryId, shopId);
    }

    private BigDecimal nonNull(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }
}
