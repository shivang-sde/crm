package com.shivang.crm.modules.acquisition.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(name = "LeadIngestionAutoMappingResponse", description = "Automatic field mapping result for an ingestion source")
public class LeadIngestionAutoMappingResponse {

    @JsonProperty("configId")
    private UUID configId;

    @JsonProperty("suggestions")
    private List<LeadIngestionAutoMappingSuggestion> suggestions;

    @JsonProperty("createdCount")
    private Integer createdCount;

    @JsonProperty("preservedCount")
    private Integer preservedCount;

    @JsonProperty("requiredMissing")
    private List<String> requiredMissing;

    @JsonProperty("activationErrors")
    private List<String> activationErrors;
}
