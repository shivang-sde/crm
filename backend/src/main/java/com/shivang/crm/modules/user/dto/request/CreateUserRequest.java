package com.shivang.crm.modules.user.dto.request;

import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class CreateUserRequest {
    @NotBlank(message = "Email is required")
    @Email(message = "Invalid email address")
    private String email;
    
    @NotBlank(message = "First name is required")
    private String firstName;
    
    @NotBlank(message = "Last name is required")
    private String lastName;
    
    @NotBlank(message = "Password is required")
    private String password;
    
    private UUID roleId; // Optional role to assign; tenant context users default to EMPLOYEE when omitted
    private UUID managerId;
    private Boolean isActive;
    private UUID tenantId; // Optional tenant target for platform-context tenant user creation
}
