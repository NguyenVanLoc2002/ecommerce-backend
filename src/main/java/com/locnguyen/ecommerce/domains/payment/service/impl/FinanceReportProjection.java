package com.locnguyen.ecommerce.domains.payment.service.impl;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.payment.dto.FinanceReportModels.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class FinanceReportProjection {
    public static final ZoneId ZONE=ZoneId.of("Asia/Ho_Chi_Minh");
    private FinanceReportProjection() {}
    public static Filter filter(LocalDate from,LocalDate to,Method method,LocalDate today) {
        if (from==null&&to==null) { to=today; from=to.minusDays(29); }
        if (from==null||to==null||from.isAfter(to)||to.isAfter(today))
            throw new AppException(ErrorCode.BAD_REQUEST,"Provide both valid inclusive dates, ending no later than today");
        if (ChronoUnit.DAYS.between(from,to)>=90)
            throw new AppException(ErrorCode.VALIDATION_ERROR,"Finance report allows at most 90 days");
        try { return new Filter(from,to,method==null?Method.ALL:method,micros(from),micros(to.plusDays(1))); }
        catch (ArithmeticException|java.time.DateTimeException e) { throw new AppException(ErrorCode.BAD_REQUEST,"Invalid finance date"); }
    }
    private static long micros(LocalDate day) { return Math.multiplyExact(day.atStartOfDay(ZONE).toEpochSecond(),1_000_000L); }
    public static Instant instant(long micros) { return Instant.ofEpochSecond(Math.floorDiv(micros,1_000_000L),Math.floorMod(micros,1_000_000L)*1000L); }
    private static LocalDate date(Row row) { return instant(row.recordedMicros()).atZone(ZONE).toLocalDate(); }

    public static Summary summary(Dataset dataset,String token,Instant expires) {
        Filter f=dataset.filter();
        Totals total=new Totals();
        Map<LocalDate,Totals> days=new HashMap<>();
        Map<String,Totals> methods=new HashMap<>();
        for (Row row:dataset.rows()) {
            total.add(row);
            days.computeIfAbsent(date(row),ignored->new Totals()).add(row);
            methods.computeIfAbsent(row.method(),ignored->new Totals()).add(row);
        }
        for (Unknown unknown:dataset.unbucketed()) {
            total.undated(unknown.metrics());
            methods.computeIfAbsent(unknown.method(),ignored->new Totals()).undated(unknown.metrics());
        }
        List<Series> series=new ArrayList<>();
        for (LocalDate day=f.fromDate();!day.isAfter(f.toDate());day=day.plusDays(1)) {
            Totals t=days.getOrDefault(day,new Totals());
            for (Unknown u:dataset.unbucketed()) t.undated(u.metrics());
            series.add(new Series(day,null,t.metrics()));
        }
        List<String> groupMethods=f.method()==Method.ALL?List.of("COD","ONLINE","EXCHANGE"):List.of(f.method().name());
        List<Series> byMethod=groupMethods.stream()
                .map(m->new Series(null,m,methods.getOrDefault(m,new Totals()).metrics())).toList();
        return new Summary(token,expires,dataset.asOf(),f.fromDate(),f.toDate(),instant(f.fromMicros()),instant(f.toMicros()),
                ZONE.getId(),"VND","RECORDED","GLOBAL",f.method(),total.metrics(),series,byMethod);
    }

    public static Detail detail(Snapshot snapshot,MetricKey metric,int page,int size,LocalDate day,String method) {
        Filter f=snapshot.dataset().filter();
        if (page<0||size<1||size>100||metric==null||day!=null&&(day.isBefore(f.fromDate())||day.isAfter(f.toDate())))
            throw new AppException(ErrorCode.BAD_REQUEST,"Invalid finance drill-down");
        if (method!=null && !List.of("COD","ONLINE","EXCHANGE").contains(method))
            throw new AppException(ErrorCode.BAD_REQUEST,"Invalid finance method");
        if (method!=null&&f.method()!=Method.ALL&&!method.equals(f.method().name()))
            throw new AppException(ErrorCode.BAD_REQUEST,"Drill-down outside snapshot method");
        Totals t=new Totals();
        List<DetailRow> result=new ArrayList<>();
        long start=(long)page*size;
        int total=0;
        for (Row row:snapshot.dataset().rows()) {
            if ((day!=null&&!date(row).equals(day))||(method!=null&&!row.method().equals(method))) continue;
            t.add(row);
            if (!row.amounts().containsKey(metric)&&!row.unresolved().contains(metric)) continue;
            if (total>=start&&result.size()<size) {
                BigDecimal contribution=row.amounts().get(metric);
                BigDecimal signed=contribution;
                if (row.kind()==Kind.REFUND&&metric==MetricKey.RECORDED_REFUNDED&&signed!=null) signed=signed.negate();
                result.add(new DetailRow(row.kind(),row.id(),row.orderCode(),row.paymentCode(),row.refundCode(),
                        row.method(),instant(row.recordedMicros()),row.source(),row.sourceStatus(),
                        signed==null?null:signed.toPlainString(),contribution==null?null:contribution.toPlainString(),
                        contribution==null?Coverage.NOT_AVAILABLE:Coverage.AVAILABLE));
            }
            total++;
        }
        for (Unknown u:snapshot.dataset().unbucketed()) if(method==null||method.equals(u.method())) t.undated(u.metrics());
        return new Detail(snapshot.summary().reportToken(),metric,snapshot.summary().asOf(),t.metrics().get(metric),page,size,total,List.copyOf(result));
    }
    private static class Total {
        BigDecimal sum=BigDecimal.ZERO.setScale(2);
        long known,missing;
        boolean undated;
        void add(BigDecimal amount) { sum=sum.add(amount);known++; }
        Metric metric(MetricKey key) {
            String basis=switch(key) {
                case RECORDED_COLLECTED,RECORDED_REFUNDED,NET_RECORDED -> "RECORDED_EVENT";
                case ORDER_GROSS,CANCELLED_VALUE -> "ORDER_CREATION_COHORT";
                case OUTSTANDING,COD_AWAITING_COLLECTION -> "ORDER_CREATION_COHORT_AS_OF";
                case COD_RECONCILIATION -> "RECONCILIATION";
            };
            if(key==MetricKey.COD_RECONCILIATION)
                return new Metric(Coverage.NOT_AVAILABLE,null,null,0,null,false,"NO_AUTHORITATIVE_RECONCILIATION_SOURCE",basis);
            if(missing>0||undated) {
                return new Metric(known==0?Coverage.NOT_AVAILABLE:Coverage.PARTIAL,null,known==0?null:sum.toPlainString(),known,
                        undated?null:missing,undated,undated?(missing>0?"UNDATED_AND_INCONSISTENT_SOURCE":"UNDATED_SOURCE"):"INCONSISTENT_SOURCE",basis);
            }
            return new Metric(Coverage.AVAILABLE,sum.toPlainString(),sum.toPlainString(),known,0L,false,null,basis);
        }
    }
    private static class Totals {
        final Map<MetricKey,Total> values=new EnumMap<>(MetricKey.class);
        Totals() { for(MetricKey key:MetricKey.values()) values.put(key,new Total()); }
        void add(Row row) { row.amounts().forEach((k,a)->values.get(k).add(a));row.unresolved().forEach(k->values.get(k).missing++); }
        void undated(Set<MetricKey> keys){keys.forEach(k->values.get(k).undated=true);}
        Map<MetricKey,Metric> metrics(){
            Map<MetricKey,Metric> result=new EnumMap<>(MetricKey.class);
            values.forEach((key,total)->result.put(key,total.metric(key)));
            return result;
        }
    }
}
