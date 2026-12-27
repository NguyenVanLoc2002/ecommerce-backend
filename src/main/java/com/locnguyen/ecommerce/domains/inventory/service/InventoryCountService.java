package com.locnguyen.ecommerce.domains.inventory.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Input;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Job;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Line;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Preview;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Report;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Status;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Summary;
import com.locnguyen.ecommerce.domains.inventory.count.CountPreviewValidator;
import com.locnguyen.ecommerce.domains.inventory.count.CountWorkbookReader.Upload;
import com.locnguyen.ecommerce.domains.inventory.entity.Inventory;
import com.locnguyen.ecommerce.domains.inventory.entity.InventoryCountBatch;
import com.locnguyen.ecommerce.domains.inventory.entity.StockMovement;
import com.locnguyen.ecommerce.domains.inventory.enums.StockMovementType;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryCountBatchRepository;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryCountRepository;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryRepository;
import com.locnguyen.ecommerce.domains.inventory.repository.StockMovementRepository;
import com.locnguyen.ecommerce.domains.inventory.repository.WarehouseRepository;
import com.locnguyen.ecommerce.domains.user.permission.service.EffectivePermissions;
import com.locnguyen.ecommerce.domains.user.service.AdminActorLookup;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class InventoryCountService {

    private static final String COUNT_PERMISSION = "inventory.write";
    private static final String REFERENCE_TYPE = "INVENTORY_COUNT";
    private static final TypeReference<List<Input>> INPUT = new TypeReference<>() { };
    private static final TypeReference<Preview> RESULT = new TypeReference<>() { };

    private final InventoryCountBatchRepository batches;
    private final InventoryRepository inventories;
    private final InventoryCountRepository countRepository;
    private final WarehouseRepository warehouses;
    private final StockMovementRepository movements;
    private final CountPreviewValidator validator;
    private final AdminActorLookup actors;
    private final EffectivePermissions permissions;
    private final ObjectMapper json;

    @Transactional(readOnly = true)
    public void requireUploadAccess() {
        actors.requireActiveAdmin();
    }

    @Transactional
    public Job stage(Upload upload) {
        UUID actor = actors.requireActiveAdmin();
        UUID token = UUID.randomUUID();
        batches.claim(upload.batchId().toString(), actor.toString(), token.toString(), upload.hash());
        var batch = ownedLock(upload.batchId(), actor);
        if (batch.getStaging() == null && batch.getPreviewToken().equals(token)) {
            batch.stage(token, upload.hash(), encode(upload.rows()));
        } else if (!batch.getUploadHash().equals(upload.hash())) {
            if (batch.getStatus() == Status.COMMITTED || batch.getStatus() == Status.QUEUED) {
                throw new AppException(ErrorCode.CONFLICT, "Batch is already queued or committed");
            }
            batch.stage(token, upload.hash(), encode(upload.rows()));
        } else if (batch.getStatus() == Status.FAILED) {
            batch.stage(token, upload.hash(), encode(upload.rows()));
        }
        return job(batch);
    }

    @Transactional(readOnly = true)
    public Job get(UUID id) {
        var job = batches.findJob(id, actors.requireActiveAdmin()).orElseThrow(this::notFound);
        return job(job.getId(), job.getPreviewToken(), job.getStatus(), job.getSummary());
    }

    @Transactional(readOnly = true)
    public PagedResponse<Line> rows(UUID id, int page, int size) {
        var preview = requirePreview(owned(id));
        var request = PageRequest.of(page, size);
        var rows = preview.rows();
        int from = (int) Math.min(request.getOffset(), rows.size());
        int to = Math.min(from + size, rows.size());
        return PagedResponse.of(rows.subList(from, to), new PageImpl<>(List.of(), request, rows.size()));
    }

    @Transactional(readOnly = true)
    public Report report(UUID id) {
        var batch = owned(id);
        return new Report(batch.getId(), batch.getStatus(), requirePreview(batch));
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void processPreview(UUID id) {
        var batch = batches.lock(id).orElseThrow();
        if (batch.getStatus() != Status.QUEUED) {
            return;
        }
        if (!permissions.hasCurrentGlobalPermission(batch.getOwnerId(), COUNT_PERMISSION)) {
            batch.finish(Status.FAILED, null, null);
            return;
        }
        var preview = validator.validate(decode(batch.getStaging(), INPUT));
        finishPreview(batch, preview.summary().errors() == 0 ? Status.READY : Status.INVALID, preview);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Job commit(UUID id, UUID token) {
        UUID actor = actors.requireActiveAdmin();
        var batch = ownedLock(id, actor);
        if (!batch.getPreviewToken().equals(token)) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION, "Preview changed");
        }
        if (batch.getStatus() == Status.COMMITTED || batch.getStatus() == Status.CONFLICT) {
            return job(batch);
        }
        if (batch.getStatus() != Status.READY) {
            throw new AppException(ErrorCode.CONFLICT, "Batch must have a valid preview");
        }

        var preview = requirePreview(batch);
        var lines = preview.rows();
        var warehouseIds = lines.stream().map(line -> line.source().warehouseId().toString()).distinct().sorted().toList();
        var visible = new HashSet<String>();
        for (var chunk : CountPreviewValidator.chunks(warehouseIds)) {
            visible.addAll(warehouses.lockVisibleCountWarehouses(chunk));
        }

        var ids = lines.stream().map(line -> line.source().inventoryId().toString()).sorted().toList();
        Map<UUID, Inventory> locked = new HashMap<>();
        for (var chunk : CountPreviewValidator.chunks(ids)) {
            inventories.lockCountRows(chunk).forEach(inventory -> locked.put(inventory.getId(), inventory));
        }
        if (!permissions.hasCurrentGlobalPermission(actor, COUNT_PERMISSION)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        var current = validator.validate(lines.stream().map(Line::source).toList());
        List<Line> rechecked = current.rows().stream().map(line -> recheck(line, visible, locked)).toList();
        if (rechecked.stream().anyMatch(line -> !line.errors().isEmpty())) {
            finishPreview(batch, Status.CONFLICT, new Preview(rechecked));
            return job(batch);
        }

        List<StockMovement> audit = new ArrayList<>();
        for (Line line : rechecked) {
            if (line.delta() != 0) {
                Inventory inventory = locked.get(line.source().inventoryId());
                inventory.setOnHand(line.after().onHand());
                audit.add(movement(id, inventory, line));
            }
        }
        countRepository.configureBatchWrites();
        movements.saveAll(audit);
        batch.finish(Status.COMMITTED, batch.getResult(), batch.getSummary());
        return job(batch);
    }

    private Line recheck(Line line, Set<String> visible, Map<UUID, Inventory> locked) {
        Input input = line.source();
        if (!visible.contains(input.warehouseId().toString())) {
            return line.withError("warehouse_code", "WAREHOUSE_OUT_OF_SCOPE");
        }
        if (!line.errors().isEmpty()) {
            return line;
        }
        Inventory inventory = locked.get(input.inventoryId());
        if (inventory == null || !inventory.getVersion().equals(input.stockVersion())
                || inventory.getOnHand() != line.before().onHand()
                || inventory.getReserved() != line.before().reserved()) {
            return line.withError("stock_version", "STALE_STOCK");
        }
        return line;
    }

    private StockMovement movement(UUID batchId, Inventory inventory, Line line) {
        var audit = StockMovement.capture(inventory, StockMovementType.ADJUST, line.delta(),
                line.before().onHand(), line.before().reserved(), line.source().reason(), REFERENCE_TYPE,
                batchId.toString());
        audit.setSourceRow(line.source().row());
        return audit;
    }

    private InventoryCountBatch owned(UUID id) {
        return batches.findByIdAndOwnerId(id, actors.requireActiveAdmin()).orElseThrow(this::notFound);
    }

    private InventoryCountBatch ownedLock(UUID id, UUID actor) {
        return batches.lock(id).filter(batch -> actor.equals(batch.getOwnerId())).orElseThrow(this::notFound);
    }

    private AppException notFound() {
        return new AppException(ErrorCode.NOT_FOUND, "Inventory count batch not found");
    }

    private Job job(InventoryCountBatch batch) {
        return job(batch.getId(), batch.getPreviewToken(), batch.getStatus(), batch.getSummary());
    }

    private Job job(UUID id, UUID token, Status status, String summary) {
        try {
            return new Job(id, token, status, summary == null ? null : json.readValue(summary, Summary.class),
                    status == Status.FAILED ? "FORBIDDEN" : null);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot read inventory count summary", ex);
        }
    }

    private void finishPreview(InventoryCountBatch batch, Status status, Preview preview) {
        try {
            batch.finish(status, encode(preview), json.writeValueAsString(preview.summary()));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot store inventory count summary", ex);
        }
    }

    private Preview requirePreview(InventoryCountBatch batch) {
        if (batch.getResult() == null) {
            throw new AppException(ErrorCode.CONFLICT, "Preview is unavailable");
        }
        return decode(batch.getResult(), RESULT);
    }

    private byte[] encode(Object value) {
        var bytes = new ByteArrayOutputStream();
        try (var compressed = new GZIPOutputStream(bytes)) {
            json.writeValue(compressed, value);
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot store inventory count data", ex);
        }
        return bytes.toByteArray();
    }

    private <T> T decode(byte[] value, TypeReference<T> type) {
        try (var compressed = new GZIPInputStream(new ByteArrayInputStream(value))) {
            return json.readValue(compressed, type);
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot read stored inventory count data", ex);
        }
    }
}
