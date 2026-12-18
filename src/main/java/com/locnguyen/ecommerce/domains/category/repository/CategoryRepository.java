package com.locnguyen.ecommerce.domains.category.repository;

import com.locnguyen.ecommerce.domains.category.entity.Category;
import com.locnguyen.ecommerce.domains.category.enums.CategoryStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

import java.util.UUID;
@Repository
public interface CategoryRepository extends JpaRepository<Category, UUID>,
        JpaSpecificationExecutor<Category> {

    boolean existsBySlug(String slug);

    Optional<Category> findBySlug(String slug);

    Optional<Category> findByIdAndDeletedFalse(UUID id);

    List<Category> findByStatusOrderBySortOrderAsc(CategoryStatus status);

    List<Category> findByParentIdOrderBySortOrderAsc(UUID parentId);

    List<Category> findByIdInAndDeletedFalse(List<UUID> ids);

    // Read current edges under the same transaction that will change the tree.
    // Traversing deleted nodes still matters because their foreign keys remain.
    @Query(value = """
            SELECT id, parent_id AS parentId,
                   CASE WHEN is_deleted THEN 1 ELSE 0 END AS deleted
            FROM categories FORCE INDEX (PRIMARY)
            ORDER BY id FOR UPDATE
            """, nativeQuery = true)
    List<HierarchyRow> lockHierarchy();

    interface HierarchyRow {
        String getId();
        String getParentId();
        Integer getDeleted();
    }
}
