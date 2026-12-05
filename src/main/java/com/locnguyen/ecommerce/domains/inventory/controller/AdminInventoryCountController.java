package com.locnguyen.ecommerce.domains.inventory.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Job;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Line;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Status;
import com.locnguyen.ecommerce.domains.inventory.count.CountReportWriter;
import com.locnguyen.ecommerce.domains.inventory.count.CountWorkbookReader;
import com.locnguyen.ecommerce.domains.inventory.service.InventoryCountService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping(AppConstants.API_V1 + "/admin/inventories/count-imports")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("denyAll()")
@RequiredArgsConstructor
@Validated
public class AdminInventoryCountController {

    private static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final InventoryCountService service;
    private final CountWorkbookReader reader;
    private final CountReportWriter writer;

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('permission:inventory.write')")
    public ResponseEntity<ApiResponse<Job>> upload(@RequestParam("file") MultipartFile file) throws IOException {
        service.requireUploadAccess();
        Job job = service.stage(reader.read(file.getInputStream()));
        HttpStatus status = job.status() == Status.QUEUED ? HttpStatus.ACCEPTED : HttpStatus.OK;
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(ApiResponse.success(job));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:inventory.write')")
    public ResponseEntity<ApiResponse<Job>> status(@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(service.get(id)));
    }

    @GetMapping("/{id}/rows")
    @PreAuthorize("hasAuthority('permission:inventory.write')")
    public ResponseEntity<ApiResponse<PagedResponse<Line>>> rows(@PathVariable UUID id,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(service.rows(id, page, size)));
    }

    @PostMapping(path = "/{id}/commit", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('permission:inventory.write')")
    public ResponseEntity<ApiResponse<Job>> commit(@PathVariable UUID id, @Valid @RequestBody CommitRequest request) {
        Job job = service.commit(id, request.previewToken());
        if (job.status() == Status.CONFLICT) {
            var conflict = ErrorCode.CONCURRENT_MODIFICATION;
            return ResponseEntity.status(HttpStatus.CONFLICT).cacheControl(CacheControl.noStore())
                    .body(ApiResponse.<Job>builder().code(conflict.getCode()).message(conflict.getDefaultMessage())
                            .data(job).timestamp(Instant.now().toString()).build());
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(job));
    }

    @GetMapping("/{id}/result")
    @PreAuthorize("hasAuthority('permission:inventory.write')")
    public ResponseEntity<byte[]> report(@PathVariable UUID id) {
        byte[] content = writer.write(service.report(id));
        return ResponseEntity.ok().contentType(XLSX).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("inventory-count-result-" + id + ".xlsx").build().toString())
                .body(content);
    }

    public record CommitRequest(@NotNull UUID previewToken) {
    }
}
