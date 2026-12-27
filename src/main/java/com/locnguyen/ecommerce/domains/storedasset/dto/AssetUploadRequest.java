package com.locnguyen.ecommerce.domains.storedasset.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record AssetUploadRequest(
        @NotNull UUID requestKey,
        @NotBlank @Size(max = 180) String filename,
        @NotBlank @Size(max = 40) String contentType,
        @Positive long sizeBytes,
        @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String sha256) {
}
