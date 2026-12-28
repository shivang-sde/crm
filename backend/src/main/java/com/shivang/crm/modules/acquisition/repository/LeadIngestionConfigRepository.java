package com.shivang.crm.modules.acquisition.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.shivang.crm.modules.acquisition.config.LeadIngestionConfig;
import com.shivang.crm.modules.acquisition.config.LeadIngestionTransportType;

@Repository
public interface LeadIngestionConfigRepository extends JpaRepository<LeadIngestionConfig, UUID> {

    Optional<LeadIngestionConfig> findByIdAndTenantIdAndDeletedFalse(UUID id, UUID tenantId);

    Optional<LeadIngestionConfig> findByPublicKeyAndDeletedFalse(String publicKey);

    @Query("SELECT c FROM LeadIngestionConfig c WHERE c.tenantId = :tenantId AND c.deleted = false ORDER BY c.createdAt DESC, c.id DESC")
    List<LeadIngestionConfig> findByTenantIdAndDeletedFalseOrderByCreatedAtDesc(@Param("tenantId") UUID tenantId);

    boolean existsByPublicKey(String publicKey);

    List<LeadIngestionConfig> findByTransportTypeAndActiveTrueAndDeletedFalse(LeadIngestionTransportType transportType);
}