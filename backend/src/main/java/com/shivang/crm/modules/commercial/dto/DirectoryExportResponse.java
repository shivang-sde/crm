package com.shivang.crm.modules.commercial.dto;

import lombok.Builder;
import lombok.Data;
import java.time.Instant;
import java.util.List;

@Data
@Builder
public class DirectoryExportResponse {
    private List<DirectoryExportRecord> records;
    private String snapshotId;
    private Boolean snapshotComplete;
    private Boolean hasMore;
    private Integer totalReceived;
    private Integer totalUnique;
    private String tenantId;
    private Instant snapshotBoundary;
}
