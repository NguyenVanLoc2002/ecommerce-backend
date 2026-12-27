package com.locnguyen.ecommerce.domains.inventory.service.impl;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.inventory.dto.CreateWarehouseRequest;
import com.locnguyen.ecommerce.domains.inventory.dto.UpdateWarehouseRequest;
import com.locnguyen.ecommerce.domains.inventory.dto.WarehouseFilter;
import com.locnguyen.ecommerce.domains.inventory.dto.WarehousePickupLocation;
import com.locnguyen.ecommerce.domains.inventory.dto.WarehouseResponse;
import com.locnguyen.ecommerce.domains.inventory.entity.Warehouse;
import com.locnguyen.ecommerce.domains.inventory.enums.WarehouseStatus;
import com.locnguyen.ecommerce.domains.inventory.mapper.WarehouseMapper;
import com.locnguyen.ecommerce.domains.inventory.repository.WarehouseRepository;
import com.locnguyen.ecommerce.domains.inventory.service.PickupWarehouseUsage;
import com.locnguyen.ecommerce.domains.inventory.service.WarehouseService;
import com.locnguyen.ecommerce.domains.inventory.specification.WarehouseSpecification;
import com.locnguyen.ecommerce.domains.user.permission.service.EffectivePermissions;
import com.locnguyen.ecommerce.domains.user.permission.service.WarehouseAssignments;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class WarehouseServiceImpl implements WarehouseService {

    private final WarehouseRepository warehouseRepository;
    private final WarehouseMapper warehouseMapper;
    private final PickupWarehouseUsage pickupWarehouseUsage;
    private final EffectivePermissions permissions;
    private final WarehouseAssignments assignments;

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> activeWarehouseIds(Set<UUID> ids) {
        return ids.isEmpty() ? Set.of() : warehouseRepository.findIdsByStatus(ids, WarehouseStatus.ACTIVE);
    }

    @Override
    public List<AssignmentCandidate> getActiveAssignmentCandidates() {
        return warehouseRepository.findAssignmentCandidates(WarehouseStatus.ACTIVE).stream()
                .map(row -> new AssignmentCandidate(row.getId(), row.getName())).toList();
    }

    @Override
    public List<AssignmentCandidate> getActiveAssignmentCandidates(Set<UUID> warehouseIds) {
        if (warehouseIds.isEmpty()) {
            return List.of();
        }
        return warehouseRepository.findAssignmentCandidatesIn(warehouseIds, WarehouseStatus.ACTIVE).stream()
                .map(row -> new AssignmentCandidate(row.getId(), row.getName())).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<WarehouseResponse> getActiveWarehouses() {
        return warehouseRepository.findByStatusAndDeletedFalseOrderByCreatedAtAsc(WarehouseStatus.ACTIVE)
                .stream()
                .map(warehouseMapper::toResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<WarehouseResponse> getWarehouses(WarehouseFilter filter) {
        return warehouseRepository.findAll(WarehouseSpecification.withFilter(filter))
                .stream()
                .map(warehouseMapper::toResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public WarehouseResponse getWarehouseById(UUID id) {
        return warehouseMapper.toResponse(findOrThrow(id));
    }

    @Override
    @Transactional
    public WarehouseResponse createWarehouse(CreateWarehouseRequest request) {
        if (warehouseRepository.existsByCode(request.getCode().trim())) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Warehouse code already exists");
        }

        validatePickupCoordinates(request.getPickupLat(), request.getPickupLng());
        Warehouse warehouse = new Warehouse();
        warehouse.setName(request.getName().trim());
        warehouse.setCode(request.getCode().trim());
        warehouse.setLocation(request.getLocation());
        applyPickupDetails(warehouse, request.getPickupAddress(), request.getPickupShortAddress(),
                request.getPickupContactName(), request.getPickupContactPhone(), request.getPickupLat(), request.getPickupLng());
        warehouse.setStatus(WarehouseStatus.ACTIVE);

        warehouse = warehouseRepository.save(warehouse);
        log.info("Warehouse created: id={} code={}", warehouse.getId(), warehouse.getCode());
        return warehouseMapper.toResponse(warehouse);
    }

    @Override
    @Transactional
    public WarehouseResponse updateWarehouse(UUID id, UpdateWarehouseRequest request) {
        if (request.getStatus() != null) {
            permissions.lockStaffWrites();
        }
        Warehouse warehouse = findForUpdate(id);
        if (request.getStatus() == WarehouseStatus.INACTIVE && warehouse.getStatus() != WarehouseStatus.INACTIVE) {
            requireUnusedPickupWarehouse(id);
            assignments.warehouseDisabled(id, "Warehouse deactivated");
        }
        updatePickupAddressAndCoordinates(warehouse, request);

        if (request.getName() != null) {
            warehouse.setName(request.getName().trim());
        }
        if (request.getLocation() != null) {
            warehouse.setLocation(request.getLocation());
        }
        if (request.getPickupShortAddress() != null) {
            warehouse.setPickupShortAddress(normalizeOptional(request.getPickupShortAddress()));
        }
        if (request.getPickupContactName() != null) {
            warehouse.setPickupContactName(normalizeOptional(request.getPickupContactName()));
        }
        if (request.getPickupContactPhone() != null) {
            warehouse.setPickupContactPhone(normalizeOptional(request.getPickupContactPhone()));
        }
        if (request.getStatus() != null) {
            warehouse.setStatus(request.getStatus());
        }

        warehouse = warehouseRepository.save(warehouse);
        log.info("Warehouse updated: id={} by={}", id, SecurityUtils.getCurrentUsernameOrSystem());
        return warehouseMapper.toResponse(warehouse);
    }

    @Override
    @Transactional
    public void deleteWarehouse(UUID id) {
        permissions.lockStaffWrites();
        Warehouse warehouse = findForUpdate(id);
        requireUnusedPickupWarehouse(id);
        assignments.warehouseDisabled(id, "Warehouse deleted");
        String actor = SecurityUtils.getCurrentUsernameOrSystem();
        warehouse.softDelete(actor);
        warehouseRepository.save(warehouse);
        log.info("Warehouse deleted: id={} by={}", id, actor);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockActivePickupWarehouse(UUID id) {
        requireActive(findForUpdate(id));
    }

    @Override
    @Transactional(readOnly = true, noRollbackFor = AppException.class)
    public WarehousePickupLocation getPickupLocation(UUID id) {
        Warehouse warehouse = findOrThrow(id);
        requireActive(warehouse);

        String address = normalizeOptional(warehouse.getPickupAddress());
        String contactName = normalizeOptional(warehouse.getPickupContactName());
        String contactPhone = normalizeOptional(warehouse.getPickupContactPhone());
        if (address == null || contactName == null || contactPhone == null
                || warehouse.getPickupLat() == null || warehouse.getPickupLng() == null) {
            throw new AppException(ErrorCode.VALIDATION_ERROR,
                    "Pickup warehouse must include address, contact name, contact phone, latitude, and longitude");
        }

        validatePickupCoordinates(warehouse.getPickupLat(), warehouse.getPickupLng());
        return new WarehousePickupLocation(
                warehouse.getId(),
                address,
                normalizeOptional(warehouse.getPickupShortAddress()),
                contactName,
                contactPhone,
                warehouse.getPickupLat(),
                warehouse.getPickupLng());
    }

    @Override
    public Warehouse findOrThrow(UUID id) {
        return warehouseRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.WAREHOUSE_NOT_FOUND));
    }

    private Warehouse findForUpdate(UUID id) {
        return warehouseRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new AppException(ErrorCode.WAREHOUSE_NOT_FOUND));
    }

    private void requireActive(Warehouse warehouse) {
        if (warehouse.getStatus() != WarehouseStatus.ACTIVE) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Pickup warehouse must be active");
        }
    }

    private void requireUnusedPickupWarehouse(UUID id) {
        List<String> carriers = pickupWarehouseUsage.findCarrierCodes(id);
        if (!carriers.isEmpty()) {
            throw new AppException(ErrorCode.CONFLICT,
                    "Warehouse is the default pickup for " + String.join(", ", carriers)
                            + ". Change or clear the pickup warehouse in those carrier integrations first.");
        }
    }

    private void updatePickupAddressAndCoordinates(Warehouse warehouse, UpdateWarehouseRequest request) {
        if (request.hasPickupLat() != request.hasPickupLng()) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Send pickupLat and pickupLng together");
        }
        BigDecimal latitude = request.getPickupLat();
        BigDecimal longitude = request.getPickupLng();
        validatePickupCoordinates(latitude, longitude);

        String previousAddress = normalizeOptional(warehouse.getPickupAddress());
        String address = request.hasPickupAddress() ? normalizeOptional(request.getPickupAddress()) : previousAddress;
        boolean addressChanged = !Objects.equals(previousAddress, address);
        if (request.isPickupCoordinatesVerified() && (address == null || latitude == null)) {
            throw new AppException(ErrorCode.VALIDATION_ERROR,
                    "Confirm pickup coordinates only with a pickup address and both coordinates");
        }
        if (request.hasPickupAddress()) {
            warehouse.setPickupAddress(address);
        }
        if (addressChanged && !request.isPickupCoordinatesVerified()) {
            warehouse.setPickupLat(null);
            warehouse.setPickupLng(null);
        } else if (request.hasPickupLat()) {
            warehouse.setPickupLat(latitude);
            warehouse.setPickupLng(longitude);
        }
    }

    private void validatePickupCoordinates(BigDecimal latitude, BigDecimal longitude) {
        if ((latitude == null) != (longitude == null)) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Pickup coordinates must both be set or both be null");
        }
        if (latitude != null && (latitude.abs().compareTo(BigDecimal.valueOf(90)) > 0
                || longitude.abs().compareTo(BigDecimal.valueOf(180)) > 0)) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Pickup coordinates are out of range");
        }
    }

    private void applyPickupDetails(
            Warehouse warehouse,
            String address,
            String shortAddress,
            String contactName,
            String contactPhone,
            BigDecimal latitude,
            BigDecimal longitude) {
        warehouse.setPickupAddress(normalizeOptional(address));
        warehouse.setPickupShortAddress(normalizeOptional(shortAddress));
        warehouse.setPickupContactName(normalizeOptional(contactName));
        warehouse.setPickupContactPhone(normalizeOptional(contactPhone));
        warehouse.setPickupLat(latitude);
        warehouse.setPickupLng(longitude);
    }

    private String normalizeOptional(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        return normalized.isEmpty() ? null : normalized;
    }
}
