package com.locnguyen.ecommerce.domains.address.service;

import com.locnguyen.ecommerce.domains.address.dto.AddressResponse;
import com.locnguyen.ecommerce.domains.address.dto.CreateAddressRequest;
import com.locnguyen.ecommerce.domains.address.dto.UpdateAddressRequest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AddressService {

    List<AddressResponse> getMyAddresses();

    List<AddressResponse> getCustomerAddresses(UUID customerId);

    Optional<AddressResponse> findShippingAddress(UUID customerId, UUID addressId);

    AddressResponse getAddressById(UUID addressId);

    AddressResponse createAddress(CreateAddressRequest request);

    AddressResponse updateAddress(UUID addressId, UpdateAddressRequest request);

    void deleteAddress(UUID addressId);
}
