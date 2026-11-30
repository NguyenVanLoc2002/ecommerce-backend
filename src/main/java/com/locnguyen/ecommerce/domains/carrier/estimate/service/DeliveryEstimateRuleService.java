package com.locnguyen.ecommerce.domains.carrier.estimate.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.addresscatalog.service.AddressCatalog;
import com.locnguyen.ecommerce.domains.carrier.estimate.dto.DeliveryEstimateModels.*;
import com.locnguyen.ecommerce.domains.carrier.estimate.repository.DeliveryEstimateRuleRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class DeliveryEstimateRuleService {
    private static final int PAGE_SIZE = 20;
    private static final int HISTORY_SIZE = 10;
    private final DeliveryEstimateRuleRepository repository;
    private final AddressCatalog addresses;
    private final DeliveryEstimateAccess access;

    @Transactional(readOnly = true)
    public RulePage list(UUID carrierId, int page) {
        access.requireManager();
        var items = repository.findPage(carrierId, PAGE_SIZE + 1, (long) page * PAGE_SIZE);
        return new RulePage(items.stream().limit(PAGE_SIZE).toList(), items.size() > PAGE_SIZE);
    }

    @Transactional(readOnly = true)
    public Rule get(UUID id) {
        access.requireManager();
        return read(id);
    }

    @Transactional
    public Rule create(Create request) {
        UUID actor = access.requireManager();
        Route route = normalize(request.route());
        Terms terms = request.terms();
        lockCarrier(route.carrierId());
        validate(route, terms, true);
        UUID id = UUID.randomUUID();
        validateOverlap(id, route, terms);
        repository.insert(id, route, terms);
        return recordRevision(read(id), actor);
    }

    @Transactional
    public Rule edit(UUID id, Edit request) {
        UUID actor = access.requireManager();
        Rule existing = read(id);
        Terms terms = request.terms();
        Route route = existing.route();
        lockCarrier(route.carrierId());
        if (existing.revision() != request.revision()) {
            throw new AppException(ErrorCode.CONFLICT, "Delivery rule revision changed. Reload the rule.");
        }
        validate(route, terms, false);
        validateOverlap(id, route, terms);
        if (repository.update(id, request.revision(), terms) != 1) {
            throw new AppException(ErrorCode.CONFLICT, "Delivery rule revision changed. Reload the rule.");
        }
        return recordRevision(read(id), actor);
    }

    @Transactional(readOnly = true)
    public HistoryPage history(UUID id, int page) {
        access.requireManager();
        var changes = repository.findHistory(id, HISTORY_SIZE + 1, (long) page * HISTORY_SIZE);
        return new HistoryPage(changes.stream().limit(HISTORY_SIZE).toList(), changes.size() > HISTORY_SIZE);
    }

    @Transactional(readOnly = true)
    public List<CalendarOption> calendarOptions() {
        access.requireManager();
        return repository.findActiveTransportCalendars();
    }

    @Transactional(readOnly = true)
    public Optional<Estimate> preview(Preview request) {
        access.requireManager();
        Route destination = normalize(request.destination());
        validateDestination(destination);
        return repository.findMatchingRule(destination, request.onDate());
    }

    private void lockCarrier(UUID id) {
        repository.lockCarrier(id)
                .orElseThrow(() -> new AppException(ErrorCode.VALIDATION_ERROR, "Select a registered carrier"));
    }

    private void validate(Route route, Terms terms, boolean creating) {
        if (terms.minBusinessDays() > terms.maxBusinessDays()
                || (terms.effectiveUntil() != null && !terms.effectiveFrom().isBefore(terms.effectiveUntil()))) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Invalid days or effective date range");
        }
        if (creating || terms.active()) {
            validateDestination(route);
            repository.findActiveWarehouse(route.warehouseId())
                    .orElseThrow(() -> new AppException(ErrorCode.VALIDATION_ERROR, "Select an active warehouse"));
        }
        repository.findTransportCalendar(terms.calendarId(), !terms.active()).orElseThrow(() ->
                        new AppException(ErrorCode.VALIDATION_ERROR, "Select a valid carrier transport calendar"));
        if (!terms.active()) {
            return;
        }
        if (terms.coverageReference() == null || terms.coverageReference().isBlank()) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Verified service coverage reference is required to activate a rule");
        }
        repository.findEnabledCarrierConfig(route)
                .orElseThrow(() -> new AppException(ErrorCode.VALIDATION_ERROR, "Service and warehouse must match the enabled carrier configuration"));
    }

    private void validateDestination(Route route) {
        if (route.wardCode() != null) {
            addresses.resolve(route.provinceCode(), route.wardCode());
            return;
        }
        if (!addresses.hasActiveProvince(route.provinceCode())) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Select an active province");
        }
    }

    private void validateOverlap(UUID id, Route route, Terms terms) {
        if (!terms.active()) {
            return;
        }
        var overlap = repository.findOverlappingRuleForUpdate(id, route, terms);
        if (overlap.isPresent()) {
            throw new AppException(ErrorCode.CONFLICT, "Active rules for the same destination and priority cannot overlap");
        }
    }

    private Rule recordRevision(Rule rule, UUID actor) {
        repository.insertRevision(rule, actor);
        return rule;
    }

    private Rule read(UUID id) {
        return repository.find(id).orElseThrow(() -> new AppException(ErrorCode.NOT_FOUND));
    }

    private static Route normalize(Route route) {
        return new Route(route.carrierId(), route.serviceCode().strip(), route.warehouseId(), route.provinceCode(), route.wardCode());
    }
}
