package com.cakeplatform.api.modules.shop.controller;

import com.cakeplatform.api.modules.shop.dto.DailyDashboardDto.DailyDashboardResponse;
import com.cakeplatform.api.modules.shop.service.OwnerDailyDashboardService;
import com.cakeplatform.api.security.CustomUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/owner/dashboard")
@RequiredArgsConstructor
public class OwnerDailyDashboardController {

    private final OwnerDailyDashboardService dailyDashboardService;

    @GetMapping("/daily")
    @PreAuthorize("hasRole('SHOP_OWNER')")
    public ResponseEntity<DailyDashboardResponse> getDailyDashboard(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate
    ) {
        return ResponseEntity.ok(dailyDashboardService.getDailyDashboard(userDetails.getId(), fromDate, toDate));
    }
}
