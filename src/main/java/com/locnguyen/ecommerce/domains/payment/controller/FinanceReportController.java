package com.locnguyen.ecommerce.domains.payment.controller;

import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.domains.payment.dto.FinanceReportModels.*;
import com.locnguyen.ecommerce.domains.payment.service.FinanceReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/v1/admin/finance")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('staff-session') and hasAuthority('permission:finance.read')")
public class FinanceReportController {
    private final FinanceReportService service;
    @GetMapping("/summary")
    @PreAuthorize("hasAuthority('staff-session') and hasAuthority('permission:finance.read')")
    public ResponseEntity<ApiResponse<Summary>> summary(
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(defaultValue="ALL") Method method) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(service.summary(fromDate,toDate,method)));
    }
    @GetMapping("/transactions")
    @PreAuthorize("hasAuthority('staff-session') and hasAuthority('permission:finance.read')")
    public ResponseEntity<ApiResponse<Detail>> transactions(@RequestParam String reportToken,
            @RequestParam MetricKey metricKey,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="25") int size,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate day,
            @RequestParam(required=false) String method) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(service.detail(reportToken,metricKey,page,size,day,method)));
    }
}
