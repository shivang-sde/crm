package com.shivang.crm.modules.workflow.service;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.workflow.entity.WorkflowExecution;
import com.shivang.crm.modules.workflow.entity.WorkflowExecutionStatus;
import com.shivang.crm.modules.workflow.entity.WorkflowNodeExecution;
import com.shivang.crm.modules.workflow.repository.WorkflowExecutionRepository;
import com.shivang.crm.modules.workflow.repository.WorkflowNodeExecutionRepository;
import com.shivang.crm.shared.exception.BusinessException;
import com.shivang.crm.shared.sort.ListSorting;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class WorkflowExecutionQueryService {

    private final WorkflowExecutionRepository workflowExecutionRepository;
    private final WorkflowNodeExecutionRepository workflowNodeExecutionRepository;

    private static final java.util.Set<String> SORTABLE_FIELDS = ListSorting.sortable(
            "status", "entityType", "entityId", "eventType", "startedAt", "completedAt");

    @Transactional(readOnly = true)
    public Page<WorkflowExecution> list(
        UUID tenantId,
        WorkflowExecutionStatus status,
        UUID workflowId,
        String entityType,
        UUID entityId,
        int page,
        int size
    ) {
        return list(tenantId, status, workflowId, entityType, entityId, null, null, page, size);
    }

    @Transactional(readOnly = true)
    public Page<WorkflowExecution> list(
        UUID tenantId,
        WorkflowExecutionStatus status,
        UUID workflowId,
        String entityType,
        UUID entityId,
        String sort,
        String direction,
        int page,
        int size
    ) {
        Pageable pageable = ListSorting.pageRequest(page, size, sort, direction, SORTABLE_FIELDS);
        return workflowExecutionRepository.findByTenantIdWithFilters(tenantId, status, workflowId, entityType, entityId, pageable);
    }

    @Transactional(readOnly = true)
    public WorkflowExecution getExecution(UUID tenantId, UUID executionId) {
        return workflowExecutionRepository.findByIdAndTenantIdAndDeletedFalse(executionId, tenantId)
            .orElseThrow(() -> new BusinessException("NOT_FOUND", "Workflow execution not found"));
    }

    @Transactional(readOnly = true)
    public List<WorkflowNodeExecution> getNodeExecutions(UUID tenantId, UUID executionId) {
        return workflowNodeExecutionRepository.findByTenantIdAndWorkflowExecutionIdAndDeletedFalseOrderByCreatedAtAsc(tenantId, executionId);
    }
}
