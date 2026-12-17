package com.shivang.crm.modules.commercial.dto;

import lombok.Builder;
import lombok.Data;
import org.springframework.data.domain.Pageable;

@Data
@Builder
public class DirectoryExportRequest {
    private String rawApiKey;
    private String scope;
    private Pageable pageable;
}
