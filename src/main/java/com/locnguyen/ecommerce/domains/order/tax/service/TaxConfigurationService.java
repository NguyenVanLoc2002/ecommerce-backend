package com.locnguyen.ecommerce.domains.order.tax.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.order.tax.calculator.InclusiveVatCalculator.Treatment;
import com.locnguyen.ecommerce.domains.order.tax.config.TaxSettings;
import com.locnguyen.ecommerce.domains.order.tax.dto.TaxInputs.*;
import com.locnguyen.ecommerce.domains.order.tax.model.VatRateSchedule;
import com.locnguyen.ecommerce.domains.order.tax.repository.TaxConfigurationRepository;
import com.locnguyen.ecommerce.domains.user.service.AdminActorLookup;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(TaxSettings.class)
public class TaxConfigurationService {
    private final TaxConfigurationRepository repository;
    private final TaxSettings settings;
    private final AdminActorLookup actors;
    private final ObjectMapper json;

    @Transactional(readOnly = true)
    public UUID requireConfigurator() {
        UUID actor = actors.requireActiveAdmin();
        if (!settings.configurators().contains(actor)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return actor;
    }

    @Transactional(readOnly = true)
    public List<Category> list() {
        requireConfigurator();
        return repository.findCategories();
    }

    @Transactional(readOnly = true)
    public Schedule get(String code) {
        requireConfigurator();
        return readSchedule(loadCategory(code, false));
    }

    @Transactional
    public Category create(CategoryInput input) {
        UUID actor = requireConfigurator();
        try {
            repository.insertCategory(input, actor);
        } catch (DuplicateKeyException ex) {
            throw new AppException(ErrorCode.CONFLICT, "Tax category code already exists");
        }
        audit("CATEGORY_CREATED", input.code(), actor, input);
        return loadCategory(input.code(), false);
    }

    @Transactional
    public Category update(String code, CategoryUpdate input) {
        UUID actor = requireConfigurator();
        loadCategory(code, true);
        repository.updateCategory(code, input, actor);
        audit("CATEGORY_UPDATED", code, actor, input);
        return loadCategory(code, false);
    }

    @Transactional
    public Schedule configure(String code, ScheduleUpdate input) {
        UUID actor = requireConfigurator();
        Category category = loadCategory(code, true);
        if (category.revision() != input.revision()) {
            throw new AppException(ErrorCode.CONFLICT, "Tax schedule changed. Reload the category.");
        }
        validateSchedule(category, input.rates());
        int revision = category.revision() + 1;
        repository.insertSchedule(code, revision, actor);
        for (RateInput rate : input.rates()) {
            repository.insertRate(code, revision, rate);
        }
        repository.publishSchedule(code, revision, actor);
        audit("SCHEDULE_CONFIGURED", code, actor, input);
        return readSchedule(loadCategory(code, false));
    }

    @Transactional(readOnly = true)
    public Assignment assignment(UUID productId) {
        requireConfigurator();
        return new Assignment(repository.findAssignment(productId).orElse(null));
    }

    @Transactional
    public Assignment assign(UUID productId, Assignment input) {
        UUID actor = requireConfigurator();
        repository.lockActiveProduct(productId)
                .orElseThrow(() -> new AppException(ErrorCode.PRODUCT_NOT_FOUND));
        if (input.categoryCode() == null) {
            repository.deleteAssignment(productId);
        } else {
            Category category = loadCategory(input.categoryCode(), true);
            if (!category.active()) {
                throw new AppException(ErrorCode.VALIDATION_ERROR, "Assign an active tax category");
            }
            repository.upsertAssignment(productId, category.code());
        }
        audit("PRODUCT_ASSIGNED", productId.toString(), actor, input);
        return input;
    }

    @Transactional(readOnly = true)
    public List<ConfigAudit> audit(String subject, long before) {
        requireConfigurator();
        return repository.findAudit(subject, before == 0 ? Long.MAX_VALUE : before);
    }

    private Category loadCategory(String code, boolean lock) {
        return repository.findCategory(code, lock)
                .orElseThrow(() -> new AppException(ErrorCode.NOT_FOUND, "Unknown tax category"));
    }

    private Schedule readSchedule(Category category) {
        List<RateInput> rates = repository.findScheduleRates(category.code(), category.revision());
        return new Schedule(category, rates);
    }

    private static void validateSchedule(Category category, List<RateInput> rates) {
        try {
            if (rates.stream().map(RateInput::effectiveFrom).distinct().count() != rates.size()) {
                throw new IllegalArgumentException("Every start date must be unique");
            }
            if ((category.treatment() == Treatment.NON_TAXABLE || "ZERO_RATE".equals(category.code()))
                    && rates.stream().anyMatch(rate -> rate.fraction().signum() != 0)) {
                throw new IllegalArgumentException("This tax category requires a zero fraction");
            }
            var definitions = rates.stream().map(rate -> new VatRateSchedule.Rate(category.code(), rate.fraction(),
                    rate.effectiveFrom(), rate.effectiveUntil())).toList();
            new VatRateSchedule(definitions.stream().filter(rate -> rates.stream()
                    .anyMatch(input -> input.active() && input.effectiveFrom().equals(rate.effectiveFrom()))).toList());
        } catch (IllegalArgumentException ex) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, ex.getMessage());
        }
    }

    private void audit(String event, String subject, UUID actor, Object details) {
        try {
            repository.insertAudit(event, subject, actor, json.writeValueAsString(details));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not serialize tax configuration audit", ex);
        }
    }
}
