package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.exception.DuplicateResourceException;
import com.cakeplatform.api.exception.ResourceNotFoundException;
import com.cakeplatform.api.modules.audit.ActivityLoggerService;
import com.cakeplatform.api.modules.salesledger.ExternalSalesCsvParser.ParsedRowResult;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ConfirmImportRequest;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ConfirmImportResponse;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ConfirmImportRowDTO;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ImportBatchDetailResponse;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ImportBatchRowDetailDTO;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ImportBatchSummaryDTO;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ImportPreviewResponse;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ImportPreviewRowDTO;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ParsedRefundRowPayload;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ParsedSaleRowPayload;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.service.OperatingHoursService;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class ExternalSalesImportService {

    public static final Set<String> SUPPORTED_IMPORT_CHANNELS = Set.of(
            "ZOMATO", "SWIGGY", "WHATSAPP", "PHONE", "WALK_IN", "OTHER"
    );

    private final ShopAccessValidator shopAccessValidator;
    private final UserRepository userRepository;
    private final OperatingHoursService operatingHoursService;
    private final ExternalSalesCsvParser csvParser;
    private final SalesEntryRepository salesEntryRepository;
    private final SalesEntryCollectionRepository salesEntryCollectionRepository;
    private final SalesLedgerAdjustmentRepository adjustmentRepository;
    private final SalesLedgerService salesLedgerService;
    private final SalesImportBatchRepository batchRepository;
    private final SalesImportRowRepository rowRepository;
    private final ActivityLoggerService activityLoggerService;
    private final PlatformTransactionManager transactionManager;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<ImportBatchSummaryDTO> listImportBatches(
            Long ownerUserId,
            int page,
            int size,
            String rawImportType,
            String rawStatus,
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
        SalesImportType importType = (rawImportType != null && !rawImportType.isBlank())
                ? parseImportType(rawImportType)
                : null;
        SalesImportBatchStatus batchStatus = null;
        if (rawStatus != null && !rawStatus.isBlank()) {
            try {
                batchStatus = SalesImportBatchStatus.valueOf(rawStatus.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Unsupported batch status: " + rawStatus);
            }
        }
        String channel = (rawChannel != null && !rawChannel.isBlank())
                ? normalizeSourceChannel(rawChannel)
                : null;

        final SalesImportType filterType = importType;
        final SalesImportBatchStatus filterStatus = batchStatus;
        final String filterChannel = channel;

        org.springframework.data.jpa.domain.Specification<SalesImportBatch> spec = (root, query, cb) -> {
            List<jakarta.persistence.criteria.Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("shop").get("id"), shop.getId()));
            if (filterType != null) {
                predicates.add(cb.equal(root.get("importType"), filterType));
            }
            if (filterStatus != null) {
                predicates.add(cb.equal(root.get("status"), filterStatus));
            }
            if (filterChannel != null) {
                predicates.add(cb.equal(root.get("sourceChannel"), filterChannel));
            }
            if (fromDate != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), fromDate));
            }
            if (toDate != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), toDate));
            }
            return cb.and(predicates.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };

        org.springframework.data.domain.PageRequest pageable = org.springframework.data.domain.PageRequest.of(
                page,
                size,
                org.springframework.data.domain.Sort.by(
                        org.springframework.data.domain.Sort.Order.desc("createdAt"),
                        org.springframework.data.domain.Sort.Order.desc("id")
                )
        );

        return batchRepository.findAll(spec, pageable).map(this::toBatchSummaryDto);
    }

    @Transactional(readOnly = true)
    public ImportBatchDetailResponse getImportBatchDetail(Long ownerUserId, Long batchId) {
        Shop shop = shopAccessValidator.getValidShopForOwner(ownerUserId);
        SalesImportBatch batch = batchRepository.findByIdAndShopId(batchId, shop.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Import batch not found"));

        List<SalesImportRow> rows = rowRepository.findByBatchIdAndShopIdOrderByRowNumberAsc(batchId, shop.getId());
        List<ImportBatchRowDetailDTO> rowDtos = rows.stream()
                .map(r -> toBatchRowDetailDto(r, batch.getImportType()))
                .toList();

        return new ImportBatchDetailResponse(toBatchSummaryDto(batch), rowDtos);
    }

    private ImportBatchSummaryDTO toBatchSummaryDto(SalesImportBatch batch) {
        return new ImportBatchSummaryDTO(
                batch.getId(),
                batch.getImportType(),
                batch.getSourceChannel(),
                batch.getFileName(),
                batch.getStatus(),
                batch.getTotalRows(),
                batch.getPreviewValidRows(),
                batch.getPreviewDuplicateRows(),
                batch.getPreviewInvalidRows(),
                batch.getImportedRows(),
                batch.getSkippedRows(),
                batch.getFailedRows(),
                batch.getCreatedAt(),
                batch.getConfirmedAt(),
                batch.getExpiresAt()
        );
    }

    private ImportBatchRowDetailDTO toBatchRowDetailDto(SalesImportRow row, SalesImportType importType) {
        Long salesEntryId = row.getSalesEntry() != null ? row.getSalesEntry().getId() : null;
        Long adjustmentId = row.getAdjustment() != null ? row.getAdjustment().getId() : null;
        BigDecimal grossAmount = row.getSalesEntry() != null ? row.getSalesEntry().getGrossAmount() : null;
        BigDecimal collectedAmount = row.getSalesEntry() != null ? row.getSalesEntry().getCollectedAmount() : null;
        BigDecimal refundAmount = row.getAdjustment() != null ? row.getAdjustment().getAmount() : null;
        String externalRefundReference = row.getAdjustment() != null ? row.getAdjustment().getExternalRefundReference() : null;

        if (row.getParsedPayloadJson() != null && !row.getParsedPayloadJson().isBlank()) {
            try {
                if (importType == SalesImportType.REFUNDS) {
                    ParsedRefundRowPayload p = objectMapper.readValue(row.getParsedPayloadJson(), ParsedRefundRowPayload.class);
                    if (refundAmount == null) refundAmount = p.refundAmount();
                    if (externalRefundReference == null) externalRefundReference = p.externalRefundReference();
                } else {
                    ParsedSaleRowPayload p = objectMapper.readValue(row.getParsedPayloadJson(), ParsedSaleRowPayload.class);
                    if (grossAmount == null) grossAmount = p.grossAmount();
                    if (collectedAmount == null) collectedAmount = p.collectedAmount();
                }
            } catch (JsonProcessingException ignored) {}
        }

        return new ImportBatchRowDetailDTO(
                row.getRowNumber(),
                row.getExternalReference(),
                row.getValidationStatus(),
                row.getErrorMessage(),
                salesEntryId,
                adjustmentId,
                grossAmount,
                collectedAmount,
                refundAmount,
                externalRefundReference
        );
    }

    public String getTemplateCsv(String rawType) {
        SalesImportType type = parseImportType(rawType);
        return csvParser.generateTemplateCsv(type);
    }

    @Transactional
    public ImportPreviewResponse previewImport(
            Long ownerUserId,
            MultipartFile file,
            String rawSourceChannel,
            String rawImportType
    ) {
        Shop shop = shopAccessValidator.getValidShopForOwner(ownerUserId);
        User actor = userRepository.findById(ownerUserId)
                .orElseThrow(() -> new IllegalArgumentException("Authenticated user not found"));

        String channel = normalizeSourceChannel(rawSourceChannel);
        SalesImportType importType = parseImportType(rawImportType);

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded CSV file is empty");
        }
        if (file.getSize() > ExternalSalesCsvParser.MAX_FILE_SIZE_BYTES) {
            throw new IllegalArgumentException("CSV file exceeds maximum allowed size of 5 MB");
        }

        byte[] fileBytes;
        try {
            fileBytes = file.getBytes();
        } catch (IOException ex) {
            throw new IllegalArgumentException("Unable to read uploaded CSV file");
        }

        Instant now = Instant.now();
        ZoneId shopZone = operatingHoursService.resolveZoneId(shop.getTimezone());
        List<ParsedRowResult> parsedRows = csvParser.parse(fileBytes, importType, channel, shopZone, now);

        List<RowOutcome> finalRows = resolveExistingDuplicates(shop.getId(), channel, importType, parsedRows);

        int totalRows = finalRows.size();
        int validCount = 0;
        int duplicateCount = 0;
        int invalidCount = 0;
        for (RowOutcome r : finalRows) {
            if (r.status() == SalesImportRowStatus.VALID) {
                validCount++;
            } else if (r.status() == SalesImportRowStatus.DUPLICATE_IN_FILE
                    || r.status() == SalesImportRowStatus.DUPLICATE_EXISTING) {
                duplicateCount++;
            } else {
                invalidCount++;
            }
        }

        SalesImportBatch batch = new SalesImportBatch();
        batch.setShop(shop);
        batch.setSourceChannel(channel);
        batch.setImportType(importType);
        batch.setFileName(sanitizeFileName(file.getOriginalFilename()));
        batch.setFileSha256(sha256Hex(fileBytes));
        batch.setStatus(SalesImportBatchStatus.PREVIEW);
        batch.setTotalRows(totalRows);
        batch.setPreviewValidRows(validCount);
        batch.setPreviewDuplicateRows(duplicateCount);
        batch.setPreviewInvalidRows(invalidCount);
        batch.setImportedRows(0);
        batch.setSkippedRows(0);
        batch.setFailedRows(0);
        batch.setCreatedByUser(actor);
        batch.setExpiresAt(now.plus(30, ChronoUnit.DAYS));
        batch = batchRepository.saveAndFlush(batch);

        List<SalesImportRow> entitiesToSave = new ArrayList<>(totalRows);
        List<ImportPreviewRowDTO> dtoRows = new ArrayList<>(totalRows);
        for (RowOutcome r : finalRows) {
            SalesImportRow entity = new SalesImportRow();
            entity.setBatch(batch);
            entity.setShop(shop);
            entity.setRowNumber(r.rowNumber());
            entity.setExternalReference(r.externalReference());
            entity.setValidationStatus(r.status());
            entity.setErrorMessage(r.errorMessage());
            entity.setParsedPayloadJson(r.status() == SalesImportRowStatus.VALID ? serializePayload(r.payload()) : null);
            entitiesToSave.add(entity);

            dtoRows.add(new ImportPreviewRowDTO(
                    r.rowNumber(),
                    r.externalReference(),
                    r.status(),
                    r.errorMessage(),
                    r.payload()
            ));
        }
        rowRepository.saveAll(entitiesToSave);

        log.info("[EXTERNAL_IMPORT_PREVIEW] shopId={} batchId={} channel={} type={} total={} valid={} dup={} invalid={}",
                shop.getId(), batch.getId(), channel, importType, totalRows, validCount, duplicateCount, invalidCount);

        return new ImportPreviewResponse(
                batch.getId(),
                batch.getSourceChannel(),
                batch.getImportType(),
                batch.getFileName(),
                batch.getStatus(),
                totalRows,
                validCount,
                duplicateCount,
                invalidCount,
                batch.getExpiresAt(),
                dtoRows
        );
    }

    private List<RowOutcome> resolveExistingDuplicates(
            Long shopId,
            String channel,
            SalesImportType importType,
            List<ParsedRowResult> parsedRows
    ) {
        if (importType == SalesImportType.SALES) {
            Set<String> candidateRefs = new HashSet<>();
            for (ParsedRowResult r : parsedRows) {
                if (r.status() == SalesImportRowStatus.VALID && r.externalReference() != null) {
                    candidateRefs.add(r.externalReference());
                }
            }
            Set<String> existingRefs = candidateRefs.isEmpty()
                    ? Set.of()
                    : new HashSet<>(salesEntryRepository.findExistingExternalReferences(shopId, channel, candidateRefs));

            List<RowOutcome> outcomes = new ArrayList<>(parsedRows.size());
            for (ParsedRowResult r : parsedRows) {
                if (r.status() == SalesImportRowStatus.VALID && existingRefs.contains(r.externalReference())) {
                    outcomes.add(new RowOutcome(
                            r.rowNumber(),
                            r.externalReference(),
                            SalesImportRowStatus.DUPLICATE_EXISTING,
                            "External sale already exists for this shop and channel",
                            null
                    ));
                } else {
                    outcomes.add(new RowOutcome(
                            r.rowNumber(),
                            r.externalReference(),
                            r.status(),
                            r.errorMessage(),
                            r.salePayload()
                    ));
                }
            }
            return outcomes;
        }

        // REFUNDS: check both original sale existence and existing external_refund_reference
        Set<String> origSaleRefs = new HashSet<>();
        Set<String> refundRefs = new HashSet<>();
        for (ParsedRowResult r : parsedRows) {
            if (r.status() == SalesImportRowStatus.VALID) {
                if (r.externalReference() != null) origSaleRefs.add(r.externalReference());
                if (r.externalRefundReference() != null) refundRefs.add(r.externalRefundReference());
            }
        }
        Set<String> existingSaleRefs = origSaleRefs.isEmpty()
                ? Set.of()
                : new HashSet<>(salesEntryRepository.findExistingExternalReferences(shopId, channel, origSaleRefs));
        Set<String> existingRefundRefs = refundRefs.isEmpty()
                ? Set.of()
                : new HashSet<>(adjustmentRepository.findExistingExternalRefundReferences(shopId, refundRefs));

        List<RowOutcome> outcomes = new ArrayList<>(parsedRows.size());
        for (ParsedRowResult r : parsedRows) {
            if (r.status() != SalesImportRowStatus.VALID) {
                outcomes.add(new RowOutcome(
                        r.rowNumber(),
                        r.externalReference(),
                        r.status(),
                        r.errorMessage(),
                        null
                ));
            } else if (!existingSaleRefs.contains(r.externalReference())) {
                outcomes.add(new RowOutcome(
                        r.rowNumber(),
                        r.externalReference(),
                        SalesImportRowStatus.INVALID,
                        "Original external sale not found for this shop and channel",
                        null
                ));
            } else if (existingRefundRefs.contains(r.externalRefundReference())) {
                outcomes.add(new RowOutcome(
                        r.rowNumber(),
                        r.externalReference(),
                        SalesImportRowStatus.DUPLICATE_EXISTING,
                        "External refund reference already exists for this shop",
                        null
                ));
            } else {
                outcomes.add(new RowOutcome(
                        r.rowNumber(),
                        r.externalReference(),
                        SalesImportRowStatus.VALID,
                        null,
                        r.refundPayload()
                ));
            }
        }
        return outcomes;
    }

    private String normalizeSourceChannel(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("sourceChannel is required");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!SUPPORTED_IMPORT_CHANNELS.contains(normalized)) {
            throw new IllegalArgumentException("Unsupported external sales channel: " + normalized);
        }
        return normalized;
    }

    private SalesImportType parseImportType(String raw) {
        if (raw == null || raw.isBlank()) {
            return SalesImportType.SALES;
        }
        try {
            return SalesImportType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unsupported importType. Expected SALES or REFUNDS");
        }
    }

    private String sanitizeFileName(String original) {
        if (original == null || original.isBlank()) {
            return "external-import.csv";
        }
        String base = original.replace('\\', '/');
        int idx = base.lastIndexOf('/');
        if (idx >= 0) {
            base = base.substring(idx + 1);
        }
        base = base.replaceAll("[\\r\\n\\t]", "_").trim();
        if (base.isEmpty()) {
            return "external-import.csv";
        }
        return base.length() > 255 ? base.substring(0, 255) : base;
    }

    private String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private String serializePayload(Object payload) {
        if (payload == null) return null;
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize staged import payload", ex);
        }
    }

    private record RowOutcome(
            int rowNumber,
            String externalReference,
            SalesImportRowStatus status,
            String errorMessage,
            Object payload
    ) {}

    private static final long LEASE_SECONDS = 120L;

    /**
     * Non-transactional orchestrator for confirming a staged import batch.
     * Uses short TransactionTemplate phases so row-level failures never roll back
     * previously committed rows or leave the batch without accurate counts.
     */
    public ConfirmImportResponse confirmImport(
            Long ownerUserId,
            Long batchId,
            ConfirmImportRequest request
    ) {
        String idempotencyKey = normalizeIdempotencyKey(request != null ? request.idempotencyKey() : null);
        String processingToken = UUID.randomUUID().toString();
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);

        ClaimResult claim = txTemplate.execute(status ->
                claimBatchForConfirmation(ownerUserId, batchId, idempotencyKey, processingToken)
        );
        if (claim == null) {
            throw new IllegalStateException("Failed to claim import batch for confirmation");
        }
        if (claim.idempotentResponse() != null) {
            return claim.idempotentResponse();
        }

        for (Long rowId : claim.validRowIds()) {
            try {
                txTemplate.executeWithoutResult(status ->
                        processSingleRow(claim.shopId(), batchId, claim.actorUserId(), rowId, processingToken)
                );
            } catch (RowValidationException | IllegalArgumentException ex) {
                String msg = truncateError(ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
                txTemplate.executeWithoutResult(status ->
                        markRowFailed(claim.shopId(), batchId, rowId, processingToken, msg)
                );
            } catch (DataIntegrityViolationException ex) {
                if (hasTransientCause(ex)) {
                    throw ex;
                }
                String msg = truncateError(ex.getMostSpecificCause() != null
                        && ex.getMostSpecificCause().getMessage() != null
                        ? ex.getMostSpecificCause().getMessage()
                        : ex.getClass().getSimpleName());
                txTemplate.executeWithoutResult(status ->
                        markRowFailed(claim.shopId(), batchId, rowId, processingToken, msg)
                );
            }
        }

        ConfirmImportResponse response = txTemplate.execute(status ->
                finalizeConfirmedBatch(claim.shopId(), batchId, claim.actorUserId(), processingToken)
        );
        if (response == null) {
            throw new IllegalStateException("Failed to finalize import batch");
        }
        return response;
    }

    ClaimResult claimBatchForConfirmation(
            Long ownerUserId,
            Long batchId,
            String idempotencyKey,
            String processingToken
    ) {
        Shop shop = shopAccessValidator.getValidShopForOwner(ownerUserId);
        User actor = userRepository.findById(ownerUserId)
                .orElseThrow(() -> new IllegalArgumentException("Authenticated user not found"));

        SalesImportBatch batch = batchRepository.findByIdAndShopIdWithLock(batchId, shop.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Import batch not found"));

        Instant now = Instant.now();

        if (idempotencyKey != null) {
            Optional<SalesImportBatch> existingByKey = batchRepository.findByShopIdAndIdempotencyKey(shop.getId(), idempotencyKey);
            if (existingByKey.isPresent() && !existingByKey.get().getId().equals(batchId)) {
                throw new DuplicateResourceException("Idempotency key has already been used for another import batch");
            }
        }

        if (batch.getStatus() == SalesImportBatchStatus.COMPLETED
                || batch.getStatus() == SalesImportBatchStatus.PARTIAL_SUCCESS
                || batch.getStatus() == SalesImportBatchStatus.FAILED) {
            if (idempotencyKey != null && idempotencyKey.equals(batch.getIdempotencyKey())) {
                return new ClaimResult(shop.getId(), actor.getId(), List.of(), buildConfirmResponse(batch));
            }
            throw new DuplicateResourceException("Import batch has already been confirmed");
        }

        if (batch.getStatus() == SalesImportBatchStatus.EXPIRED) {
            throw new IllegalArgumentException("Import batch preview has expired");
        }

        if (batch.getStatus() == SalesImportBatchStatus.PREVIEW) {
            if (batch.getExpiresAt() != null && batch.getExpiresAt().isBefore(now)) {
                throw new IllegalArgumentException("Import batch preview has expired");
            }
            batch.setStatus(SalesImportBatchStatus.CONFIRMING);
            batch.setProcessingToken(processingToken);
            batch.setLeaseExpiresAt(now.plusSeconds(LEASE_SECONDS));
            if (idempotencyKey != null) {
                batch.setIdempotencyKey(idempotencyKey);
            }
            batchRepository.saveAndFlush(batch);
        } else if (batch.getStatus() == SalesImportBatchStatus.CONFIRMING) {
            if (batch.getLeaseExpiresAt() != null && batch.getLeaseExpiresAt().isAfter(now)) {
                throw new DuplicateResourceException("Import batch confirmation is already in progress");
            }
            // Stale lease takeover: recover remaining VALID rows without duplicating IMPORTED rows
            batch.setProcessingToken(processingToken);
            batch.setLeaseExpiresAt(now.plusSeconds(LEASE_SECONDS));
            if (idempotencyKey != null && batch.getIdempotencyKey() == null) {
                batch.setIdempotencyKey(idempotencyKey);
            }
            batchRepository.saveAndFlush(batch);
        } else {
            throw new IllegalArgumentException("Import batch is not in a confirmable state: " + batch.getStatus());
        }

        List<Long> validRowIds = rowRepository
                .findByBatchIdAndShopIdAndValidationStatusOrderByRowNumberAsc(
                        batchId, shop.getId(), SalesImportRowStatus.VALID
                )
                .stream()
                .map(SalesImportRow::getId)
                .toList();

        return new ClaimResult(shop.getId(), actor.getId(), validRowIds, null);
    }

    void processSingleRow(
            Long shopId,
            Long batchId,
            Long actorUserId,
            Long rowId,
            String processingToken
    ) {
        Instant now = Instant.now();
        Optional<Long> owned = batchRepository.findBatchIdWithShareLock(batchId, shopId, processingToken, now);
        if (owned.isEmpty()) {
            throw new DuplicateResourceException("Import batch lease lost or expired during confirmation");
        }
        batchRepository.renewLease(batchId, shopId, processingToken, now.plusSeconds(LEASE_SECONDS), now);

        SalesImportRow row = rowRepository.findById(rowId)
                .filter(r -> r.getBatch().getId().equals(batchId) && r.getShop().getId().equals(shopId))
                .orElseThrow(() -> new ResourceNotFoundException("Import row not found: " + rowId));

        if (row.getValidationStatus() != SalesImportRowStatus.VALID) {
            return;
        }

        SalesImportBatch batch = row.getBatch();
        Shop shop = row.getShop();
        User actor = userRepository.getReferenceById(actorUserId);

        if (batch.getImportType() == SalesImportType.SALES) {
            processSaleRow(shop, batch, row, actor, now);
        } else if (batch.getImportType() == SalesImportType.REFUNDS) {
            processRefundRow(shop, batch, row, actor);
        } else {
            throw new IllegalArgumentException("Unsupported importType: " + batch.getImportType());
        }
    }

    private void processSaleRow(
            Shop shop,
            SalesImportBatch batch,
            SalesImportRow row,
            User actor,
            Instant now
    ) {
        ParsedSaleRowPayload payload = deserializePayload(row.getParsedPayloadJson(), ParsedSaleRowPayload.class);
        if (salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(
                shop.getId(), batch.getSourceChannel(), payload.externalReference()).isPresent()) {
            throw new RowValidationException("Duplicate external_reference already exists in sales ledger: "
                    + payload.externalReference());
        }

        SalesEntry entry = new SalesEntry();
        entry.setShop(shop);
        entry.setSourceChannel(batch.getSourceChannel());
        entry.setExternalReference(payload.externalReference());
        entry.setIdempotencyKey("IMPORT:" + batch.getId() + ":" + row.getRowNumber());
        entry.setSaleDate(payload.saleDate());
        entry.setStatus("RECORDED");
        entry.setImportBatchId(batch.getId());
        entry.setImportedAt(now);
        entry.setGrossAmount(nonNull(payload.grossAmount()));
        entry.setDiscountAmount(nonNull(payload.discountAmount()));
        entry.setTaxAmount(payload.taxAmount());
        entry.setDeliveryCharge(nonNull(payload.deliveryCharge()));
        entry.setPlatformFeeAmount(nonNull(payload.platformFeeAmount()));
        entry.setGatewayFeeAmount(nonNull(payload.gatewayFeeAmount()));
        entry.setRefundAmount(BigDecimal.ZERO);
        entry.setActualSettlementAmount(BigDecimal.ZERO);
        entry.setCurrency("INR");
        entry.setCreatedByUser(actor);

        SalesEntry savedEntry = salesEntryRepository.saveAndFlush(entry);

        BigDecimal collected = nonNull(payload.collectedAmount());
        SalesEntryCollection savedCol = null;
        if (collected.compareTo(BigDecimal.ZERO) > 0) {
            SalesEntryCollection col = new SalesEntryCollection();
            col.setShop(shop);
            col.setSalesEntry(savedEntry);
            col.setPaymentMethod(payload.paymentMethod() != null ? payload.paymentMethod() : "OTHER");
            col.setCollectionSource(payload.collectionSource());
            if ("ZOMATO".equals(payload.collectionSource()) || "SWIGGY".equals(payload.collectionSource())) {
                col.setSettlementProvider(payload.collectionSource());
            }
            col.setAmount(collected);
            col.setCollectedAt(payload.saleDate());
            col.setRecordedByUser(actor);
            col.setIdempotencyKey("IMPORT_COL:" + batch.getId() + ":" + row.getRowNumber());
            savedCol = salesEntryCollectionRepository.saveAndFlush(col);
            savedEntry.setCollectedAmount(collected);
        } else {
            savedEntry.setCollectedAmount(BigDecimal.ZERO);
        }

        BigDecimal pFee = nonNull(savedEntry.getPlatformFeeAmount());
        BigDecimal gFee = nonNull(savedEntry.getGatewayFeeAmount());
        if (pFee.compareTo(BigDecimal.ZERO) == 0 && gFee.compareTo(BigDecimal.ZERO) == 0) {
            savedEntry.setFeeAttributionStatus("EXPLICIT");
        } else if (savedCol != null && salesLedgerService.isAggregatorCollection(savedCol)) {
            savedEntry.setAggregatorPlatformFeeAmount(pFee);
            savedEntry.setAggregatorGatewayFeeAmount(gFee);
            savedEntry.setCardAcquirerFeeAmount(BigDecimal.ZERO);
            savedEntry.setFeeAttributionStatus("EXPLICIT");
        } else if (savedCol != null && salesLedgerService.isCardAcquirerCollection(savedCol)) {
            savedEntry.setAggregatorPlatformFeeAmount(BigDecimal.ZERO);
            savedEntry.setAggregatorGatewayFeeAmount(BigDecimal.ZERO);
            savedEntry.setCardAcquirerFeeAmount(pFee.add(gFee));
            savedEntry.setFeeAttributionStatus("EXPLICIT");
        } else {
            savedEntry.setFeeAttributionStatus("UNKNOWN_LEGACY");
        }

        salesLedgerService.recomputeProjections(savedEntry);
        salesEntryRepository.saveAndFlush(savedEntry);

        row.setValidationStatus(SalesImportRowStatus.IMPORTED);
        row.setSalesEntry(savedEntry);
        row.setErrorMessage(null);
        row.setParsedPayloadJson(null);
        rowRepository.save(row);
    }

    private void processRefundRow(
            Shop shop,
            SalesImportBatch batch,
            SalesImportRow row,
            User actor
    ) {
        ParsedRefundRowPayload payload = deserializePayload(row.getParsedPayloadJson(), ParsedRefundRowPayload.class);

        SalesEntry entry = salesEntryRepository.findByShopIdAndSourceChannelAndExternalReferenceWithLock(
                shop.getId(), batch.getSourceChannel(), payload.externalReference()
        ).orElseThrow(() -> new RowValidationException(
                "Original sale not found for external_reference: " + payload.externalReference()));

        if ("CANCELLED".equalsIgnoreCase(entry.getStatus()) || "VOIDED".equalsIgnoreCase(entry.getStatus())) {
            throw new RowValidationException("Cannot import refund for cancelled or voided sale: "
                    + payload.externalReference());
        }

        List<String> existingRefs = adjustmentRepository.findExistingExternalRefundReferences(
                shop.getId(), List.of(payload.externalRefundReference()));
        if (!existingRefs.isEmpty()) {
            throw new RowValidationException("Duplicate external_refund_reference already exists: "
                    + payload.externalRefundReference());
        }

        BigDecimal customerPayable = nonNull(entry.getGrossAmount())
                .subtract(nonNull(entry.getDiscountAmount()))
                .add(nonNull(entry.getDeliveryCharge()))
                .add(nonNull(entry.getTaxAmount()));

        List<SalesEntryCollection> collections = salesEntryCollectionRepository
                .findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(entry.getId(), shop.getId());
        BigDecimal netEligibleCollections = collections.stream()
                .map(SalesEntryCollection::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .max(BigDecimal.ZERO);

        List<SalesLedgerAdjustment> adjustments = adjustmentRepository
                .findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(entry.getId(), shop.getId());
        BigDecimal cumulativeCustomerRefunds = adjustments.stream()
                .filter(a -> "REFUND".equalsIgnoreCase(a.getAdjustmentType()))
                .map(SalesLedgerAdjustment::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal remainingRefundable = customerPayable.min(netEligibleCollections)
                .subtract(cumulativeCustomerRefunds)
                .max(BigDecimal.ZERO);

        if (payload.refundAmount().compareTo(remainingRefundable) > 0) {
            throw new RowValidationException("Refund amount " + payload.refundAmount()
                    + " exceeds remaining refundable balance " + remainingRefundable);
        }

        SalesLedgerAdjustment adj = new SalesLedgerAdjustment();
        adj.setShop(shop);
        adj.setSalesEntry(entry);
        adj.setAdjustmentType("REFUND");
        adj.setAmount(payload.refundAmount());
        adj.setReason(payload.reason());
        adj.setRefundResponsibility("BAKERY_DIRECT");
        adj.setIssuedBy("OWNER");
        adj.setRefundPaymentMethod(payload.refundPaymentMethod());
        adj.setRefundedAt(payload.refundedAt());
        adj.setExternalRefundReference(payload.externalRefundReference());
        adj.setIsGoodwillOverride(false);
        adj.setIdempotencyKey("IMPORT_RFND:" + batch.getId() + ":" + row.getRowNumber());
        adj.setRecordedByUser(actor);

        SalesLedgerAdjustment savedAdj = adjustmentRepository.saveAndFlush(adj);

        salesLedgerService.recomputeProjections(entry);
        salesEntryRepository.saveAndFlush(entry);

        row.setValidationStatus(SalesImportRowStatus.IMPORTED);
        row.setSalesEntry(null);
        row.setAdjustment(savedAdj);
        row.setErrorMessage(null);
        row.setParsedPayloadJson(null);
        rowRepository.save(row);
    }

    void markRowFailed(
            Long shopId,
            Long batchId,
            Long rowId,
            String processingToken,
            String errorMessage
    ) {
        Instant now = Instant.now();
        Optional<Long> owned = batchRepository.findBatchIdWithShareLock(batchId, shopId, processingToken, now);
        if (owned.isEmpty()) {
            throw new DuplicateResourceException("Import batch lease lost or expired while recording row failure");
        }
        SalesImportRow row = rowRepository.findById(rowId)
                .filter(r -> r.getBatch().getId().equals(batchId) && r.getShop().getId().equals(shopId))
                .orElseThrow(() -> new ResourceNotFoundException("Import row not found: " + rowId));
        if (row.getValidationStatus() == SalesImportRowStatus.VALID) {
            row.setValidationStatus(SalesImportRowStatus.FAILED);
            row.setErrorMessage(truncateError(errorMessage));
            row.setParsedPayloadJson(null);
            rowRepository.save(row);
        }
    }

    ConfirmImportResponse finalizeConfirmedBatch(
            Long shopId,
            Long batchId,
            Long actorUserId,
            String processingToken
    ) {
        SalesImportBatch batch = batchRepository.findByIdAndShopIdWithLock(batchId, shopId)
                .orElseThrow(() -> new ResourceNotFoundException("Import batch not found"));

        if (!processingToken.equals(batch.getProcessingToken())) {
            throw new DuplicateResourceException("Import batch lease lost before finalization");
        }

        long remainingValid = rowRepository.countByBatchIdAndShopIdAndValidationStatus(
                batchId, shopId, SalesImportRowStatus.VALID);
        if (remainingValid > 0) {
            throw new IllegalStateException("Cannot finalize import batch with unresolved VALID rows: " + remainingValid);
        }

        int imported = (int) rowRepository.countByBatchIdAndShopIdAndValidationStatus(
                batchId, shopId, SalesImportRowStatus.IMPORTED);
        int skipped = (int) (rowRepository.countByBatchIdAndShopIdAndValidationStatus(
                batchId, shopId, SalesImportRowStatus.DUPLICATE_IN_FILE)
                + rowRepository.countByBatchIdAndShopIdAndValidationStatus(
                batchId, shopId, SalesImportRowStatus.DUPLICATE_EXISTING));
        int failed = (int) (rowRepository.countByBatchIdAndShopIdAndValidationStatus(
                batchId, shopId, SalesImportRowStatus.INVALID)
                + rowRepository.countByBatchIdAndShopIdAndValidationStatus(
                batchId, shopId, SalesImportRowStatus.FAILED));

        SalesImportBatchStatus terminalStatus;
        if (failed == 0 && imported > 0) {
            terminalStatus = SalesImportBatchStatus.COMPLETED;
        } else if (imported > 0) {
            terminalStatus = SalesImportBatchStatus.PARTIAL_SUCCESS;
        } else if (failed > 0) {
            terminalStatus = SalesImportBatchStatus.FAILED;
        } else {
            terminalStatus = SalesImportBatchStatus.COMPLETED;
        }

        batch.setStatus(terminalStatus);
        batch.setImportedRows(imported);
        batch.setSkippedRows(skipped);
        batch.setFailedRows(failed);
        batch.setConfirmedAt(Instant.now());
        batch.setProcessingToken(null);
        batch.setLeaseExpiresAt(null);
        batchRepository.saveAndFlush(batch);

        activityLoggerService.logActivity(
                actorUserId,
                shopId,
                "EXTERNAL_SALES_IMPORT_CONFIRMED",
                "SALES_IMPORT_BATCH",
                batchId,
                "channel=" + batch.getSourceChannel()
                        + ",type=" + batch.getImportType()
                        + ",status=" + terminalStatus
                        + ",imported=" + imported
                        + ",skipped=" + skipped
                        + ",failed=" + failed
        );

        return buildConfirmResponse(batch);
    }

    private ConfirmImportResponse buildConfirmResponse(SalesImportBatch batch) {
        List<ConfirmImportRowDTO> rowDtos = rowRepository
                .findByBatchIdAndShopIdOrderByRowNumberAsc(batch.getId(), batch.getShop().getId())
                .stream()
                .map(r -> new ConfirmImportRowDTO(
                        r.getRowNumber(),
                        r.getExternalReference(),
                        r.getValidationStatus(),
                        r.getErrorMessage(),
                        r.getSalesEntry() != null ? r.getSalesEntry().getId() : null,
                        r.getAdjustment() != null ? r.getAdjustment().getId() : null
                ))
                .toList();

        return new ConfirmImportResponse(
                batch.getId(),
                batch.getSourceChannel(),
                batch.getImportType(),
                batch.getFileName(),
                batch.getStatus(),
                batch.getTotalRows(),
                batch.getPreviewValidRows(),
                batch.getPreviewDuplicateRows(),
                batch.getPreviewInvalidRows(),
                batch.getImportedRows(),
                batch.getSkippedRows(),
                batch.getFailedRows(),
                batch.getConfirmedAt(),
                rowDtos
        );
    }

    private <T> T deserializePayload(String json, Class<T> clazz) {
        if (json == null || json.isBlank()) {
            throw new RowValidationException("Missing staged payload for import row");
        }
        try {
            return objectMapper.readValue(json, clazz);
        } catch (JsonProcessingException ex) {
            throw new RowValidationException("Invalid staged payload JSON");
        }
    }

    private String normalizeIdempotencyKey(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.length() > 128 ? trimmed.substring(0, 128) : trimmed;
    }

    private boolean hasTransientCause(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            if (cur instanceof TransientDataAccessException) {
                return true;
            }
            if (cur instanceof java.sql.SQLException sqlEx) {
                String state = sqlEx.getSQLState();
                if (state != null && (state.startsWith("08") || state.startsWith("40") || "57014".equals(state))) {
                    return true;
                }
            }
            cur = cur.getCause();
        }
        return false;
    }

    private String truncateError(String msg) {
        if (msg == null) return "Import row failed";
        return msg.length() > 500 ? msg.substring(0, 500) : msg;
    }

    private BigDecimal nonNull(BigDecimal val) {
        return val != null ? val : BigDecimal.ZERO;
    }

    record ClaimResult(
            Long shopId,
            Long actorUserId,
            List<Long> validRowIds,
            ConfirmImportResponse idempotentResponse
    ) {}

    static class RowValidationException extends RuntimeException {
        RowValidationException(String message) {
            super(message);
        }
    }
}
