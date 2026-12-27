package com.locnguyen.ecommerce.domains.customer.loyalty.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyOperationsModels.*;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class LoyaltyReports {
    // JSON numbers above this magnitude lose integer precision in browser clients.
    // This is a reporting-only overflow guard; canonical writers remain unchanged.
    static final long JS_SAFE_INTEGER=9_007_199_254_740_991L;
    private final LoyaltyOperations operations;
    private final LoyaltyReportCache cache;
    private final LoyaltyReportReader reader;

    public Snapshot create(ReportRequest request) {
        UUID actor=operations.requireReport();
        ReportFilter filter=filter(request);
        var lease=cache.reserve(actor.toString());
        try {
            var dataset=reader.read(filter);
            Summary summary=summarize(dataset.rows());
            if(!actor.equals(operations.requireReport())) throw new AppException(ErrorCode.FORBIDDEN);
            var snapshot=new Snapshot(lease.token(),dataset.asOf(),Instant.now().plus(LoyaltyReportCache.TTL),filter,summary);
            cache.publish(lease,new CachedReport(snapshot,dataset.rows()));
            return snapshot;
        } catch(RuntimeException failure) {
            cache.release(lease);
            throw failure;
        }
    }

    public PagedResponse<ReportRow> rows(String token,Section section,Pageable page) {
        UUID actor=operations.requireReport();
        CachedReport cached=cache.load(token,actor.toString());
        if(!Instant.now().isBefore(cached.snapshot().expiresAt()))
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION,"Loyalty snapshot expired; reload summary");
        if(!actor.equals(operations.requireReport())) throw new AppException(ErrorCode.FORBIDDEN);
        List<ReportRow> rows=cached.rows().get(section);
        int start=(int)Math.min(rows.size(),page.getOffset());
        int end=Math.min(rows.size(),start+page.getPageSize());
        return PagedResponse.of(new PageImpl<>(rows.subList(start,end),page,rows.size()));
    }

    private static ReportFilter filter(ReportRequest request) {
        try {
            LocalDate today=LocalDate.now(LoyaltyReportReader.VIETNAM);
            LocalDate to=request.toDate()==null?today:request.toDate();
            LocalDate from=request.fromDate()==null?to.minusDays(30):request.fromDate();
            long days=ChronoUnit.DAYS.between(from,to)+1;
            if(days<1||days>90||from.getYear()<1000||to.getYear()>9998)
                throw new AppException(ErrorCode.VALIDATION_ERROR,"Loyalty period must span 1 to 90 inclusive Vietnam-local dates");
            return new ReportFilter(from,to,request.programId(),request.rewardId());
        } catch(DateTimeException ex) {
            throw new AppException(ErrorCode.VALIDATION_ERROR,"Invalid Loyalty report dates");
        }
    }

    private static String assignmentBucket(ReportRow row) {
        return !row.assignmentKnown()?"UNKNOWN":row.assigneeId()==null?"UNASSIGNED":row.assigneeId().toString();
    }

    private static long safe(long value) {
        if(value < -JS_SAFE_INTEGER || value > JS_SAFE_INTEGER)
            throw new AppException(ErrorCode.VALIDATION_ERROR,"Loyalty report points exceed exact JSON integer range; narrow report");
        return value;
    }

    static Summary summarize(Map<Section,List<ReportRow>> rows) {
        List<ReportRow> accepted=rows.get(Section.ACCEPTED);
        List<ReportRow> workload=rows.get(Section.WORKLOAD);
        List<ReportRow> backlog=rows.get(Section.BACKLOG);
        List<ReportRow> ledger=rows.get(Section.LEDGER);
        Map<String,Long> actions=workload.stream().collect(Collectors.groupingBy(ReportRow::action,TreeMap::new,Collectors.counting()));
        Map<String,Long> states=backlog.stream().collect(Collectors.groupingBy(ReportRow::status,TreeMap::new,Collectors.counting()));
        Map<String,Long> assignments=backlog.stream().collect(Collectors.groupingBy(LoyaltyReports::assignmentBucket,TreeMap::new,Collectors.counting()));
        Map<String,Map<String,Long>> statusAssignments=backlog.stream().collect(Collectors.groupingBy(ReportRow::status,
                TreeMap::new,Collectors.groupingBy(LoyaltyReports::assignmentBucket,TreeMap::new,Collectors.counting())));
        long known=workload.stream().filter(ReportRow::assignmentKnown).count();
        long debit=0;
        long reversal=0;
        try {
            for(ReportRow row:ledger) {
                long delta=safe(row.pointsDelta());
                if("REDEMPTION_DEBIT".equals(row.action())) debit=safe(Math.addExact(debit,delta));
                else if("REDEMPTION_REVERSAL".equals(row.action())) reversal=safe(Math.addExact(reversal,delta));
            }
            return new Summary(accepted.size(),workload.size(),actions.getOrDefault("FULFILL",0L),
                    actions.getOrDefault("FULFILL_REPLACEMENT",0L),backlog.size(),debit,reversal,
                    safe(Math.addExact(debit,reversal)),ledger.size(),known,workload.size()-known,actions,states,assignments,statusAssignments);
        } catch(ArithmeticException ex) {
            throw new AppException(ErrorCode.VALIDATION_ERROR,"Loyalty points aggregate exceeds signed range; narrow report");
        }
    }
}
