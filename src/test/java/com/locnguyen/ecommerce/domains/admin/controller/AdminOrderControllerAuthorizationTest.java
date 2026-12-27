package com.locnguyen.ecommerce.domains.admin.controller;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class AdminOrderControllerAuthorizationTest {

    @Test
    void orderIdentityResponsesRequireOrderReadPermission() {
        var controller = AdminOrderController.class;
        assertThat(controller.getAnnotation(PreAuthorize.class).value()).isEqualTo("denyAll()");
        var reads = Arrays.stream(controller.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(GetMapping.class))
                .toList();

        assertThat(reads).hasSize(4).allSatisfy(method -> {
            var authorization = method.getAnnotation(PreAuthorize.class);
            assertThat(authorization).as("%s", method.getName()).isNotNull();
            assertThat(authorization.value()).isEqualTo("hasAuthority('permission:order.read')");
        });
    }
}
