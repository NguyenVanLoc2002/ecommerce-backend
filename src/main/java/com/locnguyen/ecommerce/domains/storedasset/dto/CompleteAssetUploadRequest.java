package com.locnguyen.ecommerce.domains.storedasset.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

public record CompleteAssetUploadRequest(@Size(max = 13) List<@NotNull @Valid Part> parts) {
    public record Part(@Positive int number, @NotBlank @Size(max = 128) String etag) {}
}
