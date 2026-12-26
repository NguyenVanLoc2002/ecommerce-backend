package com.locnguyen.ecommerce.domains.shipment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.shipment.dto.ShipmentExceptionModels.*;
import com.locnguyen.ecommerce.domains.shipment.repository.ShipmentExceptionRepository;
import com.locnguyen.ecommerce.domains.shipment.repository.ShipmentExceptionRepository.StoredReplay;
import com.locnguyen.ecommerce.domains.shipment.service.ShipmentExceptionAccess.Access;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ShipmentExceptionService {
    private static final String READ = "shipment.exceptions.read";
    private static final String MANAGE = "shipment.exceptions.manage";
    private static final String CLOSE = "shipment.exceptions.close";
    private final ShipmentExceptionRepository repository;
    private final ShipmentExceptionAccess access;
    private final ObjectMapper json;
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Capabilities capabilities() {
        Optional<Access> reader = access.currentOptional(READ);
        return new Capabilities(reader.isPresent(), overlaps(reader, access.currentOptional(MANAGE)),
                overlaps(reader, access.currentOptional(CLOSE)));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PagedResponse<Task> list(Filters filters, int page, int size) {
        PageRequest pageable = pageable(page, size);
        Access reader = access.current(READ);
        var rows = repository.list(filters, pageable, reader.global(), reader.warehouseIds());
        Map<UUID, List<Warehouse>> warehouses = repository.warehouses(rows.getContent());
        Optional<Access> manager = access.currentOptional(MANAGE);
        Optional<Access> closer = access.currentOptional(CLOSE);
        return PagedResponse.of(rows.map(row -> task(row, warehouses.getOrDefault(row.id(), List.of()), manager, closer)));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Task detail(UUID id) {
        Row row = scoped(id, access.current(READ), false);
        return task(row, repository.warehouses(List.of(row)).getOrDefault(id, List.of()),
                access.currentOptional(MANAGE), access.currentOptional(CLOSE));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PagedResponse<History> history(UUID id, int page, int size) {
        scoped(id, access.current(READ), false);
        return PagedResponse.of(repository.history(id, pageable(page, size)));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PagedResponse<Warehouse> warehouseFilters(int page, int size) {
        Access reader = access.current(READ);
        return PagedResponse.of(repository.warehouseFilters(pageable(page, size), reader.global(), reader.warehouseIds()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PagedResponse<Candidate> assigneeFilters(int page, int size) {
        Access reader = access.current(READ);
        return PagedResponse.of(repository.assigneeFilters(pageable(page, size), reader.global(), reader.warehouseIds()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PagedResponse<Candidate> assignees(UUID id, int page, int size) {
        Row row = scoped(id, access.current(READ), false);
        requireCovers(access.current(MANAGE), row, warehouseIds(row));
        return PagedResponse.of(repository.assignees(id, row, pageable(page, size)));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Receipt mutate(UUID id, Action action, Command command) {
        validate(command, action);
        access.lockWrites();
        Access reader = access.current(READ);
        Access actor = access.current(action == Action.HANDOFF || action == Action.CLOSE ? CLOSE : MANAGE);
        Row before = scoped(id, reader, true);
        Set<UUID> warehouses = warehouseIds(before);
        requireCovers(actor, before, warehouses);
        String reason = command.reason().trim();
        String key = command.idempotencyKey().trim();
        String hash = hash(action, command, reason);
        Optional<StoredReplay> replay = repository.replay(id, actor.actorId(), key);
        if (replay.isPresent()) {
            if (!replay.get().hash().equals(hash)) throw new AppException(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
            return replay.get().receipt();
        }
        if (before.version() != command.writeVersion()) throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        TaskState next = before.taskState();
        UUID assignee = before.assigneeId();
        if (next == TaskState.RESOLVED) throw new AppException(ErrorCode.CONFLICT);
        switch (action) {
            case ASSIGN -> {
                assignee = command.assigneeId();
                if (assignee != null) {
                    UUID candidate = assignee;
                    boolean eligible = access.eligible(candidate, READ).filter(a -> a.covers(before.complete(), warehouses)).isPresent()
                            && access.eligible(candidate, MANAGE).filter(a -> a.covers(before.complete(), warehouses)).isPresent();
                    if (!eligible) throw new AppException(ErrorCode.FORBIDDEN);
                }
            }
            case START -> {
                if (next != TaskState.OPEN) throw new AppException(ErrorCode.CONFLICT);
                next = TaskState.IN_PROGRESS;
            }
            case HANDOFF -> {
                if (next != TaskState.OPEN && next != TaskState.IN_PROGRESS) throw new AppException(ErrorCode.CONFLICT);
                next = TaskState.HANDOFF;
            }
            case REOPEN -> {
                if (!before.canReopen()) throw new AppException(ErrorCode.CONFLICT);
                next = TaskState.OPEN;
            }
            case CLOSE -> {
                if (!before.sourceResolved()) throw new AppException(ErrorCode.CONFLICT);
                next = TaskState.RESOLVED;
            }
        }
        return repository.save(before, actor.actorId(), action, next, assignee, reason, key, hash);
    }

    private Row scoped(UUID id, Access reader, boolean lock) {
        return repository.scoped(id, reader.global(), reader.warehouseIds(), lock);
    }

    private Set<UUID> warehouseIds(Row row) {
        return repository.warehouses(List.of(row)).getOrDefault(row.id(), List.of()).stream()
                .map(Warehouse::id).collect(Collectors.toUnmodifiableSet());
    }

    private Task task(Row row, List<Warehouse> warehouses, Optional<Access> manager, Optional<Access> closer) {
        List<UUID> ids = warehouses.stream().map(Warehouse::id).toList();
        Set<UUID> affected = Set.copyOf(ids);
        return new Task(row.id(), row.sourceFamily(), row.sourceId(), row.occurrenceId(), row.orderId(),
                row.orderCode(), row.shipmentId(), row.shipmentCode(), row.carrier(), row.sourceState(),
                row.sourceEvidenceId(), row.sourceVersion(), row.sourceResolved(), row.scopeStatus(), ids, warehouses,
                row.taskState(), row.assigneeId(), row.assigneeName(), row.priority(), row.dueAt(), row.version(),
                row.createdAt(), row.updatedAt(), manager.filter(a -> a.covers(row.complete(), affected)).isPresent(),
                closer.filter(a -> a.covers(row.complete(), affected)).isPresent(),
                row.canReopen() && manager.filter(a -> a.covers(row.complete(), affected)).isPresent());
    }

    private boolean overlaps(Optional<Access> read, Optional<Access> action) {
        return read.flatMap(r -> action.map(r::intersect))
                .filter(a -> a.global() || !a.warehouseIds().isEmpty()).isPresent();
    }

    private void requireCovers(Access actor, Row row, Set<UUID> warehouses) {
        if (!actor.covers(row.complete(), warehouses)) throw new AppException(ErrorCode.FORBIDDEN);
    }

    private static PageRequest pageable(int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > 100_000) {
            throw new AppException(ErrorCode.BAD_REQUEST);
        }
        return PageRequest.of(page, size);
    }

    private static void validate(Command command, Action action) {
        if (command == null || command.writeVersion() == null || command.writeVersion() < 0
                || command.idempotencyKey() == null || command.idempotencyKey().isBlank()
                || command.idempotencyKey().trim().length() > 100 || command.reason() == null
                || command.reason().isBlank() || command.reason().trim().length() > 500
                || (action != Action.ASSIGN && command.assigneeId() != null)) {
            throw new AppException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private String hash(Action action, Command command, String reason) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(encode(List.of(action.name(), command.writeVersion(), reason,
                            command.assigneeId() == null ? "" : command.assigneeId().toString()))
                            .getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException e) { throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR, e); }
    }

}
