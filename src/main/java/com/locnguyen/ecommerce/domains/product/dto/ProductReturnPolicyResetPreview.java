package com.locnguyen.ecommerce.domains.product.dto;
import com.locnguyen.ecommerce.domains.returns.enums.ReturnPolicy;
import java.util.List;
import java.util.UUID;

public record ProductReturnPolicyResetPreview(
    String writeVersion, String dependencyRevision, ReturnPolicy rawReturnPolicy,
    ReturnPolicy effectiveReturnPolicy, String returnPolicySource, List<UUID> returnPolicyCategoryIds,
    ReturnPolicy resetEffectiveReturnPolicy, String resetReturnPolicySource, List<UUID> resetReturnPolicyCategoryIds
) {}
