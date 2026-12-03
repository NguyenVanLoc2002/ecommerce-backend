package com.locnguyen.ecommerce.domains.brand.dto;

import com.locnguyen.ecommerce.domains.brand.enums.BrandStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "Update brand request — only provided fields are updated")
public class UpdateBrandRequest {

    @Pattern(regexp = "[0-9]{1,19}")
    @Schema(description = "Optional version from the current row for a conditional update")
    private String writeVersion;

    @Size(max = 100)
    private String name;

    @Size(max = 255)
    private String slug;

    private String logoUrl;

    @Size(max = 500)
    private String logoStorageKey;

    private String description;

    private BrandStatus status;
}
