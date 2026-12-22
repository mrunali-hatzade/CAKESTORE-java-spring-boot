package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ConfirmImportRequest;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ConfirmImportResponse;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ImportBatchDetailResponse;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ImportBatchSummaryDTO;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ImportPreviewResponse;
import com.cakeplatform.api.security.CustomUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;

@RestController
@RequestMapping("/api/owner/sales-ledger/imports")
@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")
@RequiredArgsConstructor
public class OwnerExternalSalesImportController {

    private final ExternalSalesImportService importService;

    @GetMapping
    public ResponseEntity<Page<ImportBatchSummaryDTO>> listImportBatches(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String importType,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to
    ) {
        Instant fromInstant = parseOptionalInstant(from, "from");
        Instant toInstant = parseOptionalInstant(to, "to");
        return ResponseEntity.ok(importService.listImportBatches(
                userDetails.getId(),
                page,
                size,
                importType,
                status,
                channel,
                fromInstant,
                toInstant
        ));
    }

    @GetMapping("/{batchId}")
    public ResponseEntity<ImportBatchDetailResponse> getImportBatchDetail(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long batchId
    ) {
        return ResponseEntity.ok(
                importService.getImportBatchDetail(userDetails.getId(), batchId)
        );
    }

    private Instant parseOptionalInstant(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("Invalid ISO-8601 timestamp for '" + field + "'");
        }
    }

    @GetMapping("/template")
    public ResponseEntity<byte[]> downloadTemplate(
            @RequestParam(value = "type", defaultValue = "SALES") String type
    ) {
        String csv = importService.getTemplateCsv(type);
        String filename = "REFUNDS".equalsIgnoreCase(type.trim())
                ? "cakestore-external-refunds-template.csv"
                : "cakestore-external-sales-template.csv";

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "csv", StandardCharsets.UTF_8));
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());

        return ResponseEntity.ok()
                .headers(headers)
                .body(csv.getBytes(StandardCharsets.UTF_8));
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ImportPreviewResponse> previewImport(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam("file") MultipartFile file,
            @RequestParam("sourceChannel") String sourceChannel,
            @RequestParam(value = "importType", defaultValue = "SALES") String importType
    ) {
        ImportPreviewResponse response = importService.previewImport(
                userDetails.getId(),
                file,
                sourceChannel,
                importType
        );
        return ResponseEntity.ok(response);
    }

    @PostMapping("/{batchId}/confirm")
    public ResponseEntity<ConfirmImportResponse> confirmImport(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long batchId,
            @RequestBody(required = false) ConfirmImportRequest request
    ) {
        ConfirmImportResponse response = importService.confirmImport(
                userDetails.getId(),
                batchId,
                request
        );
        return ResponseEntity.ok(response);
    }
}
