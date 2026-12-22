package com.shivang.crm.modules.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.shivang.crm.modules.activity.service.ActivityService;
import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.auth.entity.User;
import com.shivang.crm.modules.catalog.dto.OfferingCreateRequest;
import com.shivang.crm.modules.catalog.dto.OfferingResponse;
import com.shivang.crm.modules.catalog.entity.Offering;
import com.shivang.crm.modules.catalog.enums.BillingType;
import com.shivang.crm.modules.catalog.enums.OfferingType;
import com.shivang.crm.modules.catalog.mapper.OfferingMapper;
import com.shivang.crm.modules.catalog.repository.OfferingRepository;
import com.shivang.crm.modules.deal.repository.DealLineItemRepository;
import com.shivang.crm.modules.entitlement.repository.CustomerEntitlementRepository;
import com.shivang.crm.modules.rbac.service.RecordScopeGuard;
import com.shivang.crm.shared.event.CanonicalCrmEventPublisher;
import com.shivang.crm.shared.exception.BusinessException;

class OfferingNameValidationTest {

    private OfferingRepository repository;
    private OfferingMapper mapper;
    private UserRepository userRepository;
    private OfferingService service;

    @BeforeEach
    void setup() {
        repository = mock(OfferingRepository.class);
        mapper = mock(OfferingMapper.class);
        userRepository = mock(UserRepository.class);
        service = new OfferingService(
                repository,
                mock(CustomerEntitlementRepository.class),
                mock(DealLineItemRepository.class),
                mock(CanonicalCrmEventPublisher.class),
                mapper,
                userRepository,
                mock(ActivityService.class),
                mock(RecordScopeGuard.class));
    }

    @Test
    void duplicateLiveNameIsRejected() {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(repository.existsByTenantIdAndCodeIgnoreCaseAndDeletedFalse(tenantId, "PLAN"))
                .thenReturn(false);
        when(repository.existsByTenantIdAndNameIgnoreCaseAndDeletedFalse(tenantId, "Premium"))
                .thenReturn(true);

        assertThatThrownBy(() ->
                service.createOffering(tenantId, userId, request(" Premium ")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Duplicate offering name is not allowed.");
    }

    @Test
    void deletedNameCanBeReused() {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Offering offering = new Offering();
        offering.setTenantId(tenantId);
        offering.setName("Premium");
        offering.setCode("PLAN");
        offering.setOfferingType(OfferingType.SUBSCRIPTION);
        offering.setBillingType(BillingType.ONE_TIME);
        when(repository.existsByTenantIdAndCodeIgnoreCaseAndDeletedFalse(tenantId, "PLAN"))
                .thenReturn(false);
        when(repository.existsByTenantIdAndNameIgnoreCaseAndDeletedFalse(tenantId, "Premium"))
                .thenReturn(false);
        when(mapper.toEntity(any(OfferingCreateRequest.class))).thenReturn(offering);
        when(mapper.toResponse(any(Offering.class)))
                .thenReturn(OfferingResponse.builder().name("Premium").build());
        when(repository.save(any(Offering.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userRepository.findByIdAndTenantIdAndDeletedFalse(userId, tenantId))
                .thenReturn(java.util.Optional.of(new User()));

        assertThat(service.createOffering(tenantId, userId, request(" Premium ")).getName())
                .isEqualTo("Premium");
    }

    private OfferingCreateRequest request(String name) {
        return OfferingCreateRequest.builder()
                .name(name)
                .code("PLAN")
                .offeringType(OfferingType.SUBSCRIPTION)
                .billingType(BillingType.ONE_TIME)
                .build();
    }
}
