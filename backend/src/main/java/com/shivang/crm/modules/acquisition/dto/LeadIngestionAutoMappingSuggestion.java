package com.shivang.crm.modules.acquisition.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.shivang.crm.modules.acquisition.mapping.LeadIngestionTargetType;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(name = "LeadIngestionAutoMappingSuggestion", description = "Suggested automatic mapping between one source field and one CRM target")
public class LeadIngestionAutoMappingSuggestion {

    @JsonProperty("sourcePath")
    private String sourcePath;

    @JsonProperty("sourceType")
    private String sourceType;

    @JsonProperty("targetType")
    private LeadIngestionTargetType targetType;

    @JsonProperty("targetField")
    private String targetField;

    @JsonProperty("targetLabel")
    private String targetLabel;

    @JsonProperty("targetDataType")
    private String targetDataType;

    @JsonProperty("status")
    private LeadIngestionAutoMappingStatus status;

    @JsonProperty("reason")
    private String reason;

    @JsonProperty("compatibility")
    private String compatibility;

    @JsonProperty("mappingId")
    private UUID mappingId;

    @JsonProperty("autoApplied")
    private Boolean autoApplied;
}
