package com.shivang.crm.modules.commercial.dto;

import java.time.Instant;
import java.util.UUID;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class DirectoryExportRecord {
    private UUID userId;
    private String email;
    private String displayName;
    private String roleName;
    private Boolean isActive;
    private Boolean deleted;
    private Instant sourceUpdatedAt;
    private Instant snapshotSnapshotAt;
    private String snapshotId;
}
