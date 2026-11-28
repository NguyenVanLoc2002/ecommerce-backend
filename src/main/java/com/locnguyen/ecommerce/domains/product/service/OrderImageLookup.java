package com.locnguyen.ecommerce.domains.product.service;

import com.locnguyen.ecommerce.domains.product.entity.ProductMedia;
import com.locnguyen.ecommerce.domains.product.enums.MediaType;
import com.locnguyen.ecommerce.domains.product.repository.ProductMediaRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class OrderImageLookup {
    private final ProductMediaRepository productMediaRepository;

    public String resolve(UUID productId, UUID variantId) {
        String variantImage = selectPreferredImage(productMediaRepository
                .findByProductIdAndVariantIdAndMediaTypeOrderBySortOrderAsc(
                        productId, variantId, MediaType.IMAGE));
        if (variantImage != null) {
            return variantImage;
        }

        return selectPreferredImage(productMediaRepository
                .findByProductIdAndVariantIsNullAndMediaTypeOrderBySortOrderAsc(
                        productId, MediaType.IMAGE));
    }

    private String selectPreferredImage(List<ProductMedia> media) {
        return media.stream()
                .filter(ProductMedia::isPrimary)
                .map(ProductMedia::getMediaUrl)
                .findFirst()
                .orElseGet(() -> media.stream()
                        .map(ProductMedia::getMediaUrl)
                        .findFirst()
                        .orElse(null));
    }
}
