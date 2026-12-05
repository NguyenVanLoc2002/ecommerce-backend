package com.locnguyen.ecommerce.domains.inventory.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.inventory.dto.InventoryExportRequest;
import com.locnguyen.ecommerce.domains.inventory.dto.InventoryFilter;
import com.locnguyen.ecommerce.domains.inventory.export.InventoryExportRow;
import com.locnguyen.ecommerce.domains.inventory.export.InventoryWorkbookWriter;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryExportRepository;
import com.locnguyen.ecommerce.domains.productvariant.enums.ProductVariantStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class InventoryExportService {

    private final InventoryExportRepository repository;
    private final InventoryWorkbookWriter writer;

    // Global inventory admins are the only actors with a verified warehouse scope.
    @PreAuthorize("hasAuthority('permission:inventory.export')")
    public ExportFile export(InventoryExportRequest request) {
        validateScope(request);
        Set<UUID> ids = request.inventoryIds() == null ? Set.of() : new HashSet<>(request.inventoryIds());
        List<InventoryExportRow> rows = request.mode() == InventoryExportRequest.Mode.TEMPLATE
                ? List.of()
                : repository.findRows(request.filter() == null ? new InventoryFilter() : request.filter(),
                        ids, InventoryExportRequest.MAX_ROWS + 1);

        if (rows.size() > InventoryExportRequest.MAX_ROWS) {
            throw new AppException(ErrorCode.INVENTORY_EXPORT_LIMIT_EXCEEDED);
        }
        if (!ids.isEmpty() && rows.size() != ids.size()) {
            throw new AppException(ErrorCode.INVENTORY_NOT_FOUND);
        }

        UUID countBatchCode = UUID.randomUUID();
        long warehouses = rows.stream().map(InventoryExportRow::warehouseId).distinct().count();
        return new ExportFile(countBatchCode, rows.size(), warehouses, writer.write(countBatchCode, rows));
    }

    private void validateScope(InventoryExportRequest request) {
        boolean hasFilter = request.filter() != null;
        boolean hasIds = request.inventoryIds() != null;
        boolean valid = switch (request.mode()) {
            case ALL, TEMPLATE -> !hasFilter && !hasIds;
            case FILTERED -> hasFilter && !hasIds;
            case SELECTED -> !hasFilter && hasIds && !request.inventoryIds().isEmpty();
        };
        if (!valid) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Export inputs do not match the requested mode");
        }
        if (hasFilter && request.filter().getVariantStatus() != null) {
            try {
                ProductVariantStatus status = ProductVariantStatus.valueOf(
                        request.filter().getVariantStatus().trim().toUpperCase(Locale.ROOT));
                request.filter().setVariantStatus(status.name());
            } catch (IllegalArgumentException ex) {
                throw new AppException(ErrorCode.VALIDATION_ERROR, "Unknown inventory variant status");
            }
        }
    }

    public record ExportFile(UUID countBatchCode, int rowCount, long warehouseCount, byte[] content) {
    }
}
