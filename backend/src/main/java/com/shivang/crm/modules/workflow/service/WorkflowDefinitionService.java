package com.shivang.crm.modules.workflow.service;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.workflow.dto.WorkflowEdgeRequest;
import com.shivang.crm.modules.workflow.dto.WorkflowGraphEdgeResponse;
import com.shivang.crm.modules.workflow.dto.WorkflowGraphNodeResponse;
import com.shivang.crm.modules.workflow.dto.WorkflowGraphResponse;
import com.shivang.crm.modules.workflow.dto.WorkflowGraphValidationError;
import com.shivang.crm.modules.workflow.dto.WorkflowNodeRequest;
import com.shivang.crm.modules.workflow.dto.WorkflowResponse;
import com.shivang.crm.modules.workflow.dto.WorkflowVersionCreateRequest;
import com.shivang.crm.modules.workflow.dto.WorkflowVersionResponse;
import com.shivang.crm.modules.workflow.entity.Workflow;
import com.shivang.crm.modules.workflow.entity.WorkflowEdge;
import com.shivang.crm.modules.workflow.entity.WorkflowNode;
import com.shivang.crm.modules.workflow.entity.WorkflowNodeType;
import com.shivang.crm.modules.workflow.entity.WorkflowStatus;
import com.shivang.crm.modules.workflow.entity.WorkflowVersion;
import com.shivang.crm.modules.workflow.entity.WorkflowVersionStatus;
import com.shivang.crm.modules.workflow.repository.WorkflowEdgeRepository;
import com.shivang.crm.modules.workflow.repository.WorkflowNodeRepository;
import com.shivang.crm.modules.workflow.repository.WorkflowRepository;
import com.shivang.crm.modules.workflow.repository.WorkflowVersionRepository;
import com.shivang.crm.shared.exception.BusinessException;
import com.shivang.crm.shared.sort.ListSorting;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional
public class WorkflowDefinitionService {

    private final WorkflowRepository workflowRepository;
    private final WorkflowVersionRepository workflowVersionRepository;
    private final WorkflowNodeRepository workflowNodeRepository;
    private final WorkflowEdgeRepository workflowEdgeRepository;
    private final WorkflowGraphValidationService graphValidationService;
    private final WorkflowEntityContextProviderRegistry entityContextProviderRegistry;

    public UUID createWorkflow(UUID tenantId, String name) {
        return workflowRepository.save(Workflow.builder()
            .tenantId(tenantId)
            .name(name.trim())
            .status(WorkflowStatus.DRAFT)
            .build()).getId();
    }

    private static final java.util.Set<String> SORTABLE_FIELDS = ListSorting.sortable(
            "name", "status");

    @Transactional(readOnly = true)
    public Page<Workflow> listWorkflows(UUID tenantId, int page, int size) {
        return listWorkflows(tenantId, null, null, page, size);
    }

    @Transactional(readOnly = true)
    public Page<Workflow> listWorkflows(UUID tenantId, String sort, String direction, int page, int size) {
        return workflowRepository.findByTenantIdAndDeletedFalse(
            tenantId,
            ListSorting.pageRequest(page, size, sort, direction, SORTABLE_FIELDS)
        );
    }

    @Transactional(readOnly = true)
    public Workflow getWorkflow(UUID tenantId, UUID workflowId) {
        return requireWorkflow(workflowId, tenantId);
    }

    @Transactional(readOnly = true)
    public Map<UUID, UUID> getActiveVersionIds(UUID tenantId) {
        return workflowVersionRepository
            .findByTenantIdAndStatusAndDeletedFalse(tenantId, WorkflowVersionStatus.ACTIVE)
            .stream()
            .collect(Collectors.toMap(
                version -> version.getWorkflow().getId(),
                WorkflowVersion::getId,
                (first, second) -> first
            ));
    }

    @Transactional(readOnly = true)
    public List<WorkflowVersionResponse> listVersions(UUID tenantId, UUID workflowId) {
        requireWorkflow(workflowId, tenantId);

        return workflowVersionRepository
            .findByWorkflowIdAndTenantIdAndDeletedFalseOrderByVersionNumberDesc(workflowId, tenantId)
            .stream()
            .map(this::toVersionResponse)
            .toList();
    }

    @Transactional(readOnly = true)
    public WorkflowVersion getVersion(UUID tenantId, UUID versionId) {
        return requireVersion(tenantId, versionId);
    }

    @Transactional(readOnly = true)
    public WorkflowGraphResponse getGraph(UUID tenantId, UUID versionId) {
        WorkflowVersion version = requireVersion(tenantId, versionId);

        List<WorkflowNode> nodes = workflowNodeRepository
            .findByTenantIdAndWorkflowVersionIdAndDeletedFalse(tenantId, versionId)
            .stream()
            .sorted(Comparator.comparing(WorkflowNode::getCreatedAt)
                .thenComparing(WorkflowNode::getNodeKey))
            .toList();
        List<WorkflowEdge> edges = workflowEdgeRepository
            .findByTenantIdAndWorkflowVersionIdAndDeletedFalse(tenantId, versionId)
            .stream()
            .sorted(Comparator.comparing(WorkflowEdge::getCreatedAt))
            .toList();

        return new WorkflowGraphResponse(
            toVersionResponse(version),
            nodes.stream().map(this::toGraphNodeResponse).toList(),
            edges.stream().map(this::toGraphEdgeResponse).toList()
        );
    }

    private WorkflowVersionResponse toVersionResponse(WorkflowVersion version) {
        return new WorkflowVersionResponse(
            version.getId(),
            version.getWorkflow().getId(),
            version.getVersionNumber(),
            version.getStatus(),
            version.getTriggerEntityType(),
            version.getTriggerEventType(),
            version.getTriggerFilter(),
            version.getCreatedAt(),
            version.getUpdatedAt()
        );
    }

    private WorkflowGraphNodeResponse toGraphNodeResponse(WorkflowNode node) {
        return new WorkflowGraphNodeResponse(
            node.getId(),
            node.getNodeKey(),
            node.getNodeType(),
            node.getName(),
            node.getConfiguration(),
            node.getCreatedAt(),
            node.getUpdatedAt()
        );
    }

    private WorkflowGraphEdgeResponse toGraphEdgeResponse(WorkflowEdge edge) {
        return new WorkflowGraphEdgeResponse(
            edge.getId(),
            edge.getSourceNode().getId(),
            edge.getTargetNode().getId(),
            edge.getEdgeKey(),
            edge.getConfiguration(),
            edge.getCreatedAt(),
            edge.getUpdatedAt()
        );
    }

    public UUID createDraftVersion(UUID tenantId, UUID workflowId, WorkflowVersionCreateRequest request) {
        Workflow workflow = workflowRepository.findByIdAndTenantIdAndDeletedFalse(workflowId, tenantId)
            .orElseThrow(() -> notFound("Workflow not found"));
        int nextVersion = workflowVersionRepository
            .findByWorkflowIdAndTenantIdAndDeletedFalseOrderByVersionNumberDesc(workflowId, tenantId)
            .stream().findFirst().map(version -> version.getVersionNumber() + 1).orElse(1);

        String entityType = request.getTriggerEntityType() == null
                ? "" : request.getTriggerEntityType().trim().toUpperCase(Locale.ROOT);
        String eventType = request.getTriggerEventType() == null
                ? "" : request.getTriggerEventType().trim().toUpperCase(Locale.ROOT);
        if (entityType.isBlank() || eventType.isBlank()) {
            throw new BusinessException("WORKFLOW_TRIGGER_REQUIRED", "Trigger entityType and eventType are required");
        }
        requireSupportedTriggerEntityType(entityType);

        try {
            return workflowVersionRepository.save(WorkflowVersion.builder()
                .tenantId(tenantId)
                .workflow(workflow)
                .versionNumber(nextVersion)
                .status(WorkflowVersionStatus.DRAFT)
                .triggerEntityType(entityType)
                .triggerEventType(eventType)
                .triggerFilter(normalizeTriggerFilter(request.getTriggerFilter()))
                .build()).getId();
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessException("WORKFLOW_CONCURRENT_DRAFT", "Another version was created concurrently. Refresh and try again.");
        }
    }

    public UUID cloneVersionAsDraft(UUID tenantId, UUID sourceVersionId) {
        WorkflowVersion source = requireVersion(tenantId, sourceVersionId);
        Workflow workflow = source.getWorkflow();

        // Prevent unlimited drafts — one DRAFT per workflow at a time
        workflowVersionRepository.findFirstByWorkflowIdAndTenantIdAndStatusAndDeletedFalse(
                workflow.getId(), tenantId, WorkflowVersionStatus.DRAFT)
            .ifPresent(existing -> {
                throw new BusinessException("WORKFLOW_DRAFT_EXISTS",
                    "A draft version already exists (v" + existing.getVersionNumber() + "). Please edit the existing draft.");
            });

        int nextVersion = workflowVersionRepository
            .findByWorkflowIdAndTenantIdAndDeletedFalseOrderByVersionNumberDesc(workflow.getId(), tenantId)
            .stream().findFirst().map(v -> v.getVersionNumber() + 1).orElse(1);

        WorkflowVersion draft;
        try {
            draft = workflowVersionRepository.save(WorkflowVersion.builder()
                .tenantId(tenantId)
                .workflow(workflow)
                .versionNumber(nextVersion)
                .status(WorkflowVersionStatus.DRAFT)
                .triggerEntityType(source.getTriggerEntityType())
                .triggerEventType(source.getTriggerEventType())
                .triggerFilter(source.getTriggerFilter() == null ? null : new java.util.HashMap<>(source.getTriggerFilter()))
                .build());
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessException("WORKFLOW_CONCURRENT_DRAFT", "Another version was created concurrently. Refresh and try again.");
        }

        // Copy nodes
        List<WorkflowNode> sourceNodes = workflowNodeRepository
            .findByTenantIdAndWorkflowVersionIdAndDeletedFalse(tenantId, sourceVersionId);
        Map<UUID, WorkflowNode> nodeIdMap = new java.util.HashMap<>();
        for (WorkflowNode sourceNode : sourceNodes) {
            Map<String, Object> cfgCopy = sourceNode.getConfiguration() == null ? null : new java.util.HashMap<>(sourceNode.getConfiguration());
            WorkflowNode copy = WorkflowNode.builder()
                .tenantId(tenantId)
                .workflowVersion(draft)
                .nodeKey(sourceNode.getNodeKey())
                .nodeType(sourceNode.getNodeType())
                .name(sourceNode.getName())
                .configuration(cfgCopy)
                .build();
            WorkflowNode saved = workflowNodeRepository.save(copy);
            nodeIdMap.put(sourceNode.getId(), saved);
        }

        // Copy edges
        List<WorkflowEdge> sourceEdges = workflowEdgeRepository
            .findByTenantIdAndWorkflowVersionIdAndDeletedFalse(tenantId, sourceVersionId);
        for (WorkflowEdge sourceEdge : sourceEdges) {
            WorkflowNode newSource = nodeIdMap.get(sourceEdge.getSourceNode().getId());
            WorkflowNode newTarget = nodeIdMap.get(sourceEdge.getTargetNode().getId());
            if (newSource == null || newTarget == null) continue;
            Map<String, Object> edgeCfgCopy = sourceEdge.getConfiguration() == null ? null : new java.util.HashMap<>(sourceEdge.getConfiguration());
            WorkflowEdge copyEdge = WorkflowEdge.builder()
                .tenantId(tenantId)
                .workflowVersion(draft)
                .sourceNode(newSource)
                .targetNode(newTarget)
                .edgeKey(sourceEdge.getEdgeKey())
                .configuration(edgeCfgCopy)
                .build();
            workflowEdgeRepository.save(copyEdge);
        }

        return draft.getId();
    }

    public void updateDraftVersionTrigger(UUID tenantId, UUID versionId, com.shivang.crm.modules.workflow.dto.WorkflowVersionUpdateRequest request) {
        WorkflowVersion version = requireDraftVersion(tenantId, versionId);
        String entityType = request.getTriggerEntityType() == null ? "" : request.getTriggerEntityType().trim().toUpperCase(Locale.ROOT);
        String eventType = request.getTriggerEventType() == null ? "" : request.getTriggerEventType().trim().toUpperCase(Locale.ROOT);
        if (entityType.isBlank() || eventType.isBlank()) {
            throw new BusinessException("WORKFLOW_TRIGGER_REQUIRED", "Trigger entityType and eventType are required");
        }
        requireSupportedTriggerEntityType(entityType);
        version.setTriggerEntityType(entityType);
        version.setTriggerEventType(eventType);
        version.setTriggerFilter(normalizeTriggerFilter(request.getTriggerFilter()));
        workflowVersionRepository.save(version);
        // Also keep TRIGGER node in sync if it exists — single trigger invariant
        workflowNodeRepository.findByTenantIdAndWorkflowVersionIdAndDeletedFalse(tenantId, versionId).stream()
            .filter(n -> n.getNodeType() == com.shivang.crm.modules.workflow.entity.WorkflowNodeType.TRIGGER)
            .findFirst()
            .ifPresent(trigger -> {
                java.util.Map<String, Object> cfg = trigger.getConfiguration() == null ? new java.util.HashMap<>() : new java.util.HashMap<>(trigger.getConfiguration());
                cfg.put("entityType", entityType);
                cfg.put("eventType", eventType);
                if (request.getTriggerFilter() != null) {
                    cfg.put("triggerFilter", normalizeTriggerFilter(request.getTriggerFilter()));
                } else {
                    cfg.remove("triggerFilter");
                }
                trigger.setConfiguration(cfg);
                workflowNodeRepository.save(trigger);
            });
    }

    /**
     * L3.0-P1 Change C: a workflow trigger must reference an entity type the
     * engine can actually resolve. WorkflowEntityContextProviderRegistry is the
     * single source of truth for that vocabulary, so a typo such as "TICKETS"
     * is rejected at the definition boundary instead of being persisted,
     * activated, and then silently never matching any canonical event.
     *
     * <p>Does not change trigger matching semantics: WorkflowTriggerService
     * still matches on exact entityType/eventType strings.
     */
    private void requireSupportedTriggerEntityType(String entityType) {
        if (!entityContextProviderRegistry.supports(entityType)) {
            throw new BusinessException("WORKFLOW_TRIGGER_ENTITY_TYPE_UNSUPPORTED",
                "Trigger entityType is not supported: " + entityType
                    + ". Supported types: "
                    + entityContextProviderRegistry.supportedEntityTypes().stream().sorted().collect(Collectors.joining(", ")));
        }
    }

    private Map<String, Object> normalizeTriggerFilter(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) return null;
        Object logicObj = raw.get("logic");
        Object conditionsObj = raw.get("conditions");
        if (!(conditionsObj instanceof java.util.List<?> conditions) || conditions.isEmpty()) {
            return null;
        }
        String logic = logicObj == null ? "AND" : String.valueOf(logicObj).trim().toUpperCase();
        if (!"AND".equals(logic) && !"OR".equals(logic)) logic = "AND";
        // Keep only well-formed conditions; validation will catch the rest
        java.util.List<Map<String, Object>> normalizedConditions = new java.util.ArrayList<>();
        for (Object cond : conditions) {
            if (!(cond instanceof Map<?,?> map)) continue;
            Object field = map.get("field");
            Object operator = map.get("operator");
            if (field == null || String.valueOf(field).isBlank() || operator == null || String.valueOf(operator).isBlank()) continue;
            java.util.Map<String, Object> nc = new java.util.HashMap<>();
            nc.put("field", String.valueOf(field).trim());
            nc.put("operator", String.valueOf(operator).trim().toUpperCase());
            nc.put("value", map.get("value"));
            normalizedConditions.add(nc);
        }
        if (normalizedConditions.isEmpty()) return null;
        java.util.Map<String, Object> out = new java.util.HashMap<>();
        out.put("logic", logic);
        out.put("conditions", normalizedConditions);
        return out;
    }

    public UUID addNode(UUID tenantId, UUID versionId, WorkflowNodeRequest request) {
        WorkflowVersion version = requireDraftVersion(tenantId, versionId);
        if (workflowNodeRepository.findByTenantIdAndWorkflowVersionIdAndNodeKeyAndDeletedFalse(tenantId, versionId, request.getNodeKey()).isPresent()) {
            throw new BusinessException("WORKFLOW_DUPLICATE_NODE_KEY", "Node key already exists in this workflow version");
        }
        return workflowNodeRepository.save(WorkflowNode.builder()
            .tenantId(tenantId)
            .workflowVersion(version)
            .nodeKey(request.getNodeKey().trim())
            .nodeType(request.getNodeType())
            .name(request.getName().trim())
            .configuration(request.getConfiguration())
            .build()).getId();
    }

    public void updateNode(UUID tenantId, UUID versionId, UUID nodeId, WorkflowNodeRequest request) {
        requireDraftVersion(tenantId, versionId);
        WorkflowNode node = workflowNodeRepository.findByIdAndTenantIdAndWorkflowVersionIdAndDeletedFalse(nodeId, tenantId, versionId)
            .orElseThrow(() -> notFound("Workflow node not found"));
        workflowNodeRepository.findByTenantIdAndWorkflowVersionIdAndNodeKeyAndDeletedFalse(tenantId, versionId, request.getNodeKey())
            .filter(existing -> !existing.getId().equals(nodeId))
            .ifPresent(existing -> { throw new BusinessException("WORKFLOW_DUPLICATE_NODE_KEY", "Node key already exists in this workflow version"); });
        node.setNodeKey(request.getNodeKey().trim());
        node.setNodeType(request.getNodeType());
        node.setName(request.getName().trim());
        node.setConfiguration(request.getConfiguration());
    }

    public void deleteNode(UUID tenantId, UUID versionId, UUID nodeId, UUID userId) {
        requireDraftVersion(tenantId, versionId);
        WorkflowNode node = workflowNodeRepository.findByIdAndTenantIdAndWorkflowVersionIdAndDeletedFalse(nodeId, tenantId, versionId)
            .orElseThrow(() -> notFound("Workflow node not found"));
        node.softDelete(userId);
    }

    public UUID addEdge(UUID tenantId, UUID versionId, WorkflowEdgeRequest request) {
        WorkflowVersion version = requireDraftVersion(tenantId, versionId);
        WorkflowNode source = workflowNodeRepository.findByIdAndTenantIdAndWorkflowVersionIdAndDeletedFalse(request.getSourceNodeId(), tenantId, versionId)
            .orElseThrow(() -> new BusinessException("WORKFLOW_CROSS_VERSION_EDGE", "Source node is not in this workflow version"));
        WorkflowNode target = workflowNodeRepository.findByIdAndTenantIdAndWorkflowVersionIdAndDeletedFalse(request.getTargetNodeId(), tenantId, versionId)
            .orElseThrow(() -> new BusinessException("WORKFLOW_CROSS_VERSION_EDGE", "Target node is not in this workflow version"));
        if (source.getNodeType() == WorkflowNodeType.END) {
            throw new BusinessException("WORKFLOW_END_OUTGOING_EDGE", "END nodes cannot have outgoing edges");
        }
        return workflowEdgeRepository.save(WorkflowEdge.builder()
            .tenantId(tenantId)
            .workflowVersion(version)
            .sourceNode(source)
            .targetNode(target)
            .edgeKey(request.getEdgeKey())
            .configuration(request.getConfiguration())
            .build()).getId();
    }

    public void updateEdge(UUID tenantId, UUID versionId, UUID edgeId, WorkflowEdgeRequest request) {
        requireDraftVersion(tenantId, versionId);
        WorkflowEdge edge = workflowEdgeRepository.findByIdAndTenantIdAndWorkflowVersionIdAndDeletedFalse(edgeId, tenantId, versionId)
            .orElseThrow(() -> notFound("Workflow edge not found"));
        WorkflowNode source = workflowNodeRepository.findByIdAndTenantIdAndWorkflowVersionIdAndDeletedFalse(request.getSourceNodeId(), tenantId, versionId)
            .orElseThrow(() -> new BusinessException("WORKFLOW_CROSS_VERSION_EDGE", "Source node is not in this workflow version"));
        WorkflowNode target = workflowNodeRepository.findByIdAndTenantIdAndWorkflowVersionIdAndDeletedFalse(request.getTargetNodeId(), tenantId, versionId)
            .orElseThrow(() -> new BusinessException("WORKFLOW_CROSS_VERSION_EDGE", "Target node is not in this workflow version"));
        if (source.getNodeType() == WorkflowNodeType.END) {
            throw new BusinessException("WORKFLOW_END_OUTGOING_EDGE", "END nodes cannot have outgoing edges");
        }
        edge.setSourceNode(source);
        edge.setTargetNode(target);
        edge.setEdgeKey(request.getEdgeKey());
        edge.setConfiguration(request.getConfiguration());
    }

    public void deleteEdge(UUID tenantId, UUID versionId, UUID edgeId, UUID userId) {
        requireDraftVersion(tenantId, versionId);
        WorkflowEdge edge = workflowEdgeRepository.findByIdAndTenantIdAndWorkflowVersionIdAndDeletedFalse(edgeId, tenantId, versionId)
            .orElseThrow(() -> notFound("Workflow edge not found"));
        edge.softDelete(userId);
    }

    @Transactional(readOnly = true)
    public List<WorkflowGraphValidationError> validate(UUID tenantId, UUID versionId) {
        requireVersion(tenantId, versionId);
        return graphValidationService.validate(tenantId, versionId);
    }

    public void activate(UUID tenantId, UUID versionId) {
        WorkflowVersion version = requireDraftVersion(tenantId, versionId);
        List<WorkflowGraphValidationError> errors = graphValidationService.validate(tenantId, versionId);
        if (!errors.isEmpty()) {
            throw new BusinessException("WORKFLOW_INVALID_GRAPH", errors.stream().map(error -> error.code() + ": " + error.message()).reduce((left, right) -> left + "; " + right).orElse("Workflow graph is invalid"));
        }
        try {
            workflowVersionRepository
                .findByWorkflowIdAndTenantIdAndDeletedFalseOrderByVersionNumberDesc(version.getWorkflow().getId(), tenantId)
                .stream()
                .filter(existing -> existing.getStatus() == WorkflowVersionStatus.ACTIVE)
                .forEach(existing -> existing.setStatus(WorkflowVersionStatus.ARCHIVED));
            workflowVersionRepository.flush();
            version.setStatus(WorkflowVersionStatus.ACTIVE);
            version.getWorkflow().setStatus(WorkflowStatus.ACTIVE);
            workflowVersionRepository.flush();
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessException("WORKFLOW_CONCURRENT_ACTIVATION", "Another version was activated concurrently. Refresh and try again.");
        }
    }

    public void deactivate(UUID tenantId, UUID workflowId) {
        Workflow workflow = workflowRepository.findByIdAndTenantIdAndDeletedFalse(workflowId, tenantId)
            .orElseThrow(() -> notFound("Workflow not found"));
        if (workflow.getStatus() != WorkflowStatus.ACTIVE) {
            throw new BusinessException("WORKFLOW_NOT_ACTIVE", "Only ACTIVE workflows can be deactivated");
        }
        workflow.setStatus(WorkflowStatus.INACTIVE);
    }

    public void activateWorkflow(UUID tenantId, UUID workflowId) {
        Workflow workflow = workflowRepository.findByIdAndTenantIdAndDeletedFalse(workflowId, tenantId)
            .orElseThrow(() -> notFound("Workflow not found"));
        if (workflow.getStatus() == WorkflowStatus.ACTIVE) {
            throw new BusinessException("WORKFLOW_ALREADY_ACTIVE", "Workflow is already active");
        }
        if (workflow.getStatus() != WorkflowStatus.INACTIVE) {
            throw new BusinessException("WORKFLOW_NOT_INACTIVE", "Only INACTIVE workflows can be activated");
        }
        workflowVersionRepository.findFirstByWorkflowIdAndTenantIdAndStatusAndDeletedFalse(
                workflowId, tenantId, WorkflowVersionStatus.ACTIVE)
            .orElseThrow(() -> new BusinessException("WORKFLOW_NO_ACTIVE_VERSION",
                "Cannot activate workflow without an active version. Create and activate a version first."));
        workflow.setStatus(WorkflowStatus.ACTIVE);
        workflowRepository.save(workflow);
    }

    private Workflow requireWorkflow(UUID workflowId, UUID tenantId) {
        return workflowRepository.findByIdAndTenantIdAndDeletedFalse(workflowId, tenantId)
            .orElseThrow(() -> notFound("Workflow not found"));
    }

    private WorkflowVersion requireDraftVersion(UUID tenantId, UUID versionId) {
        WorkflowVersion version = requireVersion(tenantId, versionId);
        if (version.getStatus() != WorkflowVersionStatus.DRAFT) {
            throw new BusinessException("WORKFLOW_VERSION_IMMUTABLE", "Only DRAFT workflow versions can be modified");
        }
        return version;
    }

    private WorkflowVersion requireVersion(UUID tenantId, UUID versionId) {
        WorkflowVersion version = workflowVersionRepository.findByIdAndTenantIdAndDeletedFalse(versionId, tenantId)
            .orElseThrow(() -> notFound("Workflow version not found"));
        if (version.getWorkflow() == null || !tenantId.equals(version.getWorkflow().getTenantId())) {
            throw new BusinessException("WORKFLOW_CROSS_TENANT_REFERENCE", "Workflow version does not belong to this tenant");
        }
        return version;
    }

    private BusinessException notFound(String message) {
        return new BusinessException("NOT_FOUND", message);
    }
}