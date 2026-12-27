package com.locnguyen.ecommerce.domains.product.dto;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record ProductReturnPolicyResetRequest(
    @NotBlank @Pattern(regexp = "[0-9]+") String writeVersion,
    @NotBlank @Pattern(regexp = "[a-f0-9]{64}") String dependencyRevision
) {}
