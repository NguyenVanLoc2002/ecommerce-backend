package com.locnguyen.ecommerce.domains.inventory.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.deser.std.StdScalarDeserializer;
import com.locnguyen.ecommerce.domains.inventory.enums.StockMovementType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.IOException;
import java.util.UUID;

@Data
@Schema(description = "Adjust stock request — manual inventory adjustment")
public class AdjustStockRequest {

    @NotNull(message = "Variant ID is required")
    @Schema(example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private UUID variantId;

    @NotNull(message = "Warehouse ID is required")
    @Schema(example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private UUID warehouseId;

    @NotNull(message = "Quantity is required")
    @JsonDeserialize(using = QuantityDeserializer.class)
    @Schema(example = "-2", description = "Nonzero signed delta for ADJUST; positive quantity otherwise",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private Integer quantity;

    @NotNull(message = "Movement type is required")
    @JsonDeserialize(using = MovementTypeDeserializer.class)
    @Schema(example = "IMPORT", allowableValues = {"ADJUST", "IMPORT", "EXPORT", "RETURN"},
            requiredMode = Schema.RequiredMode.REQUIRED)
    private StockMovementType movementType;

    @PositiveOrZero
    @Schema(description = "Optional inventory version observed before submitting")
    private Long expectedVersion;

    @Size(max = 500)
    @Schema(example = "Nhập hàng mới từ nhà cung cấp ABC")
    private String note;

    static final class QuantityDeserializer extends StdScalarDeserializer<Integer> {
        QuantityDeserializer() {
            super(Integer.class);
        }

        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return context.reportInputMismatch(Integer.class, "Quantity must be a JSON integer");
            }
            return parser.getIntValue();
        }
    }

    static final class MovementTypeDeserializer extends StdScalarDeserializer<StockMovementType> {
        MovementTypeDeserializer() {
            super(StockMovementType.class);
        }

        @Override
        public StockMovementType deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return context.reportInputMismatch(StockMovementType.class, "Movement type must be an enum name");
            }

            String name = parser.getText();
            try {
                return StockMovementType.valueOf(name);
            } catch (IllegalArgumentException ex) {
                throw context.weirdStringException(name, StockMovementType.class, "Unknown stock movement type");
            }
        }
    }
}
