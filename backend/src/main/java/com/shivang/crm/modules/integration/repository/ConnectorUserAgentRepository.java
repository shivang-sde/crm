package com.shivang.crm.modules.integration.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.shivang.crm.modules.integration.entity.ConnectorUserAgent;

@Repository
public interface ConnectorUserAgentRepository
        extends JpaRepository<ConnectorUserAgent, UUID> {

    @Query("SELECT a FROM ConnectorUserAgent a WHERE a.tenantId = :tenantId AND a.deleted = false ORDER BY a.createdAt DESC, a.id DESC")
    List<ConnectorUserAgent>
    findByTenantIdAndDeletedFalseOrderByCreatedAtDesc(
            @Param("tenantId") UUID tenantId
    );

    @Query("SELECT a FROM ConnectorUserAgent a WHERE a.tenantId = :tenantId AND a.connectorInstance.id = :connectorInstanceId AND a.deleted = false ORDER BY a.createdAt DESC, a.id DESC")
    List<ConnectorUserAgent>
    findByTenantIdAndConnectorInstanceIdAndDeletedFalseOrderByCreatedAtDesc(
            @Param("tenantId") UUID tenantId,
            @Param("connectorInstanceId") UUID connectorInstanceId
    );

    Optional<ConnectorUserAgent>
    findByIdAndTenantIdAndDeletedFalse(
            UUID id,
            UUID tenantId
    );

    Optional<ConnectorUserAgent>
    findFirstByTenantIdAndConnectorInstanceIdAndUserIdAndIsActiveTrueAndDeletedFalse(
            UUID tenantId,
            UUID connectorInstanceId,
            UUID userId
    );

    Optional<ConnectorUserAgent>
    findFirstByTenantIdAndConnectorInstanceIdAndExternalAgentIdAndIsActiveTrueAndDeletedFalse(
            UUID tenantId,
            UUID connectorInstanceId,
            String externalAgentId
    );

    Optional<ConnectorUserAgent>
    findFirstByTenantIdAndConnectorInstanceIdAndExternalAgentNumberAndIsActiveTrueAndDeletedFalse(
            UUID tenantId,
            UUID connectorInstanceId,
            String externalAgentNumber
    );

    boolean existsByTenantIdAndConnectorInstanceIdAndUserIdAndDeletedFalse(
            UUID tenantId,
            UUID connectorInstanceId,
            UUID userId
    );

    boolean existsByTenantIdAndConnectorInstanceIdAndExternalAgentIdAndDeletedFalse(
            UUID tenantId,
            UUID connectorInstanceId,
            String externalAgentId
    );

    boolean existsByTenantIdAndConnectorInstanceIdAndExternalAgentNumberAndDeletedFalse(
            UUID tenantId,
            UUID connectorInstanceId,
            String externalAgentNumber
    );

    boolean existsByTenantIdAndConnectorInstanceIdAndExternalAgentIdAndIdNotAndDeletedFalse(
            UUID tenantId,
            UUID connectorInstanceId,
            String externalAgentId,
            UUID excludedId
    );

    boolean existsByTenantIdAndConnectorInstanceIdAndExternalAgentNumberAndIdNotAndDeletedFalse(
            UUID tenantId,
            UUID connectorInstanceId,
            String externalAgentNumber,
            UUID excludedId
    );

    boolean existsByTenantIdAndConnectorInstanceIdAndUserIdAndIdNotAndDeletedFalse(
            UUID tenantId,
            UUID connectorInstanceId,
            UUID userId,
            UUID excludedId
    );
}