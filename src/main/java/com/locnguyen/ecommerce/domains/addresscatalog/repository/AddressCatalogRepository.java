package com.locnguyen.ecommerce.domains.addresscatalog.repository;

import com.locnguyen.ecommerce.domains.addresscatalog.model.AddressCatalogModels.*;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AddressCatalogRepository {
    private final JdbcClient jdbc;

    public List<Province> findActiveProvinces() {
        return jdbc.sql("SELECT code, name FROM address_provinces WHERE active = TRUE ORDER BY code")
                .query((row, index) -> new Province(row.getString("code"), row.getString("name")))
                .list();
    }

    public List<Ward> findActiveWards(String provinceCode) {
        return jdbc.sql("""
                SELECT ward.code, ward.name
                FROM address_provinces province
                LEFT JOIN address_wards ward ON ward.province_code = province.code AND ward.active = TRUE
                WHERE province.code = :province AND province.active = TRUE
                ORDER BY ward.code
                """)
                .param("province", provinceCode)
                .query((row, index) -> new Ward(row.getString("code"), row.getString("name"), provinceCode))
                .list();
    }

    public Optional<AddressUnits> findActiveWard(String provinceCode, String wardCode) {
        return jdbc.sql("""
                SELECT province.code AS province_code, province.name AS province_name,
                    ward.code AS ward_code, ward.name AS ward_name
                FROM address_wards ward JOIN address_provinces province ON province.code = ward.province_code
                WHERE ward.code = :ward AND province.code = :province
                  AND ward.active = TRUE AND province.active = TRUE
                """)
                .param("province", provinceCode)
                .param("ward", wardCode)
                .query((row, index) -> new AddressUnits("VN", row.getString("province_code"),
                        row.getString("province_name"), row.getString("ward_code"), row.getString("ward_name")))
                .optional();
    }

    public boolean hasActiveProvince(String provinceCode) {
        return jdbc.sql("SELECT code FROM address_provinces WHERE code=:code AND active=TRUE")
                .param("code", provinceCode).query(String.class).optional().isPresent();
    }
}
