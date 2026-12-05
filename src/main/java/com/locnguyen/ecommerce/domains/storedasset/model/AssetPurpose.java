package com.locnguyen.ecommerce.domains.storedasset.model;

public enum AssetPurpose {
    REVIEW_VIDEO("video/mp4", ".mp4", 100, AssetVisibility.REVIEW_MODERATED),
    RETURN_DOCUMENT("application/pdf", ".pdf", 20, AssetVisibility.PRIVATE);

    private final String contentType;
    private final String extension;
    private final long maxBytes;
    private final AssetVisibility visibility;

    AssetPurpose(String contentType, String extension, long maxMiB, AssetVisibility visibility) {
        this.contentType = contentType;
        this.extension = extension;
        this.maxBytes = maxMiB * 1024 * 1024;
        this.visibility = visibility;
    }

    public String contentType() { return contentType; }
    public String extension() { return extension; }
    public long maxBytes() { return maxBytes; }
    public AssetVisibility visibility() { return visibility; }
}
