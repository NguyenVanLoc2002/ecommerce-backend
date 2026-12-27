package com.locnguyen.ecommerce.domains.payment.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.domains.payment.dto.FinanceReportModels.*;
import com.locnguyen.ecommerce.domains.payment.service.impl.FinanceReportProjection;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FinanceReportProjectionTest {
    @Test void dateValidationAndVietnamHalfOpenDay() {
        LocalDate today=LocalDate.of(2026,12,26);
        Filter f=FinanceReportProjection.filter(null,null,null,today);
        assertThat(f.fromDate()).isEqualTo(today.minusDays(29));
        Filter day=FinanceReportProjection.filter(today,today,Method.ALL,today);
        assertThat(FinanceReportProjection.instant(day.fromMicros())).isEqualTo(Instant.parse("2026-12-25T17:00:00Z"));
        assertThat(FinanceReportProjection.instant(day.toMicros())).isEqualTo(Instant.parse("2026-12-26T17:00:00Z"));
        assertThatThrownBy(()->FinanceReportProjection.filter(today.minusDays(90),today,Method.ALL,today)).isInstanceOf(AppException.class);
        assertThatThrownBy(()->FinanceReportProjection.filter(null,today,Method.ALL,today)).isInstanceOf(AppException.class);
    }
    @Test void signedTotalsAndUnknownCoverageNeverPretendZero() {
        LocalDate today=LocalDate.of(2026,12,26);
        Filter f=FinanceReportProjection.filter(today.minusDays(1),today,Method.ALL,today);
        long cut=f.toMicros()-86400000000L;
        Row payment=new Row(Kind.COLLECTION,"p","o","P",null,"COD",cut-1,"PAYMENT_COD_V1","REFUNDED",
                Map.of(MetricKey.RECORDED_COLLECTED,new BigDecimal("200000"),MetricKey.NET_RECORDED,new BigDecimal("200000")),Set.of());
        Row refund=new Row(Kind.REFUND,"r","o","P","R","COD",cut,"REFUND_FINALIZE_V1","COMPLETED",
                Map.of(MetricKey.RECORDED_REFUNDED,new BigDecimal("200000"),MetricKey.NET_RECORDED,new BigDecimal("-200000")),Set.of());
        Instant now=Instant.now();
        Dataset dataset=new Dataset(now,f,List.of(refund,payment),List.of());
        Summary summary=FinanceReportProjection.summary(dataset,"test",now.plusSeconds(300));
        assertThat(new BigDecimal(summary.metrics().get(MetricKey.NET_RECORDED).value())).isEqualByComparingTo("0");
        assertThat(summary.series().get(0).metrics().get(MetricKey.NET_RECORDED).value()).isEqualTo("200000.00");
        assertThat(summary.series().get(1).metrics().get(MetricKey.NET_RECORDED).value()).isEqualTo("-200000.00");
        Detail detail=FinanceReportProjection.detail(new Snapshot("a","1",summary,dataset),MetricKey.NET_RECORDED,0,1,today,null);
        assertThat(detail.totalRows()).isEqualTo(1);assertThat(detail.rows().get(0).signedAmount()).isEqualTo("-200000");
        Dataset partial=new Dataset(now,f,List.of(refund,payment),List.of(new Unknown("ONLINE",Set.of(MetricKey.RECORDED_COLLECTED,MetricKey.NET_RECORDED))));
        Summary result=FinanceReportProjection.summary(partial,"test",now.plusSeconds(300));
        assertThat(result.metrics().get(MetricKey.NET_RECORDED).coverage()).isEqualTo(Coverage.PARTIAL);
        assertThat(result.metrics().get(MetricKey.NET_RECORDED).value()).isNull();
        assertThat(result.metrics().get(MetricKey.NET_RECORDED).missingCount()).isNull();
        assertThat(result.byMethod().get(1).metrics().get(MetricKey.RECORDED_COLLECTED).coverage()).isEqualTo(Coverage.NOT_AVAILABLE);
    }
}
