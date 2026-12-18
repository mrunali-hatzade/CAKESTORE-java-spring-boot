package com.cakeplatform.api.modules.salesledger;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SalesEntryItemRepository extends JpaRepository<SalesEntryItem, Long> {
    List<SalesEntryItem> findBySalesEntryIdAndShopIdOrderByIdAsc(Long salesEntryId, Long shopId);
}
