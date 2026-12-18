package com.shivang.crm.modules.connect;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.rbac.repository.UserRoleRepository;
import com.shivang.crm.modules.tenant.entity.Tenant;
import com.shivang.crm.modules.tenant.repository.TenantRepository;
import com.shivang.crm.shared.exception.BusinessException;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CrmConnectHandoffService {

    private final UserRepository userRepository;
    private final UserRoleRepository userRoleRepository;
    private final TenantRepository tenantRepository;
    private final Optional<CrmConnectHandoffTokenSigner> tokenSigner;

    public CrmConnectHandoffService(UserRepository userRepository, TenantRepository tenantRepository,
            Optional<CrmConnectHandoffTokenSigner> tokenSigner) {
        this(userRepository, null, tenantRepository, tokenSigner);
    }

    public CrmSignedConnectHandoffToken issue(UUID userId, UUID tenantId) {
        if (userId == null || tenantId == null) {
            throw new BusinessException("INVALID_REQUEST", "Authenticated principal is incomplete.");
        }

        var user = userRepository.findByIdAndTenantId(userId, tenantId)
                .orElseThrow(() -> new BusinessException("PRINCIPAL_INELIGIBLE", "Your CRM account is not active."));

        if (!Boolean.TRUE.equals(user.getIsActive())) {
            throw new BusinessException("PRINCIPAL_INELIGIBLE", "Your CRM account is not active.");
        }

        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new BusinessException("PRINCIPAL_INELIGIBLE", "Your organisation is not active."));

        if (!Boolean.TRUE.equals(tenant.getIsActive())) {
            throw new BusinessException("PRINCIPAL_INELIGIBLE", "Your organisation is not active.");
        }

        var userRole = userRoleRepository == null ? null : userRoleRepository.findByUserIdAndTenantId(userId, tenantId).orElse(null);
        String roleName = userRole != null && userRole.getRole() != null
                ? userRole.getRole().getName() : null;
        if (roleName == null || !"ADMIN".equalsIgnoreCase(roleName.trim())) {
            throw new BusinessException("PRINCIPAL_INELIGIBLE", "Your CRM account is not a tenant administrator.");
        }

        CrmConnectHandoffTokenSigner signer = tokenSigner
                .orElseThrow(() -> new BusinessException("SIGNING_UNAVAILABLE", "Connect handoff signing is not configured."));

        try {
            return signer.sign(userId, tenantId, roleName, user.getEmail());
        } catch (RuntimeException ex) {
            throw new BusinessException("SIGNING_UNAVAILABLE", "Connect handoff signing is not available.");
        }
    }
}
