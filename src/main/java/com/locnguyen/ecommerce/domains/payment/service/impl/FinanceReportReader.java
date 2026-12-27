package com.locnguyen.ecommerce.domains.payment.service.impl;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.payment.dto.FinanceReportModels.*;
import com.locnguyen.ecommerce.domains.payment.repository.FinanceReportRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
public class FinanceReportReader {
    private final FinanceReportRepository repository;
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=10)
    public Dataset read(Filter f) {
        try {
            Instant asOf=Instant.now();
            List<Row> rows=repository.rows(f);
            rows.sort(Comparator.comparingLong(Row::recordedMicros).thenComparing(Row::kind).thenComparing(Row::id).reversed());
            return new Dataset(asOf,f,List.copyOf(rows),List.copyOf(repository.unknown(f)));
        } catch (QueryTimeoutException e) {
            throw new AppException(ErrorCode.VALIDATION_ERROR,"Finance query exceeded time budget; choose shorter dates");
        }
    }
}
