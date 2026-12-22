package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.exception.DuplicateResourceException;
import com.cakeplatform.api.exception.ResourceNotFoundException;
import com.cakeplatform.api.modules.audit.ActivityLoggerService;
import com.cakeplatform.api.modules.product.Product;
import com.cakeplatform.api.modules.product.ProductAddon;
import com.cakeplatform.api.modules.product.ProductAddonRepository;
import com.cakeplatform.api.modules.product.ProductRepository;
import com.cakeplatform.api.modules.product.ProductVariant;
import com.cakeplatform.api.modules.product.ProductVariantRepository;
import com.cakeplatform.api.modules.salesledger.dto.ExternalOrderDtos.*;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ExternalOrderService {

    public static final Set<String> SUPPORTED_CHANNELS = Set.of(
            "ZOMATO", "SWIGGY", "WHATSAPP", "PHONE", "WALK_IN", "OTHER"
    );

    private static final Set<String> VALID_PAYMENT_METHODS = Set.of("CASH", "UPI", "CARD", "OTHER");
    private static final Set<String> VALID_COLLECTION_SOURCES = Set.of(
            "BAKERY_DIRECT", "ZOMATO", "SWIGGY", "ONLINE_GATEWAY", "AGGREGATOR", "OTHER_AGGREGATOR"
    );

    private final ShopAccessValidator shopAccessValidator;
    private final UserRepository userRepository;
    private final SalesEntryRepository salesEntryRepository;
    private final SalesEntryItemRepository salesEntryItemRepository;
    private final SalesEntryCollectionRepository salesEntryCollectionRepository;
    private final ExternalOrderFulfillmentRepository fulfillmentRepository;
    private final SalesLedgerService salesLedgerService;
    private final ProductRepository productRepository;
    private final ProductVariantRepository productVariantRepository;
    private final ProductAddonRepository productAddonRepository;
    private final ActivityLoggerService activityLoggerService;

    private static final Map<ExternalPrepStatus, Set<ExternalPrepStatus>> ALLOWED_PREP_TRANSITIONS = Map.of(
            ExternalPrepStatus.NEW, Set.of(ExternalPrepStatus.ACCEPTED, ExternalPrepStatus.CANCELLED),
            ExternalPrepStatus.ACCEPTED, Set.of(ExternalPrepStatus.PREPARING, ExternalPrepStatus.CANCELLED),
            ExternalPrepStatus.PREPARING, Set.of(ExternalPrepStatus.READY, ExternalPrepStatus.CANCELLED),
            ExternalPrepStatus.READY, Set.of(ExternalPrepStatus.COMPLETED, ExternalPrepStatus.CANCELLED)
    );

    @Transactional(readOnly = true)
    public Page<ExternalOrderResponse> listExternalOrders(
            Long ownerUserId,
            int page,
            int size,
            String rawPrepStatus,
            String rawChannel,
            Instant fromDate,
            Instant toDate
    ) {
        if (page < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("Invalid pagination parameters (page >= 0, 1 <= size <= 100)");
        }
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            throw new IllegalArgumentException("'from' date must not be after 'to' date");
        }

        Shop shop = shopAccessValidator.getValidShopForOwner(ownerUserId);
        ExternalPrepStatus prepStatus = parseOptionalPrepStatus(rawPrepStatus);
        String channel = blankToNull(rawChannel) != null ? normalizeChannel(rawChannel) : null;

        Specification<ExternalOrderFulfillment> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("shop").get("id"), shop.getId()));
            if (prepStatus != null) {
                predicates.add(cb.equal(root.get("prepStatus"), prepStatus));
            }
            if (channel != null || fromDate != null || toDate != null) {
                Join<ExternalOrderFulfillment, SalesEntry> entryJoin = root.join("salesEntry");
                if (channel != null) {
                    predicates.add(cb.equal(entryJoin.get("sourceChannel"), channel));
                }
                if (fromDate != null) {
                    predicates.add(cb.greaterThanOrEqualTo(entryJoin.get("saleDate"), fromDate));
                }
                if (toDate != null) {
                    predicates.add(cb.lessThanOrEqualTo(entryJoin.get("saleDate"), toDate));
                }
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        PageRequest pageable = PageRequest.of(
                page,
                size,
                Sort.by(Sort.Order.desc("salesEntry.saleDate"), Sort.Order.desc("id"))
        );

        return fulfillmentRepository.findAll(spec, pageable)
                .map(f -> buildResponse(
                        f.getSalesEntry(),
                        shop.getId(),
                        resolveOrderEntryMode(f.getSalesEntry(), shop.getId())
                ));
    }

    @Transactional(readOnly = true)
    public ExternalOrderResponse getExternalOrder(Long ownerUserId, Long salesEntryId) {
        Shop shop = shopAccessValidator.getValidShopForOwner(ownerUserId);
        ExternalOrderFulfillment fulfillment = fulfillmentRepository
                .findBySalesEntryIdAndShopId(salesEntryId, shop.getId())
                .orElseThrow(() -> new ResourceNotFoundException("External order not found: " + salesEntryId));

        SalesEntry entry = fulfillment.getSalesEntry();
        return buildResponse(entry, shop.getId(), resolveOrderEntryMode(entry, shop.getId()));
    }

    @Transactional
    public ExternalOrderResponse updatePreparationStatus(
            Long ownerUserId,
            Long salesEntryId,
            UpdateExternalPrepStatusRequest request
    ) {
        Shop shop = shopAccessValidator.getValidShopForOwner(ownerUserId);
        User actor = userRepository.findById(ownerUserId)
                .orElseThrow(() -> new IllegalArgumentException("Authenticated user not found"));

        ExternalPrepStatus targetStatus = parseRequiredPrepStatus(request.prepStatus());
        String reason = blankToNull(request.reason());

        ExternalOrderFulfillment fulfillment = fulfillmentRepository
                .findBySalesEntryIdAndShopIdWithLock(salesEntryId, shop.getId())
                .orElseThrow(() -> new ResourceNotFoundException("External order not found: " + salesEntryId));

        ExternalPrepStatus previous = fulfillment.getPrepStatus();
        SalesEntry entry = fulfillment.getSalesEntry();

        if (previous == targetStatus) {
            return buildResponse(entry, shop.getId(), resolveOrderEntryMode(entry, shop.getId()));
        }

        if (previous.isTerminal()) {
            throw new DuplicateResourceException(
                    "Cannot transition external order from terminal preparation status " + previous);
        }

        Set<ExternalPrepStatus> allowed = ALLOWED_PREP_TRANSITIONS.getOrDefault(previous, Set.of());
        if (!allowed.contains(targetStatus)) {
            throw new DuplicateResourceException(
                    "Invalid preparation status transition: " + previous + " -> " + targetStatus);
        }

        Instant now = Instant.now();
        fulfillment.setPrepStatus(targetStatus);
        fulfillment.setUpdatedByUser(actor);
        switch (targetStatus) {
            case ACCEPTED -> fulfillment.setAcceptedAt(now);
            case PREPARING -> fulfillment.setPreparingAt(now);
            case READY -> fulfillment.setReadyAt(now);
            case COMPLETED -> fulfillment.setCompletedAt(now);
            case CANCELLED -> fulfillment.setCancelledAt(now);
            case NEW -> {}
        }
        fulfillmentRepository.saveAndFlush(fulfillment);

        StringBuilder meta = new StringBuilder()
                .append("shopId=").append(shop.getId())
                .append(",salesEntryId=").append(salesEntryId)
                .append(",from=").append(previous)
                .append(",to=").append(targetStatus)
                .append(",actorUserId=").append(actor.getId())
                .append(",timestamp=").append(now);
        if (targetStatus == ExternalPrepStatus.CANCELLED && reason != null) {
            meta.append(",reason=").append(reason);
        }
        activityLoggerService.logActivitySync(
                actor.getId(),
                shop.getId(),
                "EXTERNAL_ORDER_PREP_STATUS_UPDATED",
                "SALES_ENTRY",
                salesEntryId,
                meta.toString()
        );

        return buildResponse(entry, shop.getId(), resolveOrderEntryMode(entry, shop.getId()));
    }

    private ExternalPrepStatus parseOptionalPrepStatus(String raw) {
        String val = blankToNull(raw);
        if (val == null) {
            return null;
        }
        return parseRequiredPrepStatus(val);
    }

    private ExternalPrepStatus parseRequiredPrepStatus(String raw) {
        String val = blankToNull(raw);
        if (val == null) {
            throw new IllegalArgumentException("prepStatus is required");
        }
        try {
            return ExternalPrepStatus.valueOf(val.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unsupported prepStatus: " + val);
        }
    }

    @Transactional
    public ExternalOrderResponse createManualExternalOrder(Long ownerUserId, CreateExternalOrderRequest request) {
        Shop shop = shopAccessValidator.getValidShopForOwner(ownerUserId);
        User actor = userRepository.findById(ownerUserId)
                .orElseThrow(() -> new IllegalArgumentException("Authenticated user not found"));

        String idempotencyKey = blankToNull(request.idempotencyKey());
        String channel = normalizeChannel(request.sourceChannel());
        String orderEntryMode = normalizeOrderEntryMode(request.orderEntryMode());
        String externalReference = blankToNull(request.externalReference());

        if (idempotencyKey != null) {
            Optional<SalesEntry> existing = salesEntryRepository
                    .findByShopIdAndIdempotencyKey(shop.getId(), idempotencyKey);
            if (existing.isPresent()) {
                verifyIdempotentPayloadMatches(existing.get(), shop, request, channel, orderEntryMode, externalReference);
                return buildResponse(existing.get(), shop.getId(), orderEntryMode);
            }
        }

        if (externalReference != null && salesEntryRepository
                .findByShopIdAndSourceChannelAndExternalReference(shop.getId(), channel, externalReference)
                .isPresent()) {
            throw new DuplicateResourceException(
                    "External reference already exists for channel " + channel + ": " + externalReference);
        }

        BigDecimal orderDiscount = validateMoney(request.discountAmount(), "discountAmount", true, false);
        BigDecimal taxAmount = request.taxAmount() != null
                ? validateMoney(request.taxAmount(), "taxAmount", false, false)
                : null;
        BigDecimal deliveryCharge = validateMoney(request.deliveryCharge(), "deliveryCharge", true, false);
        BigDecimal platformFee = validateMoney(request.platformFeeAmount(), "platformFeeAmount", true, false);
        BigDecimal gatewayFee = validateMoney(request.gatewayFeeAmount(), "gatewayFeeAmount", true, false);

        List<ExternalOrderItemRequest> items = request.items() != null ? request.items() : List.of();
        if ("QUICK_TOTAL".equals(orderEntryMode) && !items.isEmpty()) {
            throw new IllegalArgumentException("QUICK_TOTAL order must not contain item rows");
        }
        if (("ITEMIZED_CATALOG".equals(orderEntryMode) || "ITEMIZED_CUSTOM".equals(orderEntryMode)) && items.isEmpty()) {
            throw new IllegalArgumentException(orderEntryMode + " order requires at least one item");
        }

        Instant saleDate = request.saleDate() != null ? request.saleDate() : Instant.now();

        SalesEntry entry = new SalesEntry();
        entry.setShop(shop);
        entry.setSourceChannel(channel);
        entry.setEntryMode("QUICK_TOTAL".equals(orderEntryMode) ? "QUICK_TOTAL" : "ITEM_WISE");
        entry.setExternalReference(externalReference);
        entry.setIdempotencyKey(idempotencyKey);
        entry.setSaleDate(saleDate);
        entry.setStatus("RECORDED");
        entry.setCustomerName(blankToNull(request.customerName()));
        entry.setCustomerPhone(blankToNull(request.customerPhone()));
        entry.setTaxAmount(taxAmount);
        entry.setDeliveryCharge(deliveryCharge);
        entry.setPlatformFeeAmount(platformFee);
        entry.setGatewayFeeAmount(gatewayFee);
        entry.setRefundAmount(BigDecimal.ZERO);
        entry.setActualSettlementAmount(BigDecimal.ZERO);
        entry.setCurrency("INR");
        entry.setCreatedByUser(actor);

        if ("QUICK_TOTAL".equals(orderEntryMode)) {
            BigDecimal gross = validateMoney(request.grossAmount(), "grossAmount", false, true);
            if (orderDiscount.compareTo(gross) > 0) {
                throw new IllegalArgumentException("Discount cannot exceed gross amount");
            }
            entry.setGrossAmount(gross);
            entry.setDiscountAmount(orderDiscount);
            entry = salesEntryRepository.saveAndFlush(entry);
        } else {
            entry.setGrossAmount(BigDecimal.ZERO);
            entry.setDiscountAmount(BigDecimal.ZERO);
            entry = salesEntryRepository.saveAndFlush(entry);

            BigDecimal totalGross = BigDecimal.ZERO;
            BigDecimal totalItemDiscount = BigDecimal.ZERO;

            for (ExternalOrderItemRequest itemReq : items) {
                SalesEntryItem snapshot = "ITEMIZED_CATALOG".equals(orderEntryMode)
                        ? buildCatalogItem(shop, entry, itemReq)
                        : buildCustomItem(shop, entry, itemReq);
                salesEntryItemRepository.saveAndFlush(snapshot);

                BigDecimal lineGross = snapshot.getUnitPrice().multiply(BigDecimal.valueOf(snapshot.getQuantity()));
                totalGross = totalGross.add(lineGross);
                totalItemDiscount = totalItemDiscount.add(snapshot.getDiscountAmount());
            }

            BigDecimal combinedDiscount = totalItemDiscount.add(orderDiscount);
            if (combinedDiscount.compareTo(totalGross) > 0) {
                throw new IllegalArgumentException("Total discount cannot exceed gross amount");
            }
            entry.setGrossAmount(totalGross);
            entry.setDiscountAmount(combinedDiscount);
            entry = salesEntryRepository.saveAndFlush(entry);
        }

        BigDecimal customerPayable = entry.getGrossAmount()
                .subtract(entry.getDiscountAmount())
                .add(entry.getDeliveryCharge())
                .add(nonNull(entry.getTaxAmount()));

        List<ExternalOrderCollectionRequest> colReqs = request.collections() != null ? request.collections() : List.of();
        BigDecimal totalCollected = BigDecimal.ZERO;
        List<SalesEntryCollection> createdCols = new ArrayList<>();
        for (ExternalOrderCollectionRequest colReq : colReqs) {
            BigDecimal amount = validateMoney(colReq.amount(), "collection.amount", false, false);
            if (amount.compareTo(BigDecimal.ZERO) == 0) {
                continue; // Do not create a collection record when collected amount is zero
            }
            totalCollected = totalCollected.add(amount);
            if (totalCollected.compareTo(customerPayable) > 0) {
                throw new IllegalArgumentException("Collected amount cannot exceed customer payable");
            }

            String paymentMethod = normalizePaymentMethod(colReq.paymentMethod());
            String collectionSource = resolveCollectionSource(colReq.collectionSource(), channel);

            SalesEntryCollection col = new SalesEntryCollection();
            col.setShop(shop);
            col.setSalesEntry(entry);
            col.setPaymentMethod(paymentMethod);
            col.setCollectionSource(collectionSource);
            if ("ZOMATO".equals(collectionSource) || "SWIGGY".equals(collectionSource)) {
                col.setSettlementProvider(collectionSource);
            }
            col.setAmount(amount);
            col.setPaymentReference(blankToNull(colReq.paymentReference()));
            col.setCollectedAt(saleDate);
            col.setIdempotencyKey(blankToNull(colReq.idempotencyKey()));
            col.setRecordedByUser(actor);
            createdCols.add(salesEntryCollectionRepository.saveAndFlush(col));
        }

        boolean hasAgg = salesLedgerService.calculateAggregatorCollected(createdCols).compareTo(BigDecimal.ZERO) > 0;
        boolean hasCard = salesLedgerService.calculateCardAcquirerCollected(createdCols).compareTo(BigDecimal.ZERO) > 0;
        if (platformFee.compareTo(BigDecimal.ZERO) == 0 && gatewayFee.compareTo(BigDecimal.ZERO) == 0) {
            entry.setFeeAttributionStatus("EXPLICIT");
        } else if (hasAgg && !hasCard) {
            entry.setAggregatorPlatformFeeAmount(platformFee);
            entry.setAggregatorGatewayFeeAmount(gatewayFee);
            entry.setCardAcquirerFeeAmount(BigDecimal.ZERO);
            entry.setFeeAttributionStatus("EXPLICIT");
        } else if (hasCard && !hasAgg) {
            entry.setAggregatorPlatformFeeAmount(BigDecimal.ZERO);
            entry.setAggregatorGatewayFeeAmount(BigDecimal.ZERO);
            entry.setCardAcquirerFeeAmount(platformFee.add(gatewayFee));
            entry.setFeeAttributionStatus("EXPLICIT");
        } else {
            throw new IllegalArgumentException(
                    "Ambiguous fee attribution on mixed-category or non-settlement external order");
        }

        entry.setCollectedAmount(totalCollected);
        salesLedgerService.recomputeProjections(entry);
        entry = salesEntryRepository.saveAndFlush(entry);

        ExternalOrderFulfillment fulfillment = new ExternalOrderFulfillment();
        fulfillment.setShop(shop);
        fulfillment.setSalesEntry(entry);
        fulfillment.setPrepStatus(ExternalPrepStatus.NEW);
        fulfillment.setFulfillmentType(blankToNull(request.fulfillmentType()));
        fulfillment.setExternalPlatformStatus(blankToNull(request.externalPlatformStatus()));
        fulfillment.setNotes(blankToNull(request.notes()));
        fulfillment.setUpdatedByUser(actor);
        fulfillmentRepository.saveAndFlush(fulfillment);

        activityLoggerService.logActivity(
                actor.getId(),
                shop.getId(),
                "MANUAL_EXTERNAL_ORDER_CREATED",
                "SALES_ENTRY",
                entry.getId(),
                "channel=" + channel + ",mode=" + orderEntryMode + ",payable=" + customerPayable
        );

        return buildResponse(entry, shop.getId(), orderEntryMode);
    }

    private SalesEntryItem buildCatalogItem(Shop shop, SalesEntry entry, ExternalOrderItemRequest req) {
        if (req.productId() == null) {
            throw new IllegalArgumentException("productId is required for ITEMIZED_CATALOG items");
        }
        if (req.quantity() <= 0) {
            throw new IllegalArgumentException("Item quantity must be greater than zero");
        }
        BigDecimal itemDiscount = validateMoney(req.discountAmount(), "item.discountAmount", true, false);

        Product product = productRepository.findById(req.productId())
                .orElseThrow(() -> new IllegalArgumentException("Product not found: " + req.productId()));
        if (!product.getShop().getId().equals(shop.getId())) {
            throw new IllegalArgumentException("Product does not belong to authenticated shop: " + req.productId());
        }

        BigDecimal baseUnitPrice = nonNull(product.getPrice());
        String variantName = null;
        if (req.variantId() != null) {
            ProductVariant variant = productVariantRepository.findById(req.variantId())
                    .orElseThrow(() -> new IllegalArgumentException("Variant not found: " + req.variantId()));
            if (!variant.getProduct().getId().equals(product.getId())) {
                throw new IllegalArgumentException("Variant does not belong to product: " + req.variantId());
            }
            baseUnitPrice = nonNull(variant.getPrice());
            variantName = variant.getName();
        }

        BigDecimal addonsUnitTotal = BigDecimal.ZERO;
        StringBuilder addonsJson = new StringBuilder("[");
        if (req.addonIds() != null && !req.addonIds().isEmpty()) {
            for (int i = 0; i < req.addonIds().size(); i++) {
                Long addonId = req.addonIds().get(i);
                ProductAddon addon = productAddonRepository.findById(addonId)
                        .orElseThrow(() -> new IllegalArgumentException("Add-on not found: " + addonId));
                if (!addon.getProduct().getId().equals(product.getId())) {
                    throw new IllegalArgumentException("Add-on does not belong to product: " + addonId);
                }
                BigDecimal addonPrice = nonNull(addon.getPrice());
                addonsUnitTotal = addonsUnitTotal.add(addonPrice);
                if (i > 0) addonsJson.append(",");
                addonsJson.append("{\"name\":\"")
                        .append(addon.getName().replace("\"", "\\\""))
                        .append("\",\"price\":")
                        .append(addonPrice)
                        .append("}");
            }
        }
        addonsJson.append("]");

        BigDecimal unitPrice = baseUnitPrice.add(addonsUnitTotal);
        BigDecimal lineGross = unitPrice.multiply(BigDecimal.valueOf(req.quantity()));
        if (itemDiscount.compareTo(lineGross) > 0) {
            throw new IllegalArgumentException("Item discount cannot exceed line gross");
        }

        SalesEntryItem item = new SalesEntryItem();
        item.setShop(shop);
        item.setSalesEntry(entry);
        item.setProductId(product.getId());
        item.setVariantId(req.variantId());
        item.setProductNameSnapshot(product.getName());
        item.setVariantNameSnapshot(variantName);
        item.setAddonsSnapshot(addonsJson.toString());
        item.setQuantity(req.quantity());
        item.setUnitPrice(unitPrice);
        item.setDiscountAmount(itemDiscount);
        item.setLineTotal(lineGross.subtract(itemDiscount));
        return item;
    }

    private SalesEntryItem buildCustomItem(Shop shop, SalesEntry entry, ExternalOrderItemRequest req) {
        if (req.productId() != null || req.variantId() != null || (req.addonIds() != null && !req.addonIds().isEmpty())) {
            throw new IllegalArgumentException("ITEMIZED_CUSTOM items cannot reference catalog product, variant, or add-on IDs");
        }
        String customName = blankToNull(req.customItemName());
        if (customName == null) {
            throw new IllegalArgumentException("customItemName is required for ITEMIZED_CUSTOM items");
        }
        if (req.quantity() <= 0) {
            throw new IllegalArgumentException("Item quantity must be greater than zero");
        }
        BigDecimal unitPrice = validateMoney(req.unitPrice(), "item.unitPrice", false, false);
        BigDecimal itemDiscount = validateMoney(req.discountAmount(), "item.discountAmount", true, false);
        BigDecimal lineGross = unitPrice.multiply(BigDecimal.valueOf(req.quantity()));
        if (itemDiscount.compareTo(lineGross) > 0) {
            throw new IllegalArgumentException("Item discount cannot exceed line gross");
        }

        SalesEntryItem item = new SalesEntryItem();
        item.setShop(shop);
        item.setSalesEntry(entry);
        item.setProductId(null);
        item.setVariantId(null);
        item.setProductNameSnapshot(customName);
        item.setVariantNameSnapshot(null);
        item.setAddonsSnapshot("[]");
        item.setQuantity(req.quantity());
        item.setUnitPrice(unitPrice);
        item.setDiscountAmount(itemDiscount);
        item.setLineTotal(lineGross.subtract(itemDiscount));
        return item;
    }

    private String normalizeChannel(String raw) {
        String normalized = blankToNull(raw);
        if (normalized == null) {
            throw new IllegalArgumentException("sourceChannel is required");
        }
        normalized = normalized.toUpperCase(Locale.ROOT);
        if (!SUPPORTED_CHANNELS.contains(normalized)) {
            throw new IllegalArgumentException("Unsupported external sales channel: " + normalized);
        }
        return normalized;
    }

    private String normalizeOrderEntryMode(String raw) {
        String normalized = blankToNull(raw);
        if (normalized == null) {
            throw new IllegalArgumentException("orderEntryMode is required");
        }
        normalized = normalized.toUpperCase(Locale.ROOT);
        if (!Set.of("ITEMIZED_CATALOG", "ITEMIZED_CUSTOM", "QUICK_TOTAL").contains(normalized)) {
            throw new IllegalArgumentException("Unsupported orderEntryMode: " + normalized);
        }
        return normalized;
    }

    private String normalizePaymentMethod(String raw) {
        String normalized = blankToNull(raw);
        if (normalized == null) {
            throw new IllegalArgumentException("paymentMethod is required");
        }
        normalized = normalized.toUpperCase(Locale.ROOT);
        if (!VALID_PAYMENT_METHODS.contains(normalized)) {
            throw new IllegalArgumentException("Unsupported paymentMethod: " + normalized);
        }
        return normalized;
    }

    private String resolveCollectionSource(String rawSource, String channel) {
        String source = blankToNull(rawSource);
        if (source == null) {
            return switch (channel) {
                case "ZOMATO" -> "ZOMATO";
                case "SWIGGY" -> "SWIGGY";
                default -> "BAKERY_DIRECT";
            };
        }
        source = source.toUpperCase(Locale.ROOT);
        if (!VALID_COLLECTION_SOURCES.contains(source)) {
            throw new IllegalArgumentException("Unsupported collectionSource: " + source);
        }
        if (("ZOMATO".equals(channel) || "SWIGGY".equals(channel)) && "BAKERY_DIRECT".equals(source)) {
            throw new IllegalArgumentException(channel + " collections cannot be classified as BAKERY_DIRECT");
        }
        return source;
    }

    private BigDecimal validateMoney(BigDecimal val, String field, boolean defaultZero, boolean requirePositive) {
        if (val == null) {
            if (defaultZero) {
                return BigDecimal.ZERO;
            }
            throw new IllegalArgumentException(field + " is required");
        }
        if (val.scale() > 2) {
            throw new IllegalArgumentException(field + " cannot have more than 2 decimal places");
        }
        if (requirePositive && val.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException(field + " must be greater than zero");
        }
        if (!requirePositive && val.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException(field + " cannot be negative");
        }
        return val;
    }

    private String resolveOrderEntryMode(SalesEntry entry, Long shopId) {
        if ("QUICK_TOTAL".equalsIgnoreCase(entry.getEntryMode())) {
            return "QUICK_TOTAL";
        }
        List<SalesEntryItem> items = salesEntryItemRepository.findBySalesEntryIdAndShopIdOrderByIdAsc(entry.getId(), shopId);
        boolean hasCatalog = items.stream().anyMatch(i -> i.getProductId() != null);
        return hasCatalog ? "ITEMIZED_CATALOG" : "ITEMIZED_CUSTOM";
    }

    private ExternalOrderResponse buildResponse(SalesEntry entry, Long shopId, String orderEntryMode) {
        List<ExternalOrderItemDTO> itemDtos = salesEntryItemRepository
                .findBySalesEntryIdAndShopIdOrderByIdAsc(entry.getId(), shopId)
                .stream()
                .map(i -> new ExternalOrderItemDTO(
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

        List<ExternalOrderCollectionDTO> colDtos = salesEntryCollectionRepository
                .findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(entry.getId(), shopId)
                .stream()
                .map(c -> new ExternalOrderCollectionDTO(
                        c.getId(),
                        c.getCollectionSource(),
                        c.getSettlementProvider(),
                        c.getPaymentMethod(),
                        c.getAmount(),
                        c.getPaymentReference(),
                        c.getCollectedAt(),
                        c.getIdempotencyKey()
                ))
                .toList();

        ExternalOrderFulfillmentDTO fulfillmentDto = fulfillmentRepository
                .findBySalesEntryIdAndShopId(entry.getId(), shopId)
                .map(f -> new ExternalOrderFulfillmentDTO(
                        f.getId(),
                        f.getPrepStatus(),
                        f.getFulfillmentType(),
                        f.getExternalPlatformStatus(),
                        f.getNotes(),
                        f.getAcceptedAt(),
                        f.getPreparingAt(),
                        f.getReadyAt(),
                        f.getCompletedAt(),
                        f.getCancelledAt(),
                        f.getCreatedAt(),
                        f.getUpdatedAt()
                ))
                .orElse(null);

        BigDecimal customerPayable = nonNull(entry.getGrossAmount())
                .subtract(nonNull(entry.getDiscountAmount()))
                .add(nonNull(entry.getDeliveryCharge()))
                .add(nonNull(entry.getTaxAmount()));

        return new ExternalOrderResponse(
                entry.getId(),
                entry.getSourceChannel(),
                orderEntryMode,
                entry.getEntryMode(),
                entry.getExternalReference(),
                entry.getSaleDate(),
                entry.getStatus(),
                entry.getCustomerName(),
                entry.getCustomerPhone(),
                nonNull(entry.getGrossAmount()),
                nonNull(entry.getDiscountAmount()),
                entry.getTaxAmount(),
                nonNull(entry.getDeliveryCharge()),
                customerPayable,
                nonNull(entry.getPlatformFeeAmount()),
                nonNull(entry.getGatewayFeeAmount()),
                nonNull(entry.getNetRevenue()),
                nonNull(entry.getCollectedAmount()),
                nonNull(entry.getExpectedSettlementAmount()),
                nonNull(entry.getBakeryDirectCollected()),
                nonNull(entry.getAggregatorCollected()),
                nonNull(entry.getCardAcquirerCollected()),
                nonNull(entry.getExpectedAggregatorSettlement()),
                nonNull(entry.getExpectedCardAcquirerSettlement()),
                entry.getCurrency(),
                fulfillmentDto,
                itemDtos,
                colDtos
        );
    }

    private void verifyIdempotentPayloadMatches(
            SalesEntry existing,
            Shop shop,
            CreateExternalOrderRequest request,
            String channel,
            String orderEntryMode,
            String externalReference
    ) {
        if (!Objects.equals(channel, existing.getSourceChannel())) {
            throw conflictIdempotency("sourceChannel");
        }
        if (!Objects.equals(orderEntryMode, resolveOrderEntryMode(existing, shop.getId()))) {
            throw conflictIdempotency("orderEntryMode");
        }
        if (!Objects.equals(externalReference, existing.getExternalReference())) {
            throw conflictIdempotency("externalReference");
        }
        if (request.saleDate() != null && existing.getSaleDate() != null
                && !request.saleDate().truncatedTo(ChronoUnit.MILLIS)
                        .equals(existing.getSaleDate().truncatedTo(ChronoUnit.MILLIS))) {
            throw conflictIdempotency("saleDate");
        }
        if (!Objects.equals(blankToNull(request.customerName()), existing.getCustomerName())
                || !Objects.equals(blankToNull(request.customerPhone()), existing.getCustomerPhone())) {
            throw conflictIdempotency("customerInfo");
        }

        BigDecimal orderDiscount = validateMoney(request.discountAmount(), "discountAmount", true, false);
        BigDecimal taxAmount = request.taxAmount() != null
                ? validateMoney(request.taxAmount(), "taxAmount", false, false)
                : null;
        BigDecimal deliveryCharge = validateMoney(request.deliveryCharge(), "deliveryCharge", true, false);
        BigDecimal platformFee = validateMoney(request.platformFeeAmount(), "platformFeeAmount", true, false);
        BigDecimal gatewayFee = validateMoney(request.gatewayFeeAmount(), "gatewayFeeAmount", true, false);

        if ((taxAmount == null) != (existing.getTaxAmount() == null)
                || (taxAmount != null && taxAmount.compareTo(existing.getTaxAmount()) != 0)) {
            throw conflictIdempotency("taxAmount");
        }
        if (!moneyEquals(deliveryCharge, existing.getDeliveryCharge())
                || !moneyEquals(platformFee, existing.getPlatformFeeAmount())
                || !moneyEquals(gatewayFee, existing.getGatewayFeeAmount())) {
            throw conflictIdempotency("feesOrDelivery");
        }

        List<ExternalOrderItemRequest> reqItems = request.items() != null ? request.items() : List.of();
        if ("QUICK_TOTAL".equals(orderEntryMode)) {
            if (!reqItems.isEmpty()) {
                throw conflictIdempotency("items");
            }
            BigDecimal gross = validateMoney(request.grossAmount(), "grossAmount", false, true);
            if (!moneyEquals(gross, existing.getGrossAmount())
                    || !moneyEquals(orderDiscount, existing.getDiscountAmount())) {
                throw conflictIdempotency("amounts");
            }
        } else {
            if (reqItems.isEmpty()) {
                throw conflictIdempotency("items");
            }
            List<SalesEntryItem> persistedItems = salesEntryItemRepository
                    .findBySalesEntryIdAndShopIdOrderByIdAsc(existing.getId(), shop.getId());
            if (reqItems.size() != persistedItems.size()) {
                throw conflictIdempotency("items");
            }

            BigDecimal totalGross = BigDecimal.ZERO;
            BigDecimal totalItemDiscount = BigDecimal.ZERO;
            for (int i = 0; i < reqItems.size(); i++) {
                SalesEntryItem expectedItem = "ITEMIZED_CATALOG".equals(orderEntryMode)
                        ? buildCatalogItem(shop, existing, reqItems.get(i))
                        : buildCustomItem(shop, existing, reqItems.get(i));
                SalesEntryItem actualItem = persistedItems.get(i);
                if (!Objects.equals(expectedItem.getProductId(), actualItem.getProductId())
                        || !Objects.equals(expectedItem.getVariantId(), actualItem.getVariantId())
                        || !Objects.equals(expectedItem.getProductNameSnapshot(), actualItem.getProductNameSnapshot())
                        || !Objects.equals(expectedItem.getVariantNameSnapshot(), actualItem.getVariantNameSnapshot())
                        || !Objects.equals(expectedItem.getAddonsSnapshot(), actualItem.getAddonsSnapshot())
                        || !Objects.equals(expectedItem.getQuantity(), actualItem.getQuantity())
                        || !moneyEquals(expectedItem.getUnitPrice(), actualItem.getUnitPrice())
                        || !moneyEquals(expectedItem.getDiscountAmount(), actualItem.getDiscountAmount())
                        || !moneyEquals(expectedItem.getLineTotal(), actualItem.getLineTotal())) {
                    throw conflictIdempotency("items");
                }
                BigDecimal lineGross = expectedItem.getUnitPrice()
                        .multiply(BigDecimal.valueOf(expectedItem.getQuantity()));
                totalGross = totalGross.add(lineGross);
                totalItemDiscount = totalItemDiscount.add(expectedItem.getDiscountAmount());
            }

            BigDecimal combinedDiscount = totalItemDiscount.add(orderDiscount);
            if (!moneyEquals(totalGross, existing.getGrossAmount())
                    || !moneyEquals(combinedDiscount, existing.getDiscountAmount())) {
                throw conflictIdempotency("amounts");
            }
        }

        List<ExternalOrderCollectionRequest> nonZeroCols = (request.collections() != null ? request.collections() : List.<ExternalOrderCollectionRequest>of())
                .stream()
                .filter(c -> validateMoney(c.amount(), "collection.amount", false, false).compareTo(BigDecimal.ZERO) > 0)
                .toList();
        List<SalesEntryCollection> persistedCols = salesEntryCollectionRepository
                .findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(existing.getId(), shop.getId());
        if (nonZeroCols.size() != persistedCols.size()) {
            throw conflictIdempotency("collections");
        }
        for (int i = 0; i < nonZeroCols.size(); i++) {
            ExternalOrderCollectionRequest reqCol = nonZeroCols.get(i);
            SalesEntryCollection actCol = persistedCols.get(i);
            String reqMethod = normalizePaymentMethod(reqCol.paymentMethod());
            String reqSource = resolveCollectionSource(reqCol.collectionSource(), channel);
            String reqProvider = ("ZOMATO".equals(reqSource) || "SWIGGY".equals(reqSource)) ? reqSource : null;
            if (!Objects.equals(reqSource, actCol.getCollectionSource())
                    || !Objects.equals(reqProvider, actCol.getSettlementProvider())
                    || !Objects.equals(reqMethod, actCol.getPaymentMethod())
                    || !moneyEquals(reqCol.amount(), actCol.getAmount())
                    || !Objects.equals(blankToNull(reqCol.paymentReference()), actCol.getPaymentReference())) {
                throw conflictIdempotency("collections");
            }
        }

        Optional<ExternalOrderFulfillment> fulfillmentOpt = fulfillmentRepository
                .findBySalesEntryIdAndShopId(existing.getId(), shop.getId());
        if (fulfillmentOpt.isPresent()) {
            ExternalOrderFulfillment f = fulfillmentOpt.get();
            if (!Objects.equals(blankToNull(request.notes()), f.getNotes())
                    || !Objects.equals(blankToNull(request.fulfillmentType()), f.getFulfillmentType())
                    || !Objects.equals(blankToNull(request.externalPlatformStatus()), f.getExternalPlatformStatus())) {
                throw conflictIdempotency("fulfillment");
            }
        }
    }

    private DuplicateResourceException conflictIdempotency(String field) {
        return new DuplicateResourceException(
                "Idempotency key has already been used with a different " + field);
    }

    private boolean moneyEquals(BigDecimal a, BigDecimal b) {
        return nonNull(a).compareTo(nonNull(b)) == 0;
    }

    private String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    private BigDecimal nonNull(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }
}
