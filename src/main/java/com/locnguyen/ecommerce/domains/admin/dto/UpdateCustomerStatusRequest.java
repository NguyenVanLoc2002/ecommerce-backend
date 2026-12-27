package com.locnguyen.ecommerce.domains.admin.dto;

import com.locnguyen.ecommerce.domains.user.enums.UserStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
@Schema(description = "Admin update customer account status — propagates to the linked User")
public class UpdateCustomerStatusRequest {

    @Pattern(regexp = "[0-9]{1,19}:[0-9]{1,19}")
    @Schema(description = "Optional version from the current customer row for a conditional status update")
    private String writeVersion;

    @NotNull(message = "Status is required")
    @Schema(description = "New status for the linked user account",
            example = "LOCKED", requiredMode = Schema.RequiredMode.REQUIRED)
    private UserStatus status;
}
