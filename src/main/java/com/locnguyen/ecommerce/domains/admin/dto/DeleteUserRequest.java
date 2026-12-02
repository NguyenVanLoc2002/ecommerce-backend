package com.locnguyen.ecommerce.domains.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record DeleteUserRequest(
        @Schema(description = "Reason for soft delete. Maximum 500 characters.",
                requiredMode = Schema.RequiredMode.REQUIRED)
        String reason) {
}
