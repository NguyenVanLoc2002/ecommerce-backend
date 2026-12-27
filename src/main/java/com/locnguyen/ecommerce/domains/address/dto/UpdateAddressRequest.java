package com.locnguyen.ecommerce.domains.address.dto;

import com.locnguyen.ecommerce.common.validation.PhoneNumber;
import com.locnguyen.ecommerce.domains.address.enums.AddressType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * Update address request — all fields are optional.
 * Only provided fields will be updated; null fields are ignored.
 */
@Data
@Schema(description = "Update address request — only provided fields are updated")
public class UpdateAddressRequest {

    @Size(max = 100, message = "Receiver name must not exceed 100 characters")
    @Schema(example = "Nguyen Van Loc")
    private String receiverName;

    @PhoneNumber
    @Schema(example = "0912345678")
    private String phoneNumber;

    @Size(max = 255, message = "Street address must not exceed 255 characters")
    @Schema(example = "456 Le Loi, Ben Thanh")
    private String streetAddress;

    @Pattern(regexp = "[0-9]{2}", message = "Province code must contain 2 digits")
    @Schema(example = "01")
    private String provinceCode;

    @Pattern(regexp = "[0-9]{5}", message = "Ward code must contain 5 digits")
    @Schema(example = "00004")
    private String wardCode;

    @Null(message = "Use provinceCode and wardCode to update location")
    private String city;

    @Null(message = "Use provinceCode and wardCode to update location")
    private String district;

    @Null(message = "Use provinceCode and wardCode to update location")
    private String ward;

    @Size(max = 20, message = "Postal code must not exceed 20 characters")
    @Schema(example = "700000")
    private String postalCode;

    @Schema(description = "Address usage type", example = "SHIPPING")
    private AddressType addressType;

    @Schema(description = "Set as default address", example = "true")
    private Boolean isDefault;

    @Size(max = 50, message = "Label must not exceed 50 characters")
    @Schema(description = "Address label", example = "Office")
    private String label;
}
