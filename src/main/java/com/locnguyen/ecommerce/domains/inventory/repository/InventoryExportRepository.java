package com.locnguyen.ecommerce.domains.inventory.repository;

import com.locnguyen.ecommerce.domains.inventory.dto.InventoryFilter;
import com.locnguyen.ecommerce.domains.inventory.entity.Inventory;
import com.locnguyen.ecommerce.domains.inventory.export.InventoryExportRow;
import com.locnguyen.ecommerce.domains.inventory.specification.InventorySpecification;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class InventoryExportRepository {

    private final EntityManager entityManager;

    @Transactional(readOnly = true)
    public List<InventoryExportRow> findRows(InventoryFilter filter, Set<UUID> inventoryIds, int limit) {
        var builder = entityManager.getCriteriaBuilder();
        var query = builder.createQuery(InventoryExportRow.class);
        var inventory = query.from(Inventory.class);
        var eligible = InventorySpecification.withFilter(filter).toPredicate(inventory, query, builder);
        var variant = inventory.get("variant");
        var warehouse = inventory.get("warehouse");
        var id = inventory.get("id");

        if (!inventoryIds.isEmpty()) {
            eligible = builder.and(eligible, id.in(inventoryIds));
        }
        query.select(builder.construct(InventoryExportRow.class,
                        id, variant.get("id"), warehouse.get("id"), warehouse.get("code"),
                        warehouse.get("name"), variant.get("sku"), inventory.get("onHand"),
                        inventory.get("reserved"), inventory.get("version")))
                .where(eligible)
                .orderBy(builder.asc(id));

        return entityManager.createQuery(query).setMaxResults(limit).getResultList();
    }
}
