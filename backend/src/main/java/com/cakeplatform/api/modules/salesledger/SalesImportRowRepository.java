package com.cakeplatform.api.modules.salesledger;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SalesImportRowRepository extends JpaRepository<SalesImportRow, Long> {

    List<SalesImportRow> findByBatchIdAndShopIdOrderByRowNumberAsc(Long batchId, Long shopId);

    List<SalesImportRow> findByBatchIdAndShopIdAndValidationStatusOrderByRowNumberAsc(
            Long batchId,
            Long shopId,
            SalesImportRowStatus validationStatus
    );

    long countByBatchIdAndShopIdAndValidationStatus(
            Long batchId,
            Long shopId,
            SalesImportRowStatus validationStatus
    );
}
