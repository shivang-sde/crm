package com.shivang.crm.modules.acquisition.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.shivang.crm.modules.acquisition.config.LeadIngestionConfig;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionAutoMappingRequest;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionAutoMappingResponse;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionAutoMappingStatus;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionAutoMappingSuggestion;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionFieldMappingRequest;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionFieldMappingResponse;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionSourceField;
import com.shivang.crm.modules.acquisition.dto.LeadIngestionTargetField;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionFieldMapping;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionTargetType;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionConfigRepository;
import com.shivang.crm.modules.acquisition.repository.LeadIngestionFieldMappingRepository;
import com.shivang.crm.shared.exception.BusinessException;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class LeadIngestionAutoMappingService {

    private final LeadIngestionConfigRepository leadIngestionConfigRepository;
    private final LeadIngestionFieldMappingRepository leadIngestionFieldMappingRepository;
    private final LeadIngestionMappingService leadIngestionMappingService;
    private final LeadIngestionTargetFieldService leadIngestionTargetFieldService;

    private static final Map<String, String> STANDARD_ALIASES = Map.ofEntries(
        Map.entry("firstname", "firstName"),
        Map.entry("first", "firstName"),
        Map.entry("givenname", "firstName"),
        Map.entry("firstnm", "firstName"),
        Map.entry("lastname", "lastName"),
        Map.entry("last", "lastName"),
        Map.entry("surname", "lastName"),
        Map.entry("familyname", "lastName"),
        Map.entry("email", "email"),
        Map.entry("emailaddress", "email"),
        Map.entry("mail", "email"),
        Map.entry("phone", "phone"),
        Map.entry("phonenumber", "phone"),
        Map.entry("mobile", "phone"),
        Map.entry("telephone", "phone"),
        Map.entry("tel", "phone"),
        Map.entry("company", "company"),
        Map.entry("companyname", "company"),
        Map.entry("organization", "company"),
        Map.entry("org", "company"),
        Map.entry("employer", "company"),
        Map.entry("score", "score"),
        Map.entry("leadscore", "score"),
        Map.entry("rating", "score"),
        Map.entry("status", "status"),
        Map.entry("leadstatus", "status"),
        Map.entry("source", "source"),
        Map.entry("leadsource", "source")
    );

    @Transactional(readOnly = true)
    public void assertConfigOwnership(UUID tenantId, UUID configId) {
        leadIngestionMappingService.assertConfigOwnership(tenantId, configId);
    }

    @Transactional(readOnly = true)
    public List<LeadIngestionAutoMappingSuggestion> suggest(
            UUID tenantId,
            UUID configId,
            List<LeadIngestionSourceField> sourceFields) {
        leadIngestionMappingService.assertConfigOwnership(tenantId, configId);
        return buildSuggestions(tenantId, configId, sourceFields, false).suggestions();
    }

    @Transactional
    public LeadIngestionAutoMappingResponse autoMap(
            UUID tenantId,
            UUID configId,
            List<LeadIngestionSourceField> sourceFields) {
        leadIngestionMappingService.assertConfigOwnership(tenantId, configId);
        BuildResult built = buildSuggestions(tenantId, configId, sourceFields, true);
        List<String> activationErrors = leadIngestionMappingService.findActivationErrors(tenantId, configId);
        return LeadIngestionAutoMappingResponse.builder()
            .configId(configId)
            .suggestions(built.suggestions())
            .createdCount(built.createdCount())
            .preservedCount(built.preservedCount())
            .requiredMissing(built.requiredMissing())
            .activationErrors(activationErrors)
            .build();
    }

    private BuildResult buildSuggestions(
            UUID tenantId,
            UUID configId,
            List<LeadIngestionSourceField> sourceFields,
            boolean apply) {
        List<LeadIngestionSourceField> sources = sourceFields == null ? List.of() : sourceFields;
        List<LeadIngestionTargetField> targets = leadIngestionTargetFieldService.listTargetFields(tenantId);

        List<LeadIngestionFieldMapping> existingMappings =
            leadIngestionFieldMappingRepository
                .findByTenantIdAndIngestionConfigIdAndDeletedFalseOrderByDisplayOrderAscCreatedAtAsc(tenantId, configId);

        Map<String, LeadIngestionFieldMapping> existingByTarget = new LinkedHashMap<>();
        for (LeadIngestionFieldMapping mapping : existingMappings) {
            existingByTarget.put(mapping.getTargetType() + ":" + mapping.getTargetField(), mapping);
        }

        Set<String> usedTargets = ConcurrentHashMap.newKeySet();
        for (LeadIngestionFieldMapping mapping : existingMappings) {
            if (Boolean.TRUE.equals(mapping.getActive())) {
                usedTargets.add(mapping.getTargetType() + ":" + mapping.getTargetField());
            }
        }

        List<LeadIngestionAutoMappingSuggestion> suggestions = new ArrayList<>();
        int createdCount = 0;
        int preservedCount = 0;

        for (int i = 0; i < sources.size(); i++) {
            LeadIngestionSourceField source = sources.get(i);
            String sourcePath = source.getPath() == null ? "" : source.getPath().trim();
            String sourceKey = lastSegment(sourcePath);
            String sourceType = source.getDetectedType() == null ? "NULL" : source.getDetectedType().name();

            List<LeadIngestionTargetField> candidates = findCandidates(sourceKey, sourceType, targets);

            if (sourcePath.isBlank()) {
                suggestions.add(LeadIngestionAutoMappingSuggestion.builder()
                    .sourcePath(sourcePath)
                    .sourceType(sourceType)
                    .status(LeadIngestionAutoMappingStatus.UNMATCHED)
                    .reason("Source path is required")
                    .compatibility("incompatible")
                    .autoApplied(false)
                    .build());
                continue;
            }

            if (candidates.isEmpty()) {
                suggestions.add(LeadIngestionAutoMappingSuggestion.builder()
                    .sourcePath(sourcePath)
                    .sourceType(sourceType)
                    .status(LeadIngestionAutoMappingStatus.UNMATCHED)
                    .reason("No compatible CRM field found for '" + sourceKey + "'")
                    .compatibility("incompatible")
                    .autoApplied(false)
                    .build());
                continue;
            }

            if (candidates.size() > 1) {
                suggestions.add(LeadIngestionAutoMappingSuggestion.builder()
                    .sourcePath(sourcePath)
                    .sourceType(sourceType)
                    .status(LeadIngestionAutoMappingStatus.AMBIGUOUS)
                    .reason("Multiple CRM fields match '" + sourceKey + "': " + candidateLabels(candidates))
                    .compatibility("warning")
                    .autoApplied(false)
                    .build());
                continue;
            }

            LeadIngestionTargetField target = candidates.get(0);
            String targetKey = target.getTargetType() + ":" + target.getFieldKey();
            String compatibility = compatibility(sourceType, target.getDataType());

            if ("incompatible".equals(compatibility)) {
                suggestions.add(LeadIngestionAutoMappingSuggestion.builder()
                    .sourcePath(sourcePath)
                    .sourceType(sourceType)
                    .targetType(target.getTargetType())
                    .targetField(target.getFieldKey())
                    .targetLabel(target.getLabel())
                    .targetDataType(target.getDataType())
                    .status(LeadIngestionAutoMappingStatus.TYPE_INCOMPATIBLE)
                    .reason("Source type " + sourceType + " is incompatible with CRM field type " + target.getDataType())
                    .compatibility(compatibility)
                    .autoApplied(false)
                    .build());
                continue;
            }

            LeadIngestionFieldMapping existing = existingByTarget.get(targetKey);
            if (existing != null) {
                if (sourcePath.equals(existing.getSourcePath())) {
                    preservedCount++;
                    suggestions.add(LeadIngestionAutoMappingSuggestion.builder()
                        .sourcePath(sourcePath)
                        .sourceType(sourceType)
                        .targetType(target.getTargetType())
                        .targetField(target.getFieldKey())
                        .targetLabel(target.getLabel())
                        .targetDataType(target.getDataType())
                        .status(LeadIngestionAutoMappingStatus.MANUALLY_MAPPED)
                        .reason("Existing mapping preserved")
                        .compatibility(compatibility)
                        .mappingId(existing.getId())
                        .autoApplied(false)
                        .build());
                    usedTargets.add(targetKey);
                    continue;
                }

                suggestions.add(LeadIngestionAutoMappingSuggestion.builder()
                    .sourcePath(sourcePath)
                    .sourceType(sourceType)
                    .targetType(target.getTargetType())
                    .targetField(target.getFieldKey())
                    .targetLabel(target.getLabel())
                    .targetDataType(target.getDataType())
                    .status(LeadIngestionAutoMappingStatus.AMBIGUOUS)
                    .reason("CRM field '" + target.getLabel() + "' is already mapped to another source")
                    .compatibility(compatibility)
                    .autoApplied(false)
                    .build());
                continue;
            }

            if (usedTargets.contains(targetKey)) {
                suggestions.add(LeadIngestionAutoMappingSuggestion.builder()
                    .sourcePath(sourcePath)
                    .sourceType(sourceType)
                    .targetType(target.getTargetType())
                    .targetField(target.getFieldKey())
                    .targetLabel(target.getLabel())
                    .targetDataType(target.getDataType())
                    .status(LeadIngestionAutoMappingStatus.AMBIGUOUS)
                    .reason("CRM field '" + target.getLabel() + "' would receive multiple incoming fields")
                    .compatibility(compatibility)
                    .autoApplied(false)
                    .build());
                continue;
            }

            // Auto-map candidate
            UUID mappingId = null;
            boolean autoApplied = false;
            if (apply) {
                try {
                    LeadIngestionFieldMappingRequest request = LeadIngestionFieldMappingRequest.builder()
                        .sourcePath(sourcePath)
                        .targetType(target.getTargetType())
                        .targetField(target.getFieldKey())
                        .transformType(com.shivang.crm.modules.acquisition.mapping.LeadIngestionTransformType.NONE)
                        .defaultValue(null)
                        .required(Boolean.TRUE.equals(target.getRequired()))
                        .active(true)
                        .displayOrder(i)
                        .build();
                    LeadIngestionFieldMappingResponse response =
                        leadIngestionMappingService.createMapping(tenantId, configId, request);
                    mappingId = response.getId();
                    autoApplied = true;
                    createdCount++;
                    usedTargets.add(targetKey);
                } catch (BusinessException ex) {
                    // Preserve existing user-defined mapping if duplicate target slipped through.
                    autoApplied = false;
                }
            } else {
                // Dry-run: mark as auto-mappable but do not persist.
                autoApplied = false;
            }

            suggestions.add(LeadIngestionAutoMappingSuggestion.builder()
                .sourcePath(sourcePath)
                .sourceType(sourceType)
                .targetType(target.getTargetType())
                .targetField(target.getFieldKey())
                .targetLabel(target.getLabel())
                .targetDataType(target.getDataType())
                .status(LeadIngestionAutoMappingStatus.AUTOMATICALLY_MAPPED)
                .reason(apply
                    ? (autoApplied ? "Automatically mapped and saved" : "Could not be saved: target already mapped")
                    : "Exact or safe alias match with compatible types")
                .compatibility(compatibility)
                .mappingId(mappingId)
                .autoApplied(autoApplied)
                .build());

            if (!apply) {
                usedTargets.add(targetKey);
            }
        }

        // Required missing
        List<String> requiredMissing = new ArrayList<>();
        for (LeadIngestionTargetField target : targets) {
            if (Boolean.TRUE.equals(target.getRequired())
                    && !usedTargets.contains(target.getTargetType() + ":" + target.getFieldKey())) {
                requiredMissing.add(target.getFieldKey());
            }
        }

        return new BuildResult(suggestions, createdCount, preservedCount, requiredMissing);
    }

    private List<LeadIngestionTargetField> findCandidates(
            String sourceKey,
            String sourceType,
            List<LeadIngestionTargetField> targets) {
        if (sourceKey == null || sourceKey.isBlank()) {
            return List.of();
        }
        String normalizedSource = normalizeKey(sourceKey);
        String aliasedTargetKey = STANDARD_ALIASES.get(normalizedSource);

        List<LeadIngestionTargetField> candidates = new ArrayList<>();
        for (LeadIngestionTargetField target : targets) {
            boolean exact = sourceKey.equals(target.getFieldKey());
            boolean normalized = !exact && normalizedSource.equals(normalizeKey(target.getFieldKey())) && !normalizedSource.isBlank();
            boolean alias = aliasedTargetKey != null && aliasedTargetKey.equals(target.getFieldKey());
            boolean labelMatch = !exact && !normalized && !alias
                && normalizedSource.equals(normalizeKey(target.getLabel())) && !normalizedSource.isBlank()
                && target.getTargetType() == LeadIngestionTargetType.CUSTOM_FIELD;

            if (exact || normalized || alias || labelMatch) {
                candidates.add(target);
            }
        }

        // If alias points to a target not in list, ignore.
        // Deduplicate by target key (should already be unique).
        return candidates;
    }

    private String compatibility(String sourceType, String targetDataType) {
        String src = sourceType == null ? "NULL" : sourceType.toUpperCase(Locale.ROOT);
        String tgt = targetDataType == null ? "STRING" : targetDataType.toUpperCase(Locale.ROOT);
        if (src.equals("NULL")) return "compatible";
        if (src.equals("OBJECT")) return "incompatible";
        if (src.equals("ARRAY")) {
            return tgt.equals("MULTISELECT") ? "compatible" : "incompatible";
        }
        if (src.equals("NUMBER")) {
            if (tgt.equals("NUMBER") || tgt.equals("INTEGER")) return "compatible";
            if (isStringLike(tgt) || tgt.equals("TEXT") || tgt.equals("TEXTAREA")) return "compatible";
            return "warning";
        }
        if (src.equals("BOOLEAN")) {
            if (tgt.equals("BOOLEAN")) return "compatible";
            if (isStringLike(tgt) || tgt.equals("TEXT") || tgt.equals("TEXTAREA")) return "compatible";
            return "warning";
        }
        // STRING source
        if (tgt.equals("NUMBER") || tgt.equals("INTEGER") || tgt.equals("BOOLEAN")) return "warning";
        if (tgt.equals("DATE")) return "compatible";
        if (isStringLike(tgt) || tgt.equals("TEXT") || tgt.equals("TEXTAREA") || tgt.equals("SELECT") || tgt.equals("MULTISELECT") || tgt.equals("EMAIL") || tgt.equals("PHONE") || tgt.equals("URL")) {
            return "compatible";
        }
        return "warning";
    }

    private boolean isStringLike(String type) {
        return type.equals("STRING") || type.equals("TEXT") || type.equals("TEXTAREA") || type.equals("EMAIL") || type.equals("PHONE") || type.equals("URL") || type.equals("SELECT");
    }

    private String lastSegment(String path) {
        if (path == null || path.isBlank()) return "";
        String[] parts = path.split("\\.");
        return parts[parts.length - 1].trim();
    }

    private String normalizeKey(String value) {
        if (value == null) return "";
        return value.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
    }

    private String candidateLabels(List<LeadIngestionTargetField> candidates) {
        List<String> labels = new ArrayList<>();
        for (LeadIngestionTargetField c : candidates) labels.add(c.getLabel());
        return String.join(", ", labels);
    }

    private record BuildResult(
        List<LeadIngestionAutoMappingSuggestion> suggestions,
        int createdCount,
        int preservedCount,
        List<String> requiredMissing) {
    }
}
