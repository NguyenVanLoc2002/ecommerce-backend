package com.locnguyen.ecommerce.domains.product.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ProductQuickEditRequest {
    @NotBlank @Pattern(regexp = "[0-9]+")
    private String writeVersion;
    @Size(max = 255)
    private String name;
    private Boolean featured;

    @JsonAnySetter
    public void rejectUnknown(String field, Object value) {
        throw new IllegalArgumentException("Unsupported quick edit field");
    }
}
