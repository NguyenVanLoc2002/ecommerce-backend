package com.locnguyen.ecommerce.domains.product.service;

import com.locnguyen.ecommerce.domains.category.entity.Category;
import com.locnguyen.ecommerce.domains.product.entity.Product;
import com.locnguyen.ecommerce.domains.returns.enums.ReturnPolicy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** Deterministic, admin-only view; does not change public policy resolution. */
public final class ProductPolicySnapshot {
    private ProductPolicySnapshot() {}

    public record Dependency(UUID id, Long version, ReturnPolicy policy) {}
    public record Resolution(ReturnPolicy effective, String source, List<UUID> categoryIds) {}

    public static List<Dependency> dependencies(Product product) {
        return product.getCategories().stream().filter(c -> !c.isDeleted())
                .map(c -> new Dependency(c.getId(), c.getVersion(), c.getReturnPolicy()))
                .sorted(Comparator.comparing(Dependency::id)).toList();
    }

    public static Resolution resolve(ReturnPolicy raw, List<Dependency> dependencies) {
        ReturnPolicy effective = ReturnPolicy.resolve(raw, dependencies.stream().map(Dependency::policy));
        List<UUID> contributors = dependencies.stream().filter(c -> c.policy() == effective)
                .map(Dependency::id).sorted().toList();
        boolean own = raw == effective;
        return new Resolution(effective, own ? (contributors.isEmpty() ? "PRODUCT" : "BOTH")
                : (contributors.isEmpty() ? "DEFAULT" : "CATEGORY"), contributors);
    }

    public static String revision(UUID productId, List<Dependency> dependencies) {
        String material = productId + "|" + dependencies.stream()
                .sorted(Comparator.comparing(Dependency::id))
                .map(c -> c.id() + ":" + c.version() + ":" + c.policy())
                .collect(Collectors.joining("|"));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(material.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
