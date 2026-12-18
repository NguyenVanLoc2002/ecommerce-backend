package com.locnguyen.ecommerce.domains.category.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.category.repository.CategoryRepository;
import com.locnguyen.ecommerce.domains.category.service.impl.CategoryHierarchy;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CategoryHierarchyTest {
    @Test
    void rejectsGrandchildEvenWhenIntermediateCategoryIsDeleted() {
        var repository = mock(CategoryRepository.class);
        var hierarchy = new CategoryHierarchy(repository);
        UUID root = UUID.randomUUID();
        UUID child = UUID.randomUUID();
        UUID grandchild = UUID.randomUUID();
        when(repository.lockHierarchy()).thenReturn(List.of(
                edge(root, null, 0), edge(child, root, 1), edge(grandchild, child, 0)));

        assertThatThrownBy(() -> hierarchy.validateParent(root, grandchild))
                .isInstanceOfSatisfying(AppException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
    }

    private CategoryRepository.HierarchyRow edge(UUID id, UUID parent, int deleted) {
        return new CategoryRepository.HierarchyRow() {
            public String getId() { return id.toString(); }
            public String getParentId() { return parent == null ? null : parent.toString(); }
            public Integer getDeleted() { return deleted; }
        };
    }
}
