package com.shivang.crm.modules.commercial.repository;

import com.shivang.crm.modules.commercial.entity.SnapshotRecord;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.UUID;

public interface SnapshotRecordRepository extends Repository<SnapshotRecord, UUID> {

    /** Persist a batch of materialized snapshot records. */
    <S extends SnapshotRecord> List<S> saveAll(Iterable<S> entities);

    /**
     * Find records for one snapshot of one tenant, ordered by export_order ASC.
     * Scoping by both tenant and snapshot keeps different snapshots isolated.
     */
    @Query("SELECT sr FROM SnapshotRecord sr "
            + "WHERE sr.tenantId = :tenantId AND sr.snapshotId = :snapshotId "
            + "ORDER BY sr.exportOrder ASC")
    Page<SnapshotRecord> findByTenantIdAndSnapshotId(@Param("tenantId") UUID tenantId,
                                                     @Param("snapshotId") String snapshotId,
                                                     Pageable pageable);

    /** Count the materialized records of one snapshot of one tenant. */
    long countByTenantIdAndSnapshotId(UUID tenantId, String snapshotId);

    /**
     * Delete only the records belonging to the given snapshot of the given
     * tenant. A retry can never delete another snapshot's records.
     */
    long deleteBySnapshotIdAndTenantId(String snapshotId, UUID tenantId);
}
