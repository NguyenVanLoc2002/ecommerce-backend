package com.locnguyen.ecommerce.domains.carrier.calendar.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.carrier.calendar.model.ShippingCalendar;
import com.locnguyen.ecommerce.domains.carrier.calendar.model.ShippingCalendarModels.*;
import com.locnguyen.ecommerce.domains.carrier.calendar.repository.ShippingCalendarRepository;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ShippingCalendarService {
    private static final int PAGE_SIZE = 20;
    private static final int HISTORY_SIZE = 10;

    private final ShippingCalendarRepository repository;
    private final ShippingCalendarAccess access;

    @Transactional(readOnly = true)
    public CalendarPage list(int page) {
        access.requireManager();
        var rows = repository.findPage(PAGE_SIZE + 1, (long) page * PAGE_SIZE);
        return new CalendarPage(rows.stream().limit(PAGE_SIZE).toList(), rows.size() > PAGE_SIZE);
    }

    @Transactional(readOnly = true)
    public Calendar get(UUID id) {
        access.requireManager();
        return read(id);
    }

    @Transactional
    public Calendar create(Input input) {
        UUID actor = access.requireManager();
        ShippingCalendar validated = rules(input);
        UUID id = UUID.randomUUID();
        repository.insert(id, input, validated);
        return recordRevision(read(id), actor);
    }

    @Transactional
    public Calendar edit(UUID id, Edit input) {
        UUID actor = access.requireManager();
        Input calendar = input.calendar();
        ShippingCalendar validated = rules(calendar);
        if (repository.update(id, input.revision(), calendar, validated) != 1) {
            read(id);
            throw new AppException(ErrorCode.CONFLICT, "Calendar revision or purpose has changed");
        }
        return recordRevision(read(id), actor);
    }

    @Transactional(readOnly = true)
    public HistoryPage history(UUID id, int page) {
        access.requireManager();
        var rows = repository.findHistory(id, HISTORY_SIZE + 1, (long) page * HISTORY_SIZE);
        return new HistoryPage(rows.stream().limit(HISTORY_SIZE).toList(), rows.size() > HISTORY_SIZE);
    }

    @Transactional(readOnly = true)
    public ProcessingStart previewProcessing(UUID id, ProcessingInput request) {
        access.requireManager();
        return new ProcessingStart(activeCalendar(id, Purpose.WAREHOUSE_PROCESSING).processingStart(request.eligibleAt()));
    }

    @Transactional(readOnly = true)
    public DeliveryWindow previewDelivery(UUID id, DeliveryInput request) {
        access.requireManager();
        if (request.minBusinessDays() > request.maxBusinessDays()) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "The maximum delivery days must be at least the minimum");
        }
        var calendar = activeCalendar(id, Purpose.CARRIER_TRANSPORT);
        return new DeliveryWindow(calendar.deliveryDate(request.handoverDate(), request.minBusinessDays()),
                calendar.deliveryDate(request.handoverDate(), request.maxBusinessDays()));
    }

    private ShippingCalendar activeCalendar(UUID id, Purpose required) {
        Input calendar = read(id).calendar();
        if (calendar.purpose() != required || !calendar.active()) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Select an active " + required.name() + " calendar");
        }
        return rules(calendar);
    }

    private Calendar recordRevision(Calendar calendar, UUID actor) {
        repository.insertRevision(calendar, actor);
        return calendar;
    }

    private Calendar read(UUID id) {
        return repository.find(id).orElseThrow(() -> new AppException(ErrorCode.NOT_FOUND));
    }

    private static ShippingCalendar rules(Input input) {
        var holidays = new LinkedHashMap<LocalDate, String>();
        for (Holiday entry : input.holidays()) {
            if (holidays.putIfAbsent(entry.date(), entry.name().strip()) != null) {
                throw new AppException(ErrorCode.VALIDATION_ERROR, "A holiday date can appear only once");
            }
        }
        if (input.opensAt().getNano() != 0 || input.closesAt().getNano() != 0 || input.cutoffAt().getNano() != 0) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Calendar times support seconds");
        }
        try {
            return new ShippingCalendar(input.workdays(), input.opensAt(), input.closesAt(), input.cutoffAt(), holidays);
        } catch (IllegalArgumentException ex) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, ex.getMessage());
        }
    }
}
