package com.locnguyen.ecommerce.domains.payment.service.impl;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.payment.dto.FinanceReportModels.*;
import com.locnguyen.ecommerce.domains.payment.service.FinanceReportService;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Account;
import com.locnguyen.ecommerce.domains.user.permission.service.EffectivePermissions;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class FinanceReportServiceImpl implements FinanceReportService {
    private final FinanceReportReader reader;
    private final FinanceReportCache cache;
    private final EffectivePermissions permissions;
    // This outer service is deliberately NOT transactional: live ACL before and after the
    // isolated repeatable-read projection, independent of the report's business snapshot.
    private Account actor() {
        if(!SecurityUtils.hasAuthority("staff-session")) throw new AppException(ErrorCode.FORBIDDEN);
        return SecurityUtils.getCurrentUsername().flatMap(permissions::activeAccount)
                .filter(a->!a.roles().contains(RoleName.CUSTOMER))
                .filter(a->a.roles().stream().anyMatch(role->(role==RoleName.ADMIN||role==RoleName.SUPER_ADMIN)
                        &&SecurityUtils.hasRole(role.name())))
                .filter(a->permissions.allowsGlobal(a,"finance.read"))
                .orElseThrow(()->new AppException(ErrorCode.FORBIDDEN));
    }
    private void unchanged(Account before) {
        Account now=actor();
        if(!before.id().equals(now.id())) throw new AppException(ErrorCode.FORBIDDEN);
        if(!before.version().equals(now.version()))
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION,"Finance permissions changed; reload summary");
    }
    @Override
    public Summary summary(LocalDate from,LocalDate to,Method method) {
        Account account=actor();
        Filter f=FinanceReportProjection.filter(from,to,method,LocalDate.now(FinanceReportProjection.ZONE));
        long started=System.nanoTime();
        var lease=cache.reserve(account.id().toString());
        boolean retained=false;
        try {
            Dataset dataset=reader.read(f);
            unchanged(account);
            Summary summary=FinanceReportProjection.summary(dataset,lease.token(),Instant.now().plus(FinanceReportCache.TTL));
            timeout(started);
            cache.publish(lease,new Snapshot(account.id().toString(),account.version(),summary,dataset));
            timeout(started);
            unchanged(account);
            retained=true;
            return summary;
        } finally { if(!retained)cache.release(lease); }
    }
    @Override
    public Detail detail(String reportToken,MetricKey metric,int page,int size,LocalDate day,String method) {
        Account account=actor();
        Snapshot snapshot=cache.load(reportToken,account.id().toString());
        if(!account.id().toString().equals(snapshot.actor())) throw new AppException(ErrorCode.FORBIDDEN);
        if(!account.version().equals(snapshot.revision())||!snapshot.summary().expiresAt().isAfter(Instant.now()))
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION,"Finance report expired or permission changed; reload summary");
        Detail detail=FinanceReportProjection.detail(snapshot,metric,page,size,day,method);
        unchanged(account);
        if(!snapshot.summary().expiresAt().isAfter(Instant.now()))
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION,"Finance report expired; reload summary");
        return detail;
    }
    private static void timeout(long started) {
        if(System.nanoTime()-started>TimeUnit.SECONDS.toNanos(10))
            throw new AppException(ErrorCode.VALIDATION_ERROR,"Finance report exceeded time budget; choose shorter dates");
    }
}
