package com.locnguyen.ecommerce.domains.customer.loyalty.controller;

import static com.locnguyen.ecommerce.domains.customer.loyalty.controller.LoyaltyCustomerController.KEY;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.*;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyOperationsModels.*;
import com.locnguyen.ecommerce.domains.customer.loyalty.service.LoyaltyOperations;
import com.locnguyen.ecommerce.domains.customer.loyalty.service.LoyaltyReports;
import java.util.List;
import com.locnguyen.ecommerce.domains.customer.loyalty.service.LoyaltyAccess;
import com.locnguyen.ecommerce.domains.customer.loyalty.service.LoyaltyCatalog;
import com.locnguyen.ecommerce.domains.customer.loyalty.service.LoyaltyRedemptions;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping(AppConstants.API_V1 + "/admin/loyalty")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAuthority('staff-session')")
public class LoyaltyAdminController {
    private final LoyaltyCatalog catalog;
    private final LoyaltyRedemptions redemptions;
    private final LoyaltyAccess access;
    private final LoyaltyOperations operations;
    private final LoyaltyReports reports;

    @GetMapping("/capabilities")
    public ApiResponse<Set<LoyaltyAccess.Permission>> capabilities() {
        return ApiResponse.success(access.adminCapabilities());
    }

    @GetMapping("/operations/capabilities")
    public ApiResponse<Capabilities> operationsCapabilities() {
        return ApiResponse.success(operations.capabilities());
    }

    @GetMapping("/operations/redemptions")
    public ApiResponse<List<Operations>> batchOperations(@RequestParam List<UUID> ids) {
        return ApiResponse.success(operations.batch(ids));
    }

    @GetMapping("/operations/assignees")
    public ApiResponse<List<Assignee>> assignees() {
        return ApiResponse.success(operations.assignees());
    }

    @GetMapping("/redemptions/{redemptionId}/operations")
    public ApiResponse<Operations> operations(@PathVariable UUID redemptionId) {
        return ApiResponse.success(operations.get(redemptionId));
    }

    @GetMapping("/redemptions/{redemptionId}/operations/history")
    public ApiResponse<PagedResponse<Change>> operationsHistory(@PathVariable UUID redemptionId,
            @RequestParam(defaultValue = "0") int page,@RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(operations.history(redemptionId,LoyaltyPages.request(page,size)));
    }

    @PutMapping("/redemptions/{redemptionId}/operations/assignment")
    public ApiResponse<Operations> assignment(@PathVariable UUID redemptionId,
            @RequestHeader(value=KEY,required=false) String key,@Valid @RequestBody AssignmentInput input) {
        return ApiResponse.success(operations.assign(redemptionId,input,key));
    }

    @PutMapping("/redemptions/{redemptionId}/operations/preparation")
    public ApiResponse<Operations> preparation(@PathVariable UUID redemptionId,
            @RequestHeader(value=KEY,required=false) String key,@Valid @RequestBody PreparationInput input) {
        return ApiResponse.success(operations.prepare(redemptionId,input,key));
    }

    @PostMapping("/operations/report-snapshots")
    public ApiResponse<Snapshot> reportSnapshot(@RequestBody ReportRequest request) {
        return ApiResponse.success(reports.create(request));
    }

    @GetMapping("/operations/report-snapshots/{token}/rows")
    public ApiResponse<PagedResponse<ReportRow>> reportRows(@PathVariable String token,@RequestParam Section section,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ApiResponse.success(reports.rows(token,section,LoyaltyPages.request(page,size)));
    }

    @GetMapping("/programs")
    public ApiResponse<PagedResponse<Program>> listPrograms(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(catalog.programs(LoyaltyPages.request(page, size)));
    }

    @GetMapping("/programs/{programId}")
    public ApiResponse<Program> getProgram(@PathVariable UUID programId) {
        return ApiResponse.success(catalog.getProgram(programId));
    }

    @PostMapping("/programs")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Program> createProgram(@RequestHeader(value = KEY, required = false) String key,
            @Valid @RequestBody ProgramInput input) {
        return ApiResponse.created(catalog.saveProgram(null, input, key));
    }

    @PutMapping("/programs/{programId}")
    public ApiResponse<Program> updateProgram(@PathVariable UUID programId,
            @RequestHeader(value = KEY, required = false) String key, @Valid @RequestBody ProgramInput input) {
        return ApiResponse.success(catalog.saveProgram(programId, input, key));
    }

    @PutMapping("/programs/{programId}/publication")
    public ApiResponse<Program> publishProgram(@PathVariable UUID programId,
            @RequestHeader(value = KEY, required = false) String key, @Valid @RequestBody Publication input) {
        return ApiResponse.success(catalog.publishProgram(programId, input, key));
    }

    @GetMapping("/rewards")
    public ApiResponse<PagedResponse<Reward>> listRewards(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(catalog.rewards(LoyaltyPages.request(page, size)));
    }

    @GetMapping("/rewards/{rewardId}")
    public ApiResponse<Reward> getReward(@PathVariable UUID rewardId) {
        return ApiResponse.success(catalog.getReward(rewardId));
    }

    @PostMapping("/rewards")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Reward> createReward(@RequestHeader(value = KEY, required = false) String key,
            @Valid @RequestBody RewardInput input) {
        return ApiResponse.created(catalog.saveReward(null, input, key));
    }

    @PutMapping("/rewards/{rewardId}")
    public ApiResponse<Reward> updateReward(@PathVariable UUID rewardId,
            @RequestHeader(value = KEY, required = false) String key, @Valid @RequestBody RewardInput input) {
        return ApiResponse.success(catalog.saveReward(rewardId, input, key));
    }

    @PutMapping("/rewards/{rewardId}/publication")
    public ApiResponse<Reward> publishReward(@PathVariable UUID rewardId,
            @RequestHeader(value = KEY, required = false) String key, @Valid @RequestBody Publication input) {
        return ApiResponse.success(catalog.publishReward(rewardId, input, key));
    }

    @GetMapping("/redemptions")
    public ApiResponse<PagedResponse<Redemption>> listRedemptions(@RequestParam(required = false) UUID customerId,
            @RequestParam(required = false) Status status, @RequestParam(required = false) Boolean reviewRequired,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(redemptions.listAdmin(customerId, status, reviewRequired, LoyaltyPages.request(page, size)));
    }

    @GetMapping("/redemptions/{redemptionId}")
    public ApiResponse<Redemption> getRedemption(@PathVariable UUID redemptionId) {
        return ApiResponse.success(redemptions.getAdmin(redemptionId));
    }

    @PostMapping("/redemptions/{redemptionId}/actions")
    public ApiResponse<Redemption> act(@PathVariable UUID redemptionId,
            @RequestHeader(value = KEY, required = false) String key, @Valid @RequestBody Action input) {
        return ApiResponse.success(redemptions.act(redemptionId, input, key));
    }
}
