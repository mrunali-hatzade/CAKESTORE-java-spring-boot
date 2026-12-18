package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.product.Product;
import com.cakeplatform.api.modules.product.ProductRepository;
import com.cakeplatform.api.modules.salesledger.dto.ManualPosCommands.*;
import com.cakeplatform.api.modules.salesledger.dto.ManualPosDtos.*;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.security.CustomUserDetails;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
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
import java.util.List;

@RestController
@RequestMapping("/api/owner/pos")
@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")
@RequiredArgsConstructor
public class OwnerPosController {

    private final ShopAccessValidator shopAccessValidator;
    private final SalesLedgerService salesLedgerService;
    private final SalesEntryRepository salesEntryRepository;
    private final SalesEntryItemRepository salesEntryItemRepository;
    private final SalesEntryCollectionRepository salesEntryCollectionRepository;
    private final SalesLedgerAdjustmentRepository adjustmentRepository;
    private final ProductRepository productRepository;

    @PostMapping("/sales")
    public ResponseEntity<PosSaleDetailDTO> createSale(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @Valid @RequestBody CreateManualPosSaleRequest request
    ) {
        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());

        List<PosSaleItemCommand> itemCmds = request.items() == null ? List.of() :
                request.items().stream()
                        .map(i -> new PosSaleItemCommand(
                                i.productId(),
                                i.variantId(),
                                i.addonIds(),
                                i.quantity(),
                                i.discountAmount()
                        ))
                        .toList();

        List<RecordCollectionCommand> colCmds = request.collections() == null ? List.of() :
                request.collections().stream()
                        .map(c -> new RecordCollectionCommand(
                                c.paymentMethod(),
                                c.amount(),
                                c.paymentReference(),
                                c.idempotencyKey()
                        ))
                        .toList();

        CreateManualPosSaleCommand cmd = new CreateManualPosSaleCommand(
                request.sourceChannel(),
                request.entryMode(),
                request.customerName(),
                request.customerPhone(),
                request.grossAmount(),
                request.discountAmount(),
                request.taxAmount(),
                request.idempotencyKey(),
                itemCmds,
                colCmds
        );

        SalesEntry created = salesLedgerService.createManualPosSale(shop.getId(), cmd, userDetails.getUser());
        return ResponseEntity.status(HttpStatus.CREATED).body(buildDetailDTO(created, shop.getId()));
    }

    @PostMapping("/sales/{id}/collections")
    public ResponseEntity<PosSaleDetailDTO> recordCollection(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long id,
            @Valid @RequestBody RecordCollectionRequest request
    ) {
        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());
        salesLedgerService.recordManualCollection(
                shop.getId(),
                id,
                new RecordCollectionCommand(
                        request.paymentMethod(),
                        request.amount(),
                        request.paymentReference(),
                        request.idempotencyKey()
                ),
                userDetails.getUser()
        );
        SalesEntry updated = salesEntryRepository.findByIdAndShopId(id, shop.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "POS sale not found"));
        return ResponseEntity.ok(buildDetailDTO(updated, shop.getId()));
    }

    @PostMapping("/sales/{id}/cancel")
    public ResponseEntity<PosSaleDetailDTO> voidSale(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long id,
            @Valid @RequestBody VoidPosSaleRequest request
    ) {
        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());
        SalesEntry updated = salesLedgerService.voidManualPosSale(
                shop.getId(), id, request.reason(), request.idempotencyKey(), userDetails.getUser()
        );
        return ResponseEntity.ok(buildDetailDTO(updated, shop.getId()));
    }

    @PostMapping("/sales/{id}/refund")
    public ResponseEntity<PosSaleDetailDTO> refundSale(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long id,
            @Valid @RequestBody RefundPosSaleRequest request
    ) {
        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());
        SalesEntry updated = salesLedgerService.recordManualRefund(
                shop.getId(), id, request.amount(), request.reason(), request.idempotencyKey(), userDetails.getUser()
        );
        return ResponseEntity.ok(buildDetailDTO(updated, shop.getId()));
    }

    @PostMapping("/sales/{id}/correct")
    public ResponseEntity<PosSaleDetailDTO> correctSale(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long id,
            @Valid @RequestBody CorrectPosSaleRequest request
    ) {
        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());
        SalesEntry updated = salesLedgerService.correctManualPosSale(
                shop.getId(), id, request.amountDelta(), request.reason(), request.idempotencyKey(), userDetails.getUser()
        );
        return ResponseEntity.ok(buildDetailDTO(updated, shop.getId()));
    }

    @GetMapping("/sales")
    public ResponseEntity<Page<PosSaleSummaryDTO>> listPosSales(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String search
    ) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination parameters");
        }
        Instant fromInstant = parseInstant(from);
        Instant toInstant = parseInstant(to);
        if (fromInstant != null && toInstant != null && fromInstant.isAfter(toInstant)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'from' date must not be after 'to' date");
        }

        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());
        Page<SalesEntry> entries = salesEntryRepository.searchPosByShopId(
                shop.getId(),
                blankToNull(channel),
                blankToNull(status),
                fromInstant != null ? fromInstant : Instant.EPOCH,
                toInstant != null ? toInstant : Instant.parse("2099-12-31T23:59:59Z"),
                search == null ? "" : search.trim(),
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "saleDate"))
        );
        return ResponseEntity.ok(entries.map(this::toSummaryDTO));
    }

    @GetMapping("/sales/{id}")
    public ResponseEntity<PosSaleDetailDTO> getSaleDetail(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long id
    ) {
        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());
        SalesEntry entry = salesEntryRepository.findByIdAndShopId(id, shop.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "POS sale not found"));
        return ResponseEntity.ok(buildDetailDTO(entry, shop.getId()));
    }

    @GetMapping("/products")
    public ResponseEntity<List<PosProductOptionDTO>> listShopProducts(
            @AuthenticationPrincipal CustomUserDetails userDetails
    ) {
        Shop shop = shopAccessValidator.getValidShopForOwner(userDetails.getId());
        List<Product> products = productRepository.findByShopId(shop.getId());
        List<PosProductOptionDTO> result = products.stream()
                .map(p -> new PosProductOptionDTO(
                        p.getId(),
                        p.getName(),
                        nonNull(p.getPrice()),
                        Boolean.TRUE.equals(p.getAvailability()),
                        p.getVariants() == null ? List.of() : p.getVariants().stream()
                                .map(v -> new PosVariantOptionDTO(v.getId(), v.getName(), nonNull(v.getPrice())))
                                .toList(),
                        p.getAddons() == null ? List.of() : p.getAddons().stream()
                                .map(a -> new PosAddonOptionDTO(a.getId(), a.getName(), nonNull(a.getPrice())))
                                .toList()
                ))
                .toList();
        return ResponseEntity.ok(result);
    }

    private PosSaleDetailDTO buildDetailDTO(SalesEntry entry, Long shopId) {
        List<PosSaleItemSnapshotDTO> items = salesEntryItemRepository
                .findBySalesEntryIdAndShopIdOrderByIdAsc(entry.getId(), shopId)
                .stream()
                .map(i -> new PosSaleItemSnapshotDTO(
                        i.getId(),
                        i.getProductId(),
                        i.getVariantId(),
                        i.getProductNameSnapshot(),
                        i.getVariantNameSnapshot(),
                        i.getAddonsSnapshot(),
                        i.getQuantity(),
                        i.getUnitPrice(),
                        i.getDiscountAmount(),
                        i.getLineTotal()
                ))
                .toList();

        List<PosCollectionEventDTO> collections = salesEntryCollectionRepository
                .findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(entry.getId(), shopId)
                .stream()
                .map(c -> new PosCollectionEventDTO(
                        c.getId(),
                        c.getPaymentMethod(),
                        c.getAmount(),
                        c.getPaymentReference(),
                        c.getCollectedAt(),
                        c.getIdempotencyKey()
                ))
                .toList();

        List<PosAdjustmentEventDTO> adjustments = adjustmentRepository
                .findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(entry.getId(), shopId)
                .stream()
                .map(a -> new PosAdjustmentEventDTO(
                        a.getId(),
                        a.getAdjustmentType(),
                        a.getAmount(),
                        a.getReason(),
                        a.getCreatedAt()
                ))
                .toList();

        return new PosSaleDetailDTO(toSummaryDTO(entry), items, collections, adjustments);
    }

    private PosSaleSummaryDTO toSummaryDTO(SalesEntry e) {
        return new PosSaleSummaryDTO(
                e.getId(),
                e.getSourceChannel(),
                e.getEntryMode(),
                e.getCustomerName(),
                e.getCustomerPhone(),
                e.getSaleDate(),
                e.getStatus(),
                nonNull(e.getGrossAmount()),
                nonNull(e.getDiscountAmount()),
                e.getTaxAmount(),
                nonNull(e.getRefundAmount()),
                nonNull(e.getNetRevenue()),
                nonNull(e.getCollectedAmount()),
                e.getCurrency()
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
