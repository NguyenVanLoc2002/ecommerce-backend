package com.locnguyen.ecommerce.domains.returns.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.common.response.PrivateFileResponse;
import com.locnguyen.ecommerce.domains.returns.service.ReturnDocuments;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetMetadata;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetUploadRequest;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetUploadResponse;
import com.locnguyen.ecommerce.domains.storedasset.dto.CompleteAssetUploadRequest;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetScope;
import com.locnguyen.ecommerce.domains.storedasset.service.AssetDownloadTickets;
import com.locnguyen.ecommerce.domains.storedasset.service.AssetUploads;
import com.locnguyen.ecommerce.domains.user.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping(AppConstants.API_V1 + "/admin/orders/{orderId}/returns/{returnId}/documents")
@PreAuthorize("denyAll()")
public class AdminReturnDocumentController {
    private final UserService users;
    private final ReturnDocuments documents;
    private final AssetUploads uploads;
    private final AssetDownloadTickets tickets;

    @GetMapping
    @PreAuthorize("hasAuthority('permission:return.read')")
    public ApiResponse<PagedResponse<AssetMetadata>> list(@PathVariable UUID orderId, @PathVariable UUID returnId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(PagedResponse.of(documents.list(scope(orderId, returnId), page, size)));
    }

    @PostMapping("/uploads")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<AssetUploadResponse> begin(@PathVariable UUID orderId, @PathVariable UUID returnId,
                                                 @Valid @RequestBody AssetUploadRequest body) {
        var scope = scope(orderId, returnId);
        return ApiResponse.created(uploads.begin(scope, body, () -> documents.requireWritable(orderId, scope)));
    }

    @GetMapping("/uploads/{id}")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<AssetUploadResponse> status(@PathVariable UUID orderId, @PathVariable UUID returnId,
                                                  @PathVariable UUID id) {
        return ApiResponse.success(uploads.status(scope(orderId, returnId), id));
    }

    @PostMapping("/uploads/{id}/parts/{part}")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ResponseEntity<ApiResponse<AssetUploadResponse.Target>> sign(@PathVariable UUID orderId,
            @PathVariable UUID returnId, @PathVariable UUID id, @PathVariable int part) {
        var scope = scope(orderId, returnId);
        var target = uploads.sign(scope, id, part, () -> documents.requireWritable(orderId, scope));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(target));
    }

    @PostMapping("/uploads/{id}/complete")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<AssetUploadResponse> complete(@PathVariable UUID orderId, @PathVariable UUID returnId,
            @PathVariable UUID id, @Valid @RequestBody(required = false) CompleteAssetUploadRequest request) {
        var scope = scope(orderId, returnId);
        return ApiResponse.success(uploads.complete(scope, id, request, () -> documents.requireWritable(orderId, scope)));
    }

    @DeleteMapping("/uploads/{id}")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<Void> abort(@PathVariable UUID orderId, @PathVariable UUID returnId, @PathVariable UUID id) {
        uploads.abort(scope(orderId, returnId), id);
        return ApiResponse.noContent();
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<AssetMetadata> attach(@PathVariable UUID orderId, @PathVariable UUID returnId,
            @PathVariable UUID id, @RequestParam(required = false) UUID replaces) {
        return ApiResponse.success(documents.attach(orderId, scope(orderId, returnId), id, replaces));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<Void> delete(@PathVariable UUID orderId, @PathVariable UUID returnId, @PathVariable UUID id) {
        documents.delete(orderId, scope(orderId, returnId), id);
        return ApiResponse.noContent();
    }

    @PostMapping("/{id}/download")
    @PreAuthorize("hasAuthority('permission:return.read')")
    public ResponseEntity<ApiResponse<AssetDownloadTickets.Ticket>> ticket(@PathVariable UUID orderId,
            @PathVariable UUID returnId, @PathVariable UUID id) {
        var scope = scope(orderId, returnId);
        documents.download(scope, id);
        String path = AppConstants.API_V1 + "/admin/orders/" + orderId + "/returns/" + returnId + "/documents/" + id + "/content";
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(tickets.issue(scope, id, path)));
    }

    @GetMapping("/{id}/content")
    @PreAuthorize("hasAuthority('permission:return.read')")
    public void read(@PathVariable UUID orderId, @PathVariable UUID returnId, @PathVariable UUID id,
                     @RequestParam String ticket, HttpServletRequest request, HttpServletResponse response) throws IOException {
        var scope = scope(orderId, returnId);
        tickets.requireValid(scope, id, ticket);
        var file = documents.download(scope, id);
        var metadata = file.metadata();
        PrivateFileResponse.write(request, response, metadata.filename(), metadata.contentType(), metadata.sizeBytes(),
                false, file.stream()::open);
    }

    private AssetScope scope(UUID orderId, UUID returnId) {
        return documents.staff(orderId, returnId, users.getCurrentUserId());
    }
}
