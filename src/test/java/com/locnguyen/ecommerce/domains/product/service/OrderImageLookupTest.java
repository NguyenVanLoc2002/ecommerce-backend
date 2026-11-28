package com.locnguyen.ecommerce.domains.product.service;

import com.locnguyen.ecommerce.domains.product.entity.ProductMedia;
import com.locnguyen.ecommerce.domains.product.enums.MediaType;
import com.locnguyen.ecommerce.domains.product.repository.ProductMediaRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class OrderImageLookupTest {
    private final ProductMediaRepository media = mock(ProductMediaRepository.class);
    private final OrderImageLookup lookup = new OrderImageLookup(media);
    private final UUID product = UUID.randomUUID();
    private final UUID variant = UUID.randomUUID();

    @Test
    void usesPrimaryVariantImageWithoutReadingProductImages() {
        when(media.findByProductIdAndVariantIdAndMediaTypeOrderBySortOrderAsc(product, variant, MediaType.IMAGE))
                .thenReturn(List.of(image("earlier.jpg", false), image("primary.jpg", true)));

        assertThat(lookup.resolve(product, variant)).isEqualTo("primary.jpg");
        verify(media).findByProductIdAndVariantIdAndMediaTypeOrderBySortOrderAsc(product, variant, MediaType.IMAGE);
        verifyNoMoreInteractions(media);
    }

    @Test
    void usesFirstProductImageInRepositoryOrderWhenVariantHasNoneAndProductHasNoPrimary() {
        when(media.findByProductIdAndVariantIdAndMediaTypeOrderBySortOrderAsc(product, variant, MediaType.IMAGE))
                .thenReturn(List.of());
        when(media.findByProductIdAndVariantIsNullAndMediaTypeOrderBySortOrderAsc(product, MediaType.IMAGE))
                .thenReturn(List.of(image("first.jpg", false), image("second.jpg", false)));

        assertThat(lookup.resolve(product, variant)).isEqualTo("first.jpg");
    }

    private static ProductMedia image(String url, boolean primary) {
        var image = new ProductMedia();
        image.setMediaUrl(url);
        image.setPrimary(primary);
        return image;
    }
}
