package com.locnguyen.ecommerce.domains.inventory.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.domains.inventory.dto.InventoryExportRequest;
import com.locnguyen.ecommerce.domains.inventory.service.InventoryExportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(AppConstants.API_V1 + "/admin/inventories")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("denyAll()")
public class AdminInventoryExportController {

    private static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final InventoryExportService service;

    @Operation(summary = "Download an inventory XLSX export or physical count template")
    @PostMapping(value = "/export", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('permission:inventory.export')")
    public ResponseEntity<byte[]> export(@Valid @RequestBody InventoryExportRequest request) {
        var file = service.export(request);
        return ResponseEntity.ok()
                .contentType(XLSX)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("inventory-count-" + file.countBatchCode() + ".xlsx").build().toString())
                .header("X-Inventory-Row-Count", Integer.toString(file.rowCount()))
                .header("X-Inventory-Warehouse-Count", Long.toString(file.warehouseCount()))
                .body(file.content());
    }
}
