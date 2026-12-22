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
@Schema(name = "LeadIngestionAutoMappingRequest", description = "Request automatic field mapping for a source schema")
public class LeadIngestionAutoMappingRequest {

    @JsonProperty("eventId")
    private UUID eventId;

    @JsonProperty("sourceFields")
    private List<LeadIngestionSourceField> sourceFields;
}
