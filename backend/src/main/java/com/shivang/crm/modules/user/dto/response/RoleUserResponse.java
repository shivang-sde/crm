package com.shivang.crm.modules.user.dto.response;

import java.util.UUID;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class RoleUserResponse {
    private UUID id;
    private String firstName;
    private String lastName;
    private String email;
    private Boolean isActive;
}
