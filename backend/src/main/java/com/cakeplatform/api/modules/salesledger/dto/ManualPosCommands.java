package com.cakeplatform.api.modules.salesledger.dto;

import java.math.BigDecimal;
import java.util.List;

public final class ManualPosCommands {

    private ManualPosCommands() {}

    public record PosSaleItemCommand(
            Long productId,
            Long variantId,
            List<Long> addonIds,
            int quantity,
            BigDecimal discountAmount
    ) {}

    public record RecordCollectionCommand(
            String paymentMethod,
            BigDecimal amount,
            String paymentReference,
            String idempotencyKey
    ) {}

    public record CreateManualPosSaleCommand(
            String sourceChannel,
            String entryMode,
            String customerName,
            String customerPhone,
            BigDecimal grossAmount,
            BigDecimal discountAmount,
            BigDecimal taxAmount,
            String idempotencyKey,
            List<PosSaleItemCommand> items,
            List<RecordCollectionCommand> collections
    ) {}
}
