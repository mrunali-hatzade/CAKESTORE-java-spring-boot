package com.cakeplatform.api.modules.payment.audit.backfill;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface BackfillExecutionBatchRepository extends JpaRepository<BackfillExecutionBatchEntity, Long> {

    Optional<BackfillExecutionBatchEntity> findByBatchRefAndShopId(String batchRef, Long shopId);

    Page<BackfillExecutionBatchEntity> findByShopIdOrderByCreatedAtDesc(Long shopId, Pageable pageable);
}
