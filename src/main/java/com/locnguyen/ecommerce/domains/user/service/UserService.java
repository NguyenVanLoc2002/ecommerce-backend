package com.locnguyen.ecommerce.domains.user.service;

import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.user.dto.UpdateProfileRequest;
import com.locnguyen.ecommerce.domains.user.dto.UserProfileResponse;
import java.util.UUID;

public interface UserService {

    UserProfileResponse getMyProfile();

    UserProfileResponse updateMyProfile(UpdateProfileRequest request);

    Customer getCurrentCustomer();

    default UUID getCurrentCustomerId() {
        return getCurrentCustomer().getId();
    }

    UUID getCurrentUserId();
}
