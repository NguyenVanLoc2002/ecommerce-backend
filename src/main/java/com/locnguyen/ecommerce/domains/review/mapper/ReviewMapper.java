package com.locnguyen.ecommerce.domains.review.mapper;

import com.locnguyen.ecommerce.domains.review.dto.ReviewResponse;
import com.locnguyen.ecommerce.domains.review.entity.Review;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface ReviewMapper {

    @Mapping(target = "customerId",   source = "customer.id")
    @Mapping(target = "customerName", expression = "java(review.getCustomer().getUser().getFirstName() + \" \" + review.getCustomer().getUser().getLastName())")
    @Mapping(target = "productId",    source = "product.id")
    @Mapping(target = "productSlug",  source = "product.slug")
    @Mapping(target = "productName",  source = "product.name")
    @Mapping(target = "brandName",    source = "product.brand.name")
    @Mapping(target = "productImageUrl", source = "orderItem.productImageUrl")
    @Mapping(target = "variantId",    source = "variant.id")
    @Mapping(target = "variantName",  source = "variant.variantName")
    @Mapping(target = "sku",          source = "variant.sku")
    @Mapping(target = "orderItemId",  source = "orderItem.id")
    @Mapping(target = "orderId",      source = "orderItem.order.id")
    @Mapping(target = "mediaCount", ignore = true)
    @Mapping(target = "mediaPreview", ignore = true)
    @Mapping(target = "media", ignore = true)
    ReviewResponse toResponse(Review review);
}
