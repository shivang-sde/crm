package com.shivang.crm.modules.activity.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.shivang.crm.modules.activity.entity.Activity;

public interface ActivityRepository extends JpaRepository<Activity, UUID> {

    // @Query (no static ORDER BY) lets the Pageable sort drive ordering; the
    // method names are kept for existing callers/tests.
    @Query("SELECT a FROM Activity a WHERE a.entityType = :entityType AND a.entityId = :entityId AND a.tenantId = :tenantId")
    Page<Activity> findByEntityTypeAndEntityIdAndTenantIdOrderByCreatedAtDesc(
            @Param("entityType") String entityType,
            @Param("entityId") UUID entityId,
            @Param("tenantId") UUID tenantId,
            Pageable pageable);

    @Query("SELECT a FROM Activity a WHERE a.activityType = :activityType AND a.tenantId = :tenantId")
    Page<Activity> findByActivityTypeAndTenantIdOrderByCreatedAtDesc(
            @Param("activityType") String activityType,
            @Param("tenantId") UUID tenantId,
            Pageable pageable);

    /**
     * L3.1-P5: entity-scoped read that excludes soft-deleted activities.
     *
     * <p>Added alongside the existing finders rather than replacing them, so no
     * existing activity endpoint changes behaviour.
     */
    @Query("SELECT a FROM Activity a WHERE a.entityType = :entityType AND a.entityId = :entityId AND a.tenantId = :tenantId AND a.deleted = false")
    Page<Activity> findByEntityTypeAndEntityIdAndTenantIdAndDeletedFalseOrderByCreatedAtDesc(
            @Param("entityType") String entityType,
            @Param("entityId") UUID entityId,
            @Param("tenantId") UUID tenantId,
            Pageable pageable);

    @Query("SELECT a FROM Activity a WHERE a.entityType = :entityType AND a.entityId = :entityId AND a.tenantId = :tenantId AND a.activityType IN :activityTypes ORDER BY a.createdAt DESC, a.id DESC")
    List<Activity> findByEntityTypeAndEntityIdAndTenantIdAndActivityTypeInOrderByCreatedAtDesc(
            @Param("entityType") String entityType,
            @Param("entityId") UUID entityId,
            @Param("tenantId") UUID tenantId,
            @Param("activityTypes") List<String> activityTypes);
}
