package com.shivang.crm.modules.form.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.shivang.crm.modules.form.entity.Form;

@Repository
public interface FormRepository extends JpaRepository<Form, UUID> {

    Optional<Form> findByIdAndTenantIdAndDeletedFalse(UUID id, UUID tenantId);

    Optional<Form> findByPublicKeyAndDeletedFalse(String publicKey);

    @Query("SELECT f FROM Form f WHERE f.tenantId = :tenantId AND f.deleted = false ORDER BY f.createdAt DESC, f.id DESC")
    List<Form> findByTenantIdAndDeletedFalseOrderByUpdatedAtDesc(@Param("tenantId") UUID tenantId);

    @Query("SELECT f FROM Form f WHERE f.tenantId = :tenantId AND f.status = :status AND f.deleted = false ORDER BY f.createdAt DESC, f.id DESC")
    List<Form> findByTenantIdAndStatusAndDeletedFalseOrderByUpdatedAtDesc(
            @Param("tenantId") UUID tenantId,
            @Param("status") com.shivang.crm.modules.form.entity.FormStatus status);

    boolean existsByPublicKey(String publicKey);

    Optional<Form> findByAcquisitionConfigIdAndDeletedFalse(UUID acquisitionConfigId);
}
