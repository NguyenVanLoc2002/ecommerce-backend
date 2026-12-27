package com.locnguyen.ecommerce.domains.productvariant.service;

import com.locnguyen.ecommerce.domains.productvariant.repository.ProductVariantRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class VariantSkuLookup {

    private final ProductVariantRepository variants;

    public Map<String, UUID> findVisibleIds(List<String> skus) {
        return variants.findVisibleSkuIdentities(skus).stream().collect(Collectors.toMap(
                ProductVariantRepository.SkuIdentity::getSku,
                ProductVariantRepository.SkuIdentity::getId));
    }
}
