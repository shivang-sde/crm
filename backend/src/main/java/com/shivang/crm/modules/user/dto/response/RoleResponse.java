package com.shivang.crm.modules.user.dto.response;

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
public class RoleResponse {
    private UUID id;
    private String name;
    private String level;
    private String description;
    private Boolean isDefault;
    private Integer userCount;
    private List<RoleUserResponse> users;
    private List<PermissionResponse> permissions;
}
