package com.locnguyen.ecommerce.domains.category.service.impl;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.category.entity.Category;
import com.locnguyen.ecommerce.domains.category.repository.CategoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class CategoryHierarchy {
    private final CategoryRepository categories;

    @Transactional(propagation = Propagation.MANDATORY)
    public Category validateParent(UUID categoryId, UUID parentId) {
        if (parentId.equals(categoryId)) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Category cannot be its own parent");
        }

        Map<String, CategoryRepository.HierarchyRow> rows = new HashMap<>();
        try {
            for (var row : categories.lockHierarchy()) {
                rows.put(row.getId(), row);
            }
        } catch (PessimisticLockingFailureException ex) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        }

        String parentKey = parentId.toString();
        var parent = rows.get(parentKey);
        if (parent == null || parent.getDeleted() != 0) {
            throw new AppException(ErrorCode.CATEGORY_NOT_FOUND);
        }

        Set<String> visited = new HashSet<>();
        for (var row = parent; row != null; row = rows.get(row.getParentId())) {
            if (!visited.add(row.getId()) || row.getId().equals(String.valueOf(categoryId))) {
                throw new AppException(ErrorCode.BAD_REQUEST, "Category parent would create a cycle");
            }
        }
        return categories.getReferenceById(parentId);
    }
}
