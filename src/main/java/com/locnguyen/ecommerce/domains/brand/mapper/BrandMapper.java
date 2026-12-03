package com.locnguyen.ecommerce.domains.brand.mapper;

import com.locnguyen.ecommerce.domains.brand.dto.BrandResponse;
import com.locnguyen.ecommerce.domains.brand.dto.UpdateBrandRequest;
import com.locnguyen.ecommerce.domains.brand.entity.Brand;
import org.mapstruct.Mapper;
import org.mapstruct.Named;
import org.mapstruct.MappingTarget;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface BrandMapper {

    @Mapping(target = "logoStorageKey", source = "assetStorageKey")
    @Mapping(target = "writeVersion", ignore = true)
    BrandResponse toResponse(Brand brand);

    @Mapping(target = "logoStorageKey", source = "assetStorageKey")
    @Named("adminResponse")
    @Mapping(target = "writeVersion", source = "version")
    BrandResponse toAdminResponse(Brand brand);

    void updateEntity(UpdateBrandRequest request, @MappingTarget Brand brand);
}
