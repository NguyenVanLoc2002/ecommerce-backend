package com.locnguyen.ecommerce.domains.review.controller;

import com.locnguyen.ecommerce.domains.review.dto.ReviewImageContent;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

final class ReviewImageHttpResponse {
    private ReviewImageHttpResponse() {}

    static ResponseEntity<byte[]> of(ReviewImageContent image) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.contentType()))
                .contentLength(image.bytes().length)
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .body(image.bytes());
    }
}
