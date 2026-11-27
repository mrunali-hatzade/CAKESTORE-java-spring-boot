package com.cakeplatform.api.modules.payment.audit;

import com.cakeplatform.api.security.CustomUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only endpoint exposing the Slice 2C-1 dry-run legacy payment audit report.
 * Strictly tenant-isolated via authenticated owner's shop resolution.
 */
@RestController
@RequestMapping("/api/owner/orders")
@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")
@RequiredArgsConstructor
public class LegacyPaymentAuditController {

    private final LegacyPaymentAuditService auditService;
    private final BackfillPreviewService backfillPreviewService;

    @GetMapping("/legacy-payment-audit")
    public ResponseEntity<LegacyPaymentAuditReport> getLegacyPaymentDryRunAudit(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(auditService.runDryRunAuditForOwner(userDetails.getId(), page, size));
    }

    @GetMapping("/backfill-preview")
    public ResponseEntity<BackfillPreviewReport> getBackfillPreview(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(backfillPreviewService.runPreviewForOwner(userDetails.getId(), page, size));
    }
}
