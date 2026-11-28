package com.locnguyen.ecommerce.domains.addresscatalog.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.addresscatalog.model.AddressCatalogModels.*;
import com.locnguyen.ecommerce.domains.addresscatalog.repository.AddressCatalogRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AddressCatalog {

    private final AddressCatalogRepository repository;

    public boolean hasActiveProvince(String provinceCode) {
        return repository.hasActiveProvince(provinceCode);
    }

    public List<Province> provinces() {
        return repository.findActiveProvinces();
    }

    public List<Ward> wards(String provinceCode) {
        var rows = repository.findActiveWards(provinceCode);
        if (rows.isEmpty()) {
            throw new AppException(ErrorCode.NOT_FOUND, "Unknown or inactive province");
        }
        return rows.stream().filter(ward -> ward.code() != null).toList();
    }

    public AddressUnits resolve(String provinceCode, String wardCode) {
        return repository.findActiveWard(provinceCode, wardCode)
                .orElseThrow(() -> new AppException(ErrorCode.VALIDATION_ERROR,
                        "Select an active ward within the selected province"));
    }
}
