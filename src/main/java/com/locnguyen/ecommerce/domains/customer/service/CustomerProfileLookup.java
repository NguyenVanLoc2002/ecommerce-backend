package com.locnguyen.ecommerce.domains.customer.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.customer.repository.CustomerRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CustomerProfileLookup {

    private final CustomerRepository customerRepository;

    public void requireExistingProfile(UUID customerId) {
        if (!customerRepository.existsByIdAndDeletedFalse(customerId)) {
            throw new AppException(ErrorCode.CUSTOMER_NOT_FOUND);
        }
    }
}
