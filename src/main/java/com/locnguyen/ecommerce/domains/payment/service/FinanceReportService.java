package com.locnguyen.ecommerce.domains.payment.service;

import com.locnguyen.ecommerce.domains.payment.dto.FinanceReportModels.Detail;
import com.locnguyen.ecommerce.domains.payment.dto.FinanceReportModels.Method;
import com.locnguyen.ecommerce.domains.payment.dto.FinanceReportModels.MetricKey;
import com.locnguyen.ecommerce.domains.payment.dto.FinanceReportModels.Summary;

import java.time.LocalDate;

public interface FinanceReportService {
    Summary summary(LocalDate from,LocalDate to,Method method);
    Detail detail(String reportToken,MetricKey metric,int page,int size,LocalDate day,String method);
}
