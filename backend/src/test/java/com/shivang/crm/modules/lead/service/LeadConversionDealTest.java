package com.shivang.crm.modules.lead.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.account.dto.AccountCreateRequest;
import com.shivang.crm.modules.account.dto.AccountResponse;
import com.shivang.crm.modules.account.entity.Account;
import com.shivang.crm.modules.account.repository.AccountRepository;
import com.shivang.crm.modules.account.service.AccountService;
import com.shivang.crm.modules.activity.service.ActivityService;
import com.shivang.crm.modules.auth.repository.UserRepository;
import com.shivang.crm.modules.contact.dto.ContactCreateRequest;
import com.shivang.crm.modules.contact.dto.ContactResponse;
import com.shivang.crm.modules.contact.entity.Contact;
import com.shivang.crm.modules.contact.repository.ContactRepository;
import com.shivang.crm.modules.contact.service.ContactService;
import com.shivang.crm.modules.deal.dto.DealCreateRequest;
import com.shivang.crm.modules.deal.dto.DealLineItemCreateRequest;
import com.shivang.crm.modules.deal.dto.DealResponse;
import com.shivang.crm.modules.deal.entity.DealType;
import com.shivang.crm.modules.deal.service.DealService;
import com.shivang.crm.modules.lead.dto.LeadConvertRequest;
import com.shivang.crm.modules.lead.dto.LeadConvertResponse;
import com.shivang.crm.modules.lead.entity.Lead;
import com.shivang.crm.modules.lead.mapper.LeadMapper;
import com.shivang.crm.modules.lead.repository.LeadRepository;
import com.shivang.crm.modules.lead.repository.LeadSourceRepository;
import com.shivang.crm.modules.lead.repository.LeadStatusRepository;
import com.shivang.crm.modules.rbac.service.PermissionEvaluatorService;
import com.shivang.crm.modules.rbac.service.RecordScopeGuard;
import com.shivang.crm.shared.event.CanonicalCrmEventPublisher;
import com.shivang.crm.shared.exception.BusinessException;

/**
 * Lead conversion must use the same deal-creation path as the manual Add Deal
 * form, and must reuse records a previous attempt already created instead of
 * failing on their duplicate checks.
 */
class LeadConversionDealTest {

    private LeadRepository leadRepository;
    private AccountService accountService;
    private ContactService contactService;
    private AccountRepository accountRepository;
    private ContactRepository contactRepository;
    private DealService dealService;
    private LeadService leadService;

    private UUID tenantId;
    private UUID actorId;
    private Lead lead;

    @BeforeEach
    void setup() {
        leadRepository = mock(LeadRepository.class);
        accountService = mock(AccountService.class);
        contactService = mock(ContactService.class);
        accountRepository = mock(AccountRepository.class);
        contactRepository = mock(ContactRepository.class);
        dealService = mock(DealService.class);

        RecordScopeGuard recordScopeGuard = mock(RecordScopeGuard.class);
        when(recordScopeGuard.requireScope(any(), any(), eq("lead"), eq("write"))).thenReturn("ALL");

        leadService = new LeadService(
                leadRepository,
                mock(LeadStatusRepository.class),
                mock(LeadSourceRepository.class),
                mock(LeadMapper.class),
                accountService,
                contactService,
                accountRepository,
                contactRepository,
                dealService,
                mock(ActivityService.class),
                mock(EntityHistoryService.class),
                mock(UserRepository.class),
                mock(PermissionEvaluatorService.class),
                recordScopeGuard,
                mock(CanonicalCrmEventPublisher.class));

        tenantId = UUID.randomUUID();
        actorId = UUID.randomUUID();
        lead = new Lead();
        lead.setId(UUID.randomUUID());
        lead.setTenantId(tenantId);
        lead.setFirstName("Jane");
        lead.setLastName("Doe");
        lead.setEmail("jane@acme.com");
        lead.setCompany("Acme");
        lead.setOwnerId(actorId);
        lead.setIsConverted(false);

        when(leadRepository.findByIdAndTenantId(lead.getId(), tenantId)).thenReturn(Optional.of(lead));
        when(leadRepository.save(any(Lead.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void dealFieldsAndLineItemsReachTheSharedCreationPathWithForcedProvenance() {
        UUID stageId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        UUID dealId = UUID.randomUUID();
        DealLineItemCreateRequest line = DealLineItemCreateRequest.builder()
                .offeringId(UUID.randomUUID())
                .quantity(new BigDecimal("2"))
                .unitPrice(new BigDecimal("500.00"))
                .build();

        DealCreateRequest nested = DealCreateRequest.builder()
                .stageId(stageId)
                .ownerUserId(ownerId)
                .expectedCloseDate(LocalDate.of(2026, 12, 31))
                .dealType(DealType.NEW_BUSINESS)
                .lineItems(List.of(line))
                .accountId(UUID.randomUUID())
                .contactId(UUID.randomUUID())
                .leadId(UUID.randomUUID())
                .build();

        when(accountService.createAccount(any(), any(), any()))
                .thenReturn(AccountResponse.builder().id(accountId).build());
        when(contactService.createContact(any(), any(), any()))
                .thenReturn(ContactResponse.builder().id(contactId).accountId(accountId).build());
        when(dealService.createDeal(any(), any(), any()))
                .thenReturn(DealResponse.builder().id(dealId).build());

        LeadConvertResponse response = leadService.convertLead(
                lead.getId(), tenantId, actorId,
                LeadConvertRequest.builder().createDeal(true).deal(nested).build());

        ArgumentCaptor<DealCreateRequest> captor = ArgumentCaptor.forClass(DealCreateRequest.class);
        verify(dealService).createDeal(eq(tenantId), eq(actorId), captor.capture());
        DealCreateRequest sent = captor.getValue();

        assertThat(sent.getStageId()).isEqualTo(stageId);
        assertThat(sent.getOwnerUserId()).isEqualTo(ownerId);
        assertThat(sent.getExpectedCloseDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(sent.getDealType()).isEqualTo(DealType.NEW_BUSINESS);
        assertThat(sent.getLineItems()).containsExactly(line);
        assertThat(sent.getName()).isEqualTo("Acme Opportunity");
        assertThat(sent.getLeadSource()).isNull();

        // The client cannot point the deal at a different customer.
        assertThat(sent.getAccountId()).isEqualTo(accountId);
        assertThat(sent.getContactId()).isEqualTo(contactId);
        assertThat(sent.getLeadId()).isEqualTo(lead.getId());

        assertThat(response.getDealId()).isEqualTo(dealId);
        assertThat(lead.getIsConverted()).isTrue();
        assertThat(lead.getConvertedAccountId()).isEqualTo(accountId);
        assertThat(lead.getConvertedContactId()).isEqualTo(contactId);
    }

    @Test
    void existingAccountAndContactAreReusedInsteadOfCreatedAgain() {
        UUID accountId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();

        Account existingAccount = new Account();
        existingAccount.setId(accountId);
        existingAccount.setTenantId(tenantId);
        existingAccount.setName("Acme");
        when(accountRepository.findByTenantIdAndNameIgnoreCaseAndDeletedFalse(tenantId, "Acme"))
                .thenReturn(Optional.of(existingAccount));

        Contact existingContact = new Contact();
        existingContact.setId(contactId);
        existingContact.setTenantId(tenantId);
        existingContact.setAccountId(accountId);
        existingContact.setEmail("jane@acme.com");
        when(contactRepository.findByTenantIdAndEmailIgnoreCaseAndDeletedFalse(tenantId, "jane@acme.com"))
                .thenReturn(Optional.of(existingContact));

        when(dealService.createDeal(any(), any(), any()))
                .thenReturn(DealResponse.builder().id(UUID.randomUUID()).build());

        LeadConvertResponse response = leadService.convertLead(
                lead.getId(), tenantId, actorId,
                LeadConvertRequest.builder().createDeal(true).build());

        verify(accountService, never()).createAccount(any(), any(), any());
        verify(contactService, never()).createContact(any(), any(), any());
        verify(dealService).createDeal(eq(tenantId), eq(actorId),
                org.mockito.ArgumentMatchers.argThat(request ->
                        accountId.equals(request.getAccountId()) && contactId.equals(request.getContactId())));

        assertThat(response.getAccountId()).isEqualTo(accountId);
        assertThat(response.getContactId()).isEqualTo(contactId);
    }

    @Test
    void legacyDealNameAndAmountStillWorkWithoutTheNestedPayload() {
        UUID accountId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();

        when(accountService.createAccount(any(), any(), any()))
                .thenReturn(AccountResponse.builder().id(accountId).build());
        when(contactService.createContact(any(), any(), any()))
                .thenReturn(ContactResponse.builder().id(contactId).accountId(accountId).build());
        when(dealService.createDeal(any(), any(), any()))
                .thenReturn(DealResponse.builder().id(UUID.randomUUID()).build());

        leadService.convertLead(
                lead.getId(), tenantId, actorId,
                LeadConvertRequest.builder()
                        .createDeal(true)
                        .dealName("Legacy renewal")
                        .dealAmount(new BigDecimal("1200.00"))
                        .build());

        ArgumentCaptor<DealCreateRequest> captor = ArgumentCaptor.forClass(DealCreateRequest.class);
        verify(dealService).createDeal(eq(tenantId), eq(actorId), captor.capture());
        DealCreateRequest sent = captor.getValue();

        assertThat(sent.getName()).isEqualTo("Legacy renewal");
        assertThat(sent.getAmount()).isEqualByComparingTo("1200.00");
        assertThat(sent.getOwnerUserId()).isEqualTo(actorId);
        assertThat(sent.getAccountId()).isEqualTo(accountId);
        assertThat(sent.getContactId()).isEqualTo(contactId);
        assertThat(sent.getLeadId()).isEqualTo(lead.getId());
    }

    @Test
    void anAlreadyConvertedLeadIsRejectedBeforeAnythingIsWritten() {
        lead.setIsConverted(true);

        Throwable thrown = catchThrowable(() -> leadService.convertLead(
                lead.getId(), tenantId, actorId, LeadConvertRequest.builder().createDeal(true).build()));

        assertThat(thrown).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) thrown).getErrorCode()).isEqualTo("ALREADY_CONVERTED");
        verifyNoInteractions(accountService, contactService, dealService);
        verify(leadRepository, never()).save(any());
    }

    @Test
    void aDealFailureEscapesConversionAndLeavesTheLeadUnconverted() {
        when(accountService.createAccount(any(), any(), any()))
                .thenReturn(AccountResponse.builder().id(UUID.randomUUID()).build());
        when(contactService.createContact(any(), any(), any()))
                .thenReturn(ContactResponse.builder().id(UUID.randomUUID()).build());
        when(dealService.createDeal(any(), any(), any()))
                .thenThrow(new BusinessException("DEAL_WON_REQUIRES_LINE_ITEMS", "lines required"));

        Throwable thrown = catchThrowable(() -> leadService.convertLead(
                lead.getId(), tenantId, actorId,
                LeadConvertRequest.builder().createDeal(true).build()));

        assertThat(thrown).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) thrown).getErrorCode()).isEqualTo("DEAL_WON_REQUIRES_LINE_ITEMS");
        verify(leadRepository, never()).save(any());
        assertThat(lead.getIsConverted()).isFalse();
    }

    @Test
    void conversionDeclaresRollbackForBusinessFailures() throws Exception {
        // Method-level annotation overrides the class-level noRollbackFor rule,
        // so a rejected deal rolls account/contact writes back too.
        Transactional transactional = LeadService.class
                .getMethod("convertLead", UUID.class, UUID.class, UUID.class, LeadConvertRequest.class)
                .getAnnotation(Transactional.class);

        assertThat(transactional).isNotNull();
        assertThat(transactional.rollbackFor()).contains(Exception.class);
    }
}
