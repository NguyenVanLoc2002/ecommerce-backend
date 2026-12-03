package com.locnguyen.ecommerce.domains.admin.service.impl;

import com.locnguyen.ecommerce.domains.customer.service.MembershipPolicy;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.customer.dto.AdminCustomerFilter;
import com.locnguyen.ecommerce.domains.admin.dto.AdminCustomerResponse;
import com.locnguyen.ecommerce.domains.admin.dto.UpdateCustomerRequest;
import com.locnguyen.ecommerce.domains.admin.dto.UpdateCustomerStatusRequest;
import com.locnguyen.ecommerce.domains.admin.service.AdminCustomerService;
import com.locnguyen.ecommerce.domains.auditlog.enums.AuditAction;
import com.locnguyen.ecommerce.domains.auditlog.service.AuditLogService;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.catalogasset.enums.CatalogUploadPurpose;
import com.locnguyen.ecommerce.domains.catalogasset.service.CatalogAssetService;
import com.locnguyen.ecommerce.domains.customer.repository.CustomerRepository;
import com.locnguyen.ecommerce.domains.customer.specification.CustomerSpecification;
import com.locnguyen.ecommerce.domains.customer.service.CustomerProfileLookup;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseSummary;
import com.locnguyen.ecommerce.domains.order.service.OrderPurchaseSummary;
import com.locnguyen.ecommerce.domains.user.entity.User;
import com.locnguyen.ecommerce.domains.user.enums.UserStatus;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminCustomerServiceImpl implements AdminCustomerService {

    private final CustomerRepository customerRepository;
    private final MembershipPolicy membershipPolicy;
    private final UserRepository userRepository;
    private final AuditLogService auditLogService;
    private final CatalogAssetService catalogAssetService;
    private final CustomerProfileLookup customerProfileLookup;
    private final OrderPurchaseSummary orderPurchaseSummary;

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<AdminCustomerResponse> getCustomers(AdminCustomerFilter filter,
                                                             Pageable pageable) {
        return PagedResponse.of(
                customerRepository.findAll(CustomerSpecification.withFilter(filter), withAccountSort(pageable))
                        .map(this::toResponse)
        );
    }

    private Pageable withAccountSort(Pageable pageable) {
        if (pageable.isUnpaged()) {
            return pageable;
        }
        Sort sort = Sort.by(pageable.getSort().stream()
                .map(order -> switch (order.getProperty()) {
                    case "status", "email" -> order.withProperty("user." + order.getProperty());
                    default -> order;
                })
                .toList());
        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort);
    }

    @Override
    @Transactional(readOnly = true)
    public AdminCustomerResponse getCustomerById(UUID id) {
        return toResponse(findCustomerOrThrow(id));
    }

    @Override
    @PreAuthorize("hasAnyRole('STAFF', 'ADMIN', 'SUPER_ADMIN')")
    @Transactional(readOnly = true)
    public CustomerPurchaseSummary getCustomerSummary(UUID customerId) {
        customerProfileLookup.requireExistingProfile(customerId);
        return orderPurchaseSummary.summarize(customerId);
    }

    @Override
    @Transactional
    public AdminCustomerResponse updateCustomer(UUID id, UpdateCustomerRequest request) {
        Customer customer = findCustomerForUpdate(id);
        User user = customer.getUser();
        if (user == null) {
            throw new AppException(ErrorCode.USER_NOT_FOUND);
        }
        rejectSystemAccount(user);

        boolean userChanged = false;

        if (request.getFirstName() != null) {
            user.setFirstName(request.getFirstName().trim());
            userChanged = true;
        }
        if (request.getLastName() != null) {
            user.setLastName(request.getLastName().trim());
            userChanged = true;
        }
        if (request.getPhoneNumber() != null) {
            String newPhone = request.getPhoneNumber().trim();
            if (!newPhone.equals(user.getPhoneNumber())
                    && userRepository.existsByPhoneNumber(newPhone)) {
                throw new AppException(ErrorCode.PHONE_ALREADY_EXISTS);
            }
            user.setPhoneNumber(newPhone);
            userChanged = true;
        }

        if (request.getGender() != null) {
            customer.setGender(request.getGender());
        }
        if (request.getBirthDate() != null) {
            customer.setBirthDate(request.getBirthDate());
        }
        String previousAsset = customer.getAssetStorageKey();
        boolean sameAvatarAsset = request.getAvatarStorageKey() != null && request.getAvatarStorageKey().trim().equals(previousAsset);
        if (request.getAvatarStorageKey() != null && !request.getAvatarStorageKey().isBlank() && !sameAvatarAsset && request.getAvatarUrl() != null && !request.getAvatarUrl().isBlank()) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Provide either avatarUrl or avatarStorageKey");
        }
        if (request.getAvatarStorageKey() != null && !request.getAvatarStorageKey().isBlank() && !sameAvatarAsset) {
            var asset = catalogAssetService.claimVerifiedAsset(request.getAvatarStorageKey().trim(), CatalogUploadPurpose.CUSTOMER_AVATAR);
            customer.setAvatarUrl(asset.mediaUrl());
            customer.setAssetStorageKey(asset.storageKey());
        } else if ((request.getAvatarStorageKey() == null || request.getAvatarStorageKey().isBlank()) && request.getAvatarUrl() != null) {
            String trimmed = request.getAvatarUrl().trim();
            customer.setAvatarUrl(trimmed.isEmpty() ? null : trimmed);
            customer.setAssetStorageKey(null);
        }

        if (userChanged) {
            userRepository.save(user);
        }
        customer = customerRepository.saveAndFlush(customer);
        if (previousAsset != null && !previousAsset.equals(customer.getAssetStorageKey())) catalogAssetService.detachAsset(previousAsset, "CUSTOMER", customer.getId());
        if (customer.getAssetStorageKey() != null && !customer.getAssetStorageKey().equals(previousAsset)) catalogAssetService.associateAsset(customer.getAssetStorageKey(), CatalogUploadPurpose.CUSTOMER_AVATAR, "CUSTOMER", customer.getId());

        log.info("Admin updated customer: id={} by={}",
                id, SecurityUtils.getCurrentUsernameOrSystem());
        auditLogService.log(AuditAction.CUSTOMER_UPDATED, "CUSTOMER", String.valueOf(id));

        return toResponse(customer);
    }

    @Override
    @Transactional
    public AdminCustomerResponse updateCustomerStatus(UUID id, UpdateCustomerStatusRequest request) {
        Customer customer = findCustomerForUpdate(id);
        User user = customer.getUser();
        if (user == null) {
            throw new AppException(ErrorCode.USER_NOT_FOUND);
        }
        rejectSystemAccount(user);

        String expectedVersion = request.getWriteVersion();
        if (expectedVersion != null && !expectedVersion.equals(writeVersion(customer, user))) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        }

        UserStatus newStatus = request.getStatus();
        if (newStatus != user.getStatus()) {
            user.setStatus(newStatus);
            userRepository.saveAndFlush(user);
        } else if (expectedVersion != null) {
            return toResponse(customer);
        }

        log.info("Admin changed customer status: id={} -> {} by={}",
                id, newStatus, SecurityUtils.getCurrentUsernameOrSystem());
        if (expectedVersion != null) {
            auditLogService.logInTransaction(AuditAction.CUSTOMER_STATUS_CHANGED, "CUSTOMER",
                    String.valueOf(id), "status=" + newStatus);
        } else {
            auditLogService.log(AuditAction.CUSTOMER_STATUS_CHANGED, "CUSTOMER",
                    String.valueOf(id), "status=" + newStatus);
        }

        return toResponse(customer);
    }

    @Override
    @Transactional
    public void deleteCustomer(UUID id) {
        Customer customer = findCustomerForUpdate(id);
        User user = customer.getUser();
        rejectSystemAccount(user);
        String actor = SecurityUtils.getCurrentUsernameOrSystem();

        if (user != null) {
            user.setStatus(UserStatus.INACTIVE);
            user.softDelete(actor);
            userRepository.save(user);
        }

        customer.softDelete(actor);
        customerRepository.save(customer);

        log.info("Admin soft-deleted customer: id={} by={}", id, actor);
        auditLogService.log(AuditAction.CUSTOMER_DELETED, "CUSTOMER", String.valueOf(id),
                "soft delete by admin");
    }

    private void rejectSystemAccount(User user) {
        if (user != null && user.hasSystemRole()) {
            throw new AppException(ErrorCode.FORBIDDEN, "Manage system accounts through the staff API");
        }
    }

    private Customer findCustomerOrThrow(UUID id) {
        return customerRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.CUSTOMER_NOT_FOUND));
    }

    private Customer findCustomerForUpdate(UUID id) {
        return customerRepository.findActiveProfileForUpdate(id)
                .orElseThrow(() -> new AppException(ErrorCode.CUSTOMER_NOT_FOUND));
    }

    private String writeVersion(Customer customer, User user) {
        return customer.getVersion() + ":" + user.getVersion();
    }

    private AdminCustomerResponse toResponse(Customer customer) {
        User user = customer.getUser();
        AdminCustomerResponse.AdminCustomerResponseBuilder builder = AdminCustomerResponse.builder()
                .id(customer.getId())
                .gender(customer.getGender())
                .birthDate(customer.getBirthDate())
                .avatarUrl(customer.getAvatarUrl())
                .avatarStorageKey(customer.getAssetStorageKey())
                .loyaltyPoints(customer.getLoyaltyPoints())
                    .membership(membershipPolicy.progress(customer.getLoyaltyPoints(), customer.getQualifyingPoints()))
                .createdAt(customer.getCreatedAt())
                .updatedAt(customer.getUpdatedAt());

        if (user != null) {
            builder.userId(user.getId())
                    .writeVersion(writeVersion(customer, user))
                    .email(user.getEmail())
                    .firstName(user.getFirstName())
                    .lastName(user.getLastName())
                    .phoneNumber(user.getPhoneNumber())
                    .status(user.getStatus());
        }

        return builder.build();
    }
}
