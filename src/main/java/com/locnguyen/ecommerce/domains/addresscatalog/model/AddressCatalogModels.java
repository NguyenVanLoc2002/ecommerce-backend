package com.locnguyen.ecommerce.domains.addresscatalog.model;

public final class AddressCatalogModels {
    private AddressCatalogModels() {}

    public record Province(String code, String name) {}

    public record Ward(String code, String name, String provinceCode) {}

    public record AddressUnits(String countryCode, String provinceCode, String provinceName,
                               String wardCode, String wardName) {}
}
