package com.locnguyen.ecommerce.domains.customer.loyalty.controller;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import org.springframework.data.domain.PageRequest;

final class LoyaltyPages {
    private LoyaltyPages() {}

    static PageRequest request(int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Page must be nonnegative and size between 1 and 100");
        }
        return PageRequest.of(page, size);
    }
}
