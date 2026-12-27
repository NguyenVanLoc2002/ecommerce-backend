package com.locnguyen.ecommerce.domains.customer.loyalty.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyOperationsModels.*;
import com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyReportRepository;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class LoyaltyReportReader {
    public static final int MAX_ROWS=10_000;
    static final ZoneId VIETNAM=ZoneId.of("Asia/Ho_Chi_Minh");
    private final LoyaltyReportRepository repository;

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=10)
    public Dataset read(ReportFilter filter) {
        try {
            Instant asOf=repository.asOf();
            Instant from=filter.fromDate().atStartOfDay(VIETNAM).toInstant();
            Instant until=filter.toDate().plusDays(1).atStartOfDay(VIETNAM).toInstant();
            Instant snapshotUpper=asOf.plus(1,ChronoUnit.MICROS);
            if(snapshotUpper.isBefore(until)) until=snapshotUpper;
            Map<Section,List<ReportRow>> result=new EnumMap<>(Section.class);
            int remaining=MAX_ROWS;
            for(Section section:Section.values()) {
                List<ReportRow> rows=repository.rows(section,filter,from,until,remaining+1);
                if(rows.size()>remaining)
                    throw new AppException(ErrorCode.VALIDATION_ERROR,"Loyalty report exceeds the complete snapshot row limit; narrow program, reward or period");
                remaining-=rows.size();
                result.put(section,List.copyOf(rows));
            }
            return new Dataset(asOf,Map.copyOf(result));
        } catch(QueryTimeoutException ex) {
            throw new AppException(ErrorCode.VALIDATION_ERROR,"Loyalty report exceeds query time budget; narrow report");
        }
    }

    public record Dataset(Instant asOf,Map<Section,List<ReportRow>> rows) {}
}
