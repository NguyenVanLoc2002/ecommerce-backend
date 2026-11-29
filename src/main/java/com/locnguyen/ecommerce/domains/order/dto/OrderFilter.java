package com.locnguyen.ecommerce.domains.order.dto;

import com.locnguyen.ecommerce.domains.order.enums.OrderStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.util.Set;

@Data
@Schema(description = "Order filter parameters")
public class OrderFilter {

    @Schema(description = "Filter by status (PENDING, AWAITING_PAYMENT, CONFIRMED, etc.)")
    private OrderStatus status;

    @Schema(description = "Optional comma-separated set of statuses. Combines with status by intersection.")
    @Size(max = 8)
    private Set<OrderStatus> statuses;

    @Schema(description = "Inclusive order creation date")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate createdFrom;

    @Schema(description = "Partial order code or purchased product name")
    @Size(max = 100)
    private String keyword;
}
