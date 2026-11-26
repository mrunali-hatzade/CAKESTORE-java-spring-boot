package com.cakeplatform.api.modules.storefront.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StorefrontStatsDTO {
    private long totalRegisteredBakeries;
    private long activeBakeries;
    private long verifiedBakeries;
    private long totalReviews;
}
