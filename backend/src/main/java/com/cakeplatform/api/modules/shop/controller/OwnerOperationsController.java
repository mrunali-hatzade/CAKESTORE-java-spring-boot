package com.cakeplatform.api.modules.shop.controller;

import com.cakeplatform.api.modules.shop.dto.DailyFulfillmentItemResponse;
import com.cakeplatform.api.modules.shop.dto.DailyOperationsSummaryResponse;
import com.cakeplatform.api.modules.shop.service.DailyOperationsService;
import com.cakeplatform.api.security.CustomUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/owner/operations")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")
public class OwnerOperationsController {

    private final DailyOperationsService dailyOperationsService;

    @GetMapping("/summary")
    public ResponseEntity<DailyOperationsSummaryResponse> getDailyOperationsSummary(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        DailyOperationsSummaryResponse response = dailyOperationsService.getDailyOperationsSummary(userDetails.getId(), date);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/fulfillment")
    public ResponseEntity<List<DailyFulfillmentItemResponse>> getDailyFulfillment(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false, defaultValue = "ALL") String type,
            @RequestParam(required = false, defaultValue = "ALL") String status) {
        List<DailyFulfillmentItemResponse> response = dailyOperationsService.getDailyFulfillment(
                userDetails.getId(), date, type, status);
        return ResponseEntity.ok(response);
    }
}
