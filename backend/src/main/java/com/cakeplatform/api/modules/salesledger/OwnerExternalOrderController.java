package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.salesledger.dto.ExternalOrderDtos.CreateExternalOrderRequest;
import com.cakeplatform.api.modules.salesledger.dto.ExternalOrderDtos.ExternalOrderResponse;
import com.cakeplatform.api.modules.salesledger.dto.ExternalOrderDtos.UpdateExternalPrepStatusRequest;
import com.cakeplatform.api.security.CustomUserDetails;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.format.DateTimeParseException;

@RestController
@RequestMapping("/api/owner/sales-ledger/external-orders")
@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")
@RequiredArgsConstructor
public class OwnerExternalOrderController {

    private final ExternalOrderService externalOrderService;

    @PostMapping
    public ResponseEntity<ExternalOrderResponse> createExternalOrder(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @Valid @RequestBody CreateExternalOrderRequest request
    ) {
        ExternalOrderResponse response = externalOrderService.createManualExternalOrder(
                userDetails.getId(),
                request
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<Page<ExternalOrderResponse>> listExternalOrders(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String prepStatus,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to
    ) {
        Instant fromInstant = parseOptionalInstant(from, "from");
        Instant toInstant = parseOptionalInstant(to, "to");
        Page<ExternalOrderResponse> result = externalOrderService.listExternalOrders(
                userDetails.getId(),
                page,
                size,
                prepStatus,
                channel,
                fromInstant,
                toInstant
        );
        return ResponseEntity.ok(result);
    }

    @GetMapping("/{salesEntryId}")
    public ResponseEntity<ExternalOrderResponse> getExternalOrder(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long salesEntryId
    ) {
        return ResponseEntity.ok(
                externalOrderService.getExternalOrder(userDetails.getId(), salesEntryId)
        );
    }

    @PatchMapping("/{salesEntryId}/preparation-status")
    public ResponseEntity<ExternalOrderResponse> updatePreparationStatus(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long salesEntryId,
            @Valid @RequestBody UpdateExternalPrepStatusRequest request
    ) {
        return ResponseEntity.ok(
                externalOrderService.updatePreparationStatus(userDetails.getId(), salesEntryId, request)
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
}
