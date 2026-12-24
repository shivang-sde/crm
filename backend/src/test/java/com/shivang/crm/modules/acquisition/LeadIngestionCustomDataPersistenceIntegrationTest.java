package com.shivang.crm.modules.acquisition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.acquisition.config.LeadIngestionConfig;
import com.shivang.crm.modules.acquisition.config.LeadIngestionTransportType;
import com.shivang.crm.modules.acquisition.dto.CsvImportResponse;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionAcceptedResponse;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionFieldMappingRequest;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionTargetType;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionTransformType;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionConfigRepository;
import com.shivang.crm.modules.acquisition.service.LeadIngestionImportService;
import com.shivang.crm.modules.acquisition.service.LeadIngestionIngressService;
import com.shivang.crm.modules.acquisition.service.LeadIngestionMappingService;
import com.shivang.crm.modules.lead.dto.LeadCustomFieldCreateRequest;
import com.shivang.crm.modules.lead.dto.LeadCustomFieldResponse;
import com.shivang.crm.modules.lead.dto.LeadResponse;
import com.shivang.crm.modules.lead.entity.Lead;
import com.shivang.crm.modules.lead.entity.LeadStatus;
import com.shivang.crm.modules.lead.repository.LeadRepository;
import com.shivang.crm.modules.lead.repository.LeadStatusRepository;
import com.shivang.crm.modules.lead.service.LeadCustomFieldService;
import com.shivang.crm.modules.lead.service.LeadService;
import com.shivang.crm.modules.rbac.service.RecordScopeGuard;
import com.shivang.crm.shared.exception.BusinessException;

import jakarta.persistence.EntityManager;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class LeadIngestionCustomDataPersistenceIntegrationTest {

    private static final List<String> REPORT_CUSTOM_KEYS = List.of(
        "booking_reference",
        "patient_name",
        "service_name",
        "total_amount",
        "date",
        "time",
        "collection_mode",
        "collection_address"
    );

    @MockitoBean
    private RecordScopeGuard recordScopeGuard;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private LeadIngestionConfigRepository configRepository;

    @Autowired
    private LeadIngestionMappingService mappingService;

    @Autowired
    private LeadIngestionIngressService ingressService;

    @Autowired
    private LeadIngestionImportService importService;

    @Autowired
    private LeadCustomFieldService customFieldService;

    @Autowired
    private LeadStatusRepository statusRepository;

    @Autowired
    private LeadRepository leadRepository;

    @Autowired
    private LeadService leadService;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUpSecurityContext() {
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(UUID.randomUUID().toString(), null, List.of()));
        when(recordScopeGuard.requireScope(any(), any(), anyString(), anyString())).thenReturn("ALL");
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void directApiIngestionPersistsEightCustomFieldsThroughDatabaseAndDetailApi() throws Exception {
        UUID tenantId = createTenant("Custom Data Tenant");
        LeadStatus status = createDefaultStatus(tenantId);
        createReportCustomFields(tenantId, false);

        LeadIngestionConfig config = createConfig(tenantId, LeadIngestionTransportType.API);
        createStandardMappings(tenantId, config.getId());

        Map<String, Object> payload = reportPayload("jane." + tenantId + "@example.com");
        LeadIngestionAcceptedResponse accepted = ingressService.receiveDirect(
            config.getPublicKey(),
            objectMapper.writeValueAsString(payload),
            new HttpHeaders());

        assertThat(accepted.getStatus().name()).isEqualTo("PROCESSED");
        assertThat(accepted.getEventId()).isNotNull();

        entityManager.flush();
        UUID leadId = leadIdForEvent(accepted.getEventId());
        assertThat(leadId).isNotNull();

        String storedJson = jdbcTemplate.queryForObject(
            "select custom_data::text from leads where id = ?",
            String.class,
            leadId);
        assertThat(storedJson).isNotNull();
        assertThat(storedJson).contains(REPORT_CUSTOM_KEYS.toArray(String[]::new));

        Lead persisted = reloadLead(leadId);
        assertThat(persisted.getFirstName()).isEqualTo("Jane");
        assertThat(persisted.getTenantId()).isEqualTo(tenantId);
        assertEightReportCustomFields(persisted.getCustomData());

        LeadResponse response = leadService.getLeadById(leadId, tenantId);
        assertThat(response.getFirstName()).isEqualTo("Jane");
        assertThat(response.getStatus().getId()).isEqualTo(status.getId());
        assertEightReportCustomFields(response.getCustomData());
    }

    @Test
    void explicitCustomFieldMappingTakesPrecedenceAndStillAppliesTransforms() throws Exception {
        UUID tenantId = createTenant("Explicit Mapping Tenant");
        createDefaultStatus(tenantId);
        createReportCustomFields(tenantId, false);

        LeadIngestionConfig config = createConfig(tenantId, LeadIngestionTransportType.API);
        createStandardMappings(tenantId, config.getId());
        mappingService.createMapping(tenantId, config.getId(), mapping(
            "external_booking_ref", LeadIngestionTargetType.CUSTOM_FIELD, "booking_reference",
            LeadIngestionTransformType.TRIM));

        Map<String, Object> payload = reportPayload("explicit." + tenantId + "@example.com");
        payload.put("booking_reference", "SHOULD-NOT-WIN");
        payload.put("external_booking_ref", "  MAPPED-REF  ");

        LeadIngestionAcceptedResponse accepted = ingressService.receiveDirect(
            config.getPublicKey(),
            objectMapper.writeValueAsString(payload),
            new HttpHeaders());

        assertThat(accepted.getStatus().name()).isEqualTo("PROCESSED");
        entityManager.flush();
        Lead persisted = reloadLead(leadIdForEvent(accepted.getEventId()));

        assertThat(persisted.getCustomData()).hasSize(8);
        assertThat(persisted.getCustomData().get("booking_reference")).isEqualTo("MAPPED-REF");
        assertThat(persisted.getCustomData()).containsKeys(
            "patient_name", "service_name", "total_amount", "date", "time", "collection_mode", "collection_address");
    }

    @Test
    void missingOptionalCustomValuesAreOmittedAndEmptyCustomDataIsNull() throws Exception {
        UUID tenantId = createTenant("Optional Custom Fields Tenant");
        createDefaultStatus(tenantId);
        createReportCustomFields(tenantId, false);
        LeadIngestionConfig config = createConfig(tenantId, LeadIngestionTransportType.API);
        createStandardMappings(tenantId, config.getId());

        Map<String, Object> partialPayload = new LinkedHashMap<>();
        partialPayload.put("firstName", "Partial");
        partialPayload.put("email", "partial." + tenantId + "@example.com");
        partialPayload.put("booking_reference", "BK-PARTIAL");
        LeadIngestionAcceptedResponse partialAccepted = ingressService.receiveDirect(
            config.getPublicKey(), objectMapper.writeValueAsString(partialPayload), new HttpHeaders());
        assertThat(partialAccepted.getStatus().name()).isEqualTo("PROCESSED");

        Map<String, Object> noCustomPayload = new LinkedHashMap<>();
        noCustomPayload.put("firstName", "NoCustom");
        noCustomPayload.put("email", "nocustom." + tenantId + "@example.com");
        LeadIngestionAcceptedResponse emptyAccepted = ingressService.receiveDirect(
            config.getPublicKey(), objectMapper.writeValueAsString(noCustomPayload), new HttpHeaders());
        assertThat(emptyAccepted.getStatus().name()).isEqualTo("PROCESSED");

        entityManager.flush();
        Lead partialLead = reloadLead(leadIdForEvent(partialAccepted.getEventId()));
        assertThat(partialLead.getCustomData()).containsOnlyKeys("booking_reference");
        assertThat(partialLead.getCustomData().get("booking_reference")).isEqualTo("BK-PARTIAL");

        UUID emptyLeadId = leadIdForEvent(emptyAccepted.getEventId());
        Lead emptyLead = reloadLead(emptyLeadId);
        assertThat(emptyLead.getCustomData()).isNull();
        assertThat(leadService.getLeadById(emptyLeadId, tenantId).getCustomData()).isNull();
    }

    @Test
    void requiredCustomFieldWithoutMappingIsStillRejectedByValidation() throws Exception {
        UUID tenantId = createTenant("Required Custom Field Tenant");
        createDefaultStatus(tenantId);
        createReportCustomFields(tenantId, true);
        LeadIngestionConfig config = createConfig(tenantId, LeadIngestionTransportType.API);
        createStandardMappings(tenantId, config.getId());

        Map<String, Object> payload = reportPayload("required." + tenantId + "@example.com");
        payload.remove("booking_reference");
        LeadIngestionAcceptedResponse accepted = ingressService.receiveDirect(
            config.getPublicKey(), objectMapper.writeValueAsString(payload), new HttpHeaders());

        assertThat(accepted.getStatus().name()).isEqualTo("REJECTED");
        entityManager.flush();
        Map<String, Object> eventRow = jdbcTemplate.queryForMap(
            "select status, failure_stage, error_message from lead_ingestion_events where id = ?",
            accepted.getEventId());
        assertThat(eventRow.get("status")).isEqualTo("REJECTED");
        assertThat(eventRow.get("failure_stage")).isEqualTo("VALIDATION");
        assertThat(String.valueOf(eventRow.get("error_message")))
            .contains("CUSTOM_FIELD_REQUIRED")
            .contains("booking reference");
        assertThat(countLeadsByEmail("required." + tenantId + "@example.com")).isZero();
    }

    @Test
    void unknownIncomingFieldsAreIgnoredWhileDefinedKeysAreCaptured() throws Exception {
        UUID tenantId = createTenant("Unmapped Fields Tenant");
        createDefaultStatus(tenantId);
        createReportCustomFields(tenantId, false);
        LeadIngestionConfig config = createConfig(tenantId, LeadIngestionTransportType.API);
        createStandardMappings(tenantId, config.getId());

        Map<String, Object> payload = reportPayload("unmapped." + tenantId + "@example.com");
        payload.put("unmapped_extra_field", "ignore me");

        LeadIngestionAcceptedResponse accepted = ingressService.receiveDirect(
            config.getPublicKey(), objectMapper.writeValueAsString(payload), new HttpHeaders());
        assertThat(accepted.getStatus().name()).isEqualTo("PROCESSED");

        entityManager.flush();
        Lead persisted = reloadLead(leadIdForEvent(accepted.getEventId()));
        assertEightReportCustomFields(persisted.getCustomData());
        assertThat(persisted.getCustomData()).doesNotContainKey("unmapped_extra_field");
    }

    @Test
    void tenantIsolationPreventsCrossTenantCustomFieldsAndDetailAccess() throws Exception {
        UUID tenantA = createTenant("Isolation Tenant A");
        UUID tenantB = createTenant("Isolation Tenant B");
        createDefaultStatus(tenantA);
        createReportCustomFields(tenantA, false);
        customFieldService.createField(tenantB, customFieldRequest("tenant_b_secret", "TEXT", false, true, 1));

        LeadIngestionConfig configA = createConfig(tenantA, LeadIngestionTransportType.API);
        createStandardMappings(tenantA, configA.getId());
        Map<String, Object> payload = reportPayload("isolation." + tenantA + "@example.com");
        payload.put("tenant_b_secret", "must-not-persist");

        LeadIngestionAcceptedResponse accepted = ingressService.receiveDirect(
            configA.getPublicKey(), objectMapper.writeValueAsString(payload), new HttpHeaders());
        assertThat(accepted.getStatus().name()).isEqualTo("PROCESSED");

        entityManager.flush();
        UUID leadId = leadIdForEvent(accepted.getEventId());
        Lead persisted = reloadLead(leadId);
        assertEightReportCustomFields(persisted.getCustomData());
        assertThat(persisted.getCustomData()).doesNotContainKey("tenant_b_secret");

        assertThatThrownBy(() -> leadService.getLeadById(leadId, tenantB))
            .hasMessageContaining("Lead not found");
        assertThatThrownBy(() -> mappingService.createMapping(
            tenantA, configA.getId(),
            mapping("tenant_b_secret", LeadIngestionTargetType.CUSTOM_FIELD, "tenant_b_secret")))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("Unsupported target field");
    }

    @Test
    void duplicateIngestionAndIdempotentRetriesPreserveSingleLeadCustomData() throws Exception {
        UUID tenantId = createTenant("Duplicate Tenant");
        createDefaultStatus(tenantId);
        createReportCustomFields(tenantId, false);
        LeadIngestionConfig config = createConfig(tenantId, LeadIngestionTransportType.API);
        createStandardMappings(tenantId, config.getId());

        Map<String, Object> payload = reportPayload("duplicate." + tenantId + "@example.com");
        String body = objectMapper.writeValueAsString(payload);
        HttpHeaders idempotentHeaders = new HttpHeaders();
        idempotentHeaders.add("Idempotency-Key", "idem-" + tenantId);

        LeadIngestionAcceptedResponse first = ingressService.receiveDirect(
            config.getPublicKey(), body, idempotentHeaders);
        assertThat(first.getStatus().name()).isEqualTo("PROCESSED");
        UUID leadId = leadIdForEvent(first.getEventId());
        assertThat(leadId).isNotNull();

        LeadIngestionAcceptedResponse retry = ingressService.receiveDirect(
            config.getPublicKey(), body, idempotentHeaders);
        assertThat(retry.getEventId()).isEqualTo(first.getEventId());
        assertThat(retry.getStatus().name()).isEqualTo("PROCESSED");

        Map<String, Object> changedPayload = reportPayload("duplicate." + tenantId + "@example.com");
        changedPayload.put("booking_reference", "BK-CHANGED");
        LeadIngestionAcceptedResponse distinctLead = ingressService.receiveDirect(
            config.getPublicKey(), objectMapper.writeValueAsString(changedPayload), new HttpHeaders());
        assertThat(distinctLead.getStatus().name()).isEqualTo("PROCESSED");
        assertThat(leadIdForEvent(distinctLead.getEventId())).isNotEqualTo(leadId);

        entityManager.flush();
        assertThat(countLeadsByEmail("duplicate." + tenantId + "@example.com")).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from lead_ingestion_events where ingestion_config_id = ?",
            Integer.class,
            config.getId())).isEqualTo(2);
        Lead persisted = reloadLead(leadId);
        assertEightReportCustomFields(persisted.getCustomData());
        assertThat(persisted.getCustomData().get("booking_reference")).isEqualTo("BK-1001");
    }

    @Test
    void webhookIngestionUsesSameCustomDataCapture() throws Exception {
        UUID tenantId = createTenant("Webhook Tenant");
        createDefaultStatus(tenantId);
        createReportCustomFields(tenantId, false);
        LeadIngestionConfig config = createConfig(tenantId, LeadIngestionTransportType.WEBHOOK);
        createStandardMappings(tenantId, config.getId());

        Map<String, Object> payload = reportPayload("webhook." + tenantId + "@example.com");
        LeadIngestionAcceptedResponse accepted = ingressService.receive(
            config.getPublicKey(), objectMapper.writeValueAsString(payload), new HttpHeaders());
        assertThat(accepted.getStatus().name()).isEqualTo("PROCESSED");

        entityManager.flush();
        Lead persisted = reloadLead(leadIdForEvent(accepted.getEventId()));
        assertEightReportCustomFields(persisted.getCustomData());
    }

    @Test
    void csvImportUsesSameCustomDataCapture() {
        UUID tenantId = createTenant("CSV Import Tenant");
        createDefaultStatus(tenantId);
        createReportCustomFields(tenantId, false);
        LeadIngestionConfig config = createConfig(tenantId, LeadIngestionTransportType.IMPORT);
        createStandardMappings(tenantId, config.getId());

        String csv = String.join("\n",
            "firstName,email,booking_reference,patient_name,service_name,total_amount,date,time,collection_mode,collection_address",
            "Jane,csv." + tenantId + "@example.com,BK-1001,Jane Patient,Home Collection,42.5,2026-12-22,10:30,Home Visit,123 Main Street"
        );
        MockMultipartFile file = new MockMultipartFile(
            "file", "leads.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));

        CsvImportResponse response = importService.importCsv(tenantId, config.getId(), file);

        assertThat(response.getCreated()).isEqualTo(1);
        assertThat(response.getRejected()).isZero();
        assertThat(response.getFailed()).isZero();
        UUID leadId = response.getRows().get(0).getLeadId();
        assertThat(leadId).isNotNull();

        entityManager.flush();
        Lead persisted = reloadLead(leadId);
        assertEightReportCustomFields(persisted.getCustomData());
    }

    @Test
    void invalidAndStaleCustomFieldMappingsAreRejected() throws Exception {
        UUID tenantId = createTenant("Invalid Mapping Tenant");
        createDefaultStatus(tenantId);
        Map<String, LeadCustomFieldResponse> fields = createReportCustomFields(tenantId, false);
        LeadIngestionConfig config = createConfig(tenantId, LeadIngestionTransportType.API);
        createStandardMappings(tenantId, config.getId());

        assertThatThrownBy(() -> mappingService.createMapping(
            tenantId, config.getId(),
            mapping("missing_field", LeadIngestionTargetType.CUSTOM_FIELD, "missing_field")))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("Unsupported target field");

        mappingService.createMapping(tenantId, config.getId(), mapping(
            "booking_reference", LeadIngestionTargetType.CUSTOM_FIELD, "booking_reference"));
        LeadCustomFieldResponse bookingField = fields.get("booking_reference");
        customFieldService.updateField(bookingField.getId(), tenantId, LeadCustomFieldCreateRequest.builder()
            .fieldKey(bookingField.getFieldKey())
            .fieldLabel(bookingField.getFieldLabel())
            .fieldType(bookingField.getFieldType())
            .isRequired(false)
            .isActive(false)
            .displayOrder(bookingField.getDisplayOrder())
            .build());

        Map<String, Object> payload = reportPayload("invalid." + tenantId + "@example.com");
        LeadIngestionAcceptedResponse accepted = ingressService.receiveDirect(
            config.getPublicKey(), objectMapper.writeValueAsString(payload), new HttpHeaders());
        assertThat(accepted.getStatus().name()).isEqualTo("REJECTED");

        entityManager.flush();
        Map<String, Object> eventRow = jdbcTemplate.queryForMap(
            "select failure_stage, error_message from lead_ingestion_events where id = ?",
            accepted.getEventId());
        assertThat(eventRow.get("failure_stage")).isEqualTo("VALIDATION");
        assertThat(String.valueOf(eventRow.get("error_message")))
            .contains("INVALID_CUSTOM_FIELD")
            .contains("booking_reference");
        assertThat(countLeadsByEmail("invalid." + tenantId + "@example.com")).isZero();
    }

    private UUID createTenant(String label) {
        UUID tenantId = UUID.randomUUID();
        jdbcTemplate.update(
            "insert into tenants (id, name, slug, created_at, updated_at) values (?, ?, ?, now(), now())",
            tenantId, label, label.toLowerCase().replaceAll("[^a-z0-9]", "-") + "-" + tenantId);
        return tenantId;
    }

    private LeadStatus createDefaultStatus(UUID tenantId) {
        return statusRepository.save(LeadStatus.builder()
            .tenantId(tenantId)
            .name("New")
            .isDefault(true)
            .displayOrder(0)
            .build());
    }

    private Map<String, LeadCustomFieldResponse> createReportCustomFields(UUID tenantId, boolean bookingReferenceRequired) {
        Map<String, LeadCustomFieldResponse> fields = new LinkedHashMap<>();
        for (int i = 0; i < REPORT_CUSTOM_KEYS.size(); i++) {
            String key = REPORT_CUSTOM_KEYS.get(i);
            String type = "total_amount".equals(key) ? "NUMBER" : "date".equals(key) ? "DATE" : "TEXT";
            boolean required = bookingReferenceRequired && "booking_reference".equals(key);
            LeadCustomFieldResponse created = customFieldService.createField(
                tenantId, customFieldRequest(key, type, required, true, i + 1));
            fields.put(key, created);
        }
        return fields;
    }

    private LeadCustomFieldCreateRequest customFieldRequest(
            String fieldKey, String fieldType, boolean required, boolean active, int displayOrder) {
        return LeadCustomFieldCreateRequest.builder()
            .fieldKey(fieldKey)
            .fieldLabel(fieldKey.replace('_', ' '))
            .fieldType(fieldType)
            .isRequired(required)
            .isActive(active)
            .displayOrder(displayOrder)
            .build();
    }

    private LeadIngestionConfig createConfig(UUID tenantId, LeadIngestionTransportType transportType) {
        return configRepository.save(LeadIngestionConfig.builder()
            .tenantId(tenantId)
            .name(transportType.name() + " Source")
            .transportType(transportType)
            .publicKey("acq_" + transportType.name().toLowerCase() + "_"
                + UUID.randomUUID().toString().replace("-", ""))
            .active(true)
            .build());
    }

    private void createStandardMappings(UUID tenantId, UUID configId) {
        mappingService.createMapping(tenantId, configId,
            mapping("firstName", LeadIngestionTargetType.STANDARD_FIELD, "firstName"));
        mappingService.createMapping(tenantId, configId,
            mapping("email", LeadIngestionTargetType.STANDARD_FIELD, "email"));
    }

    private Map<String, Object> reportPayload(String email) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("firstName", "Jane");
        payload.put("email", email);
        payload.put("booking_reference", "BK-1001");
        payload.put("patient_name", "Jane Patient");
        payload.put("service_name", "Home Collection");
        payload.put("total_amount", 42.5);
        payload.put("date", "2026-12-22");
        payload.put("time", "10:30");
        payload.put("collection_mode", "Home Visit");
        payload.put("collection_address", "123 Main Street");
        return payload;
    }

    private void assertEightReportCustomFields(Map<String, Object> customData) {
        assertThat(customData).isNotNull();
        assertThat(customData).hasSize(8);
        assertThat(customData)
            .containsEntry("booking_reference", "BK-1001")
            .containsEntry("patient_name", "Jane Patient")
            .containsEntry("service_name", "Home Collection")
            .containsEntry("date", "2026-12-22")
            .containsEntry("time", "10:30")
            .containsEntry("collection_mode", "Home Visit")
            .containsEntry("collection_address", "123 Main Street");
        assertThat(((Number) customData.get("total_amount")).doubleValue()).isEqualTo(42.5);
    }

    private LeadIngestionFieldMappingRequest mapping(
            String sourcePath, LeadIngestionTargetType type, String targetField) {
        return mapping(sourcePath, type, targetField, LeadIngestionTransformType.NONE);
    }

    private LeadIngestionFieldMappingRequest mapping(
            String sourcePath, LeadIngestionTargetType type, String targetField,
            LeadIngestionTransformType transformType) {
        return LeadIngestionFieldMappingRequest.builder()
            .sourcePath(sourcePath)
            .targetType(type)
            .targetField(targetField)
            .transformType(transformType)
            .required(false)
            .active(true)
            .displayOrder(0)
            .build();
    }

    private UUID leadIdForEvent(UUID eventId) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
            "select lead_id from lead_ingestion_events where id = ?",
            UUID.class,
            eventId);
    }

    private int countLeadsByEmail(String email) {
        entityManager.flush();
        Integer count = jdbcTemplate.queryForObject(
            "select count(*) from leads where email = ? and deleted = false",
            Integer.class,
            email);
        return count == null ? 0 : count;
    }

    private Lead reloadLead(UUID leadId) {
        entityManager.flush();
        entityManager.clear();
        return leadRepository.findById(leadId).orElseThrow();
    }
}
