package com.locnguyen.ecommerce.domains.storedasset.model;

import java.util.UUID;

public record AssetScope(UUID actorId, AssetPurpose purpose, UUID subjectId, boolean administrator) {
}
