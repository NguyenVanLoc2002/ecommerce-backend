package com.locnguyen.ecommerce.domains.storedasset.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.locnguyen.ecommerce.common.config.AppProperties;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.response.PrivateFileResponse;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetPurpose;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetScope;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class PrivateAssetFormatTest {
    @TempDir Path temporary;

    @Test
    void detectsActualVideoTrackAndRejectsSpoofedOrTruncatedMedia() throws Exception {
        var clip = temporary.resolve("video.mp4");
        try (var source = getClass().getResourceAsStream("/storage/private-review.mp4")) {
            Files.copy(source, clip);
        }
        assertThat(PrivateFileFormat.inspect(clip, AssetPurpose.REVIEW_VIDEO))
                .isEqualTo(new PrivateFileFormat.Metadata(32, 24, 1000L));
        assertThatThrownBy(() -> PrivateFileFormat.inspect(clip, AssetPurpose.RETURN_DOCUMENT))
                .isInstanceOf(PrivateFileFormat.InvalidFormat.class);
        var truncated = temporary.resolve("cut.mp4");
        Files.write(truncated, java.util.Arrays.copyOf(Files.readAllBytes(clip), 64));
        assertThatThrownBy(() -> PrivateFileFormat.inspect(truncated, AssetPurpose.REVIEW_VIDEO))
                .isInstanceOf(PrivateFileFormat.InvalidFormat.class);
    }

    @Test
    void bindsTicketToActorSubjectPurposeAssetAndExpiry() {
        var config = new AppProperties();
        config.getJwt().setSecret("isolated-signing-secret-for-test".repeat(2));
        var tickets = new AssetDownloadTickets(config);
        UUID actor = UUID.randomUUID(), subject = UUID.randomUUID(), asset = UUID.randomUUID();
        var scope = new AssetScope(actor, AssetPurpose.RETURN_DOCUMENT, subject, false);
        var issued = tickets.issue(scope, asset, "/content");
        assertThat(issued.toString()).doesNotContain("/content", "ticket=");
        var target = new com.locnguyen.ecommerce.domains.storedasset.dto.AssetUploadResponse.Target(
                "https://example.test/?X-Amz-Signature=hidden", issued.expiresAt(), 100, "video/mp4");
        assertThat(target.toString()).doesNotContain("https:", "X-Amz-Signature", "hidden");
        String url = issued.url();
        String token = url.substring("/content?ticket=".length());
        tickets.requireValid(scope, asset, token);
        assertThatThrownBy(() -> tickets.requireValid(scope, UUID.randomUUID(), token)).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> tickets.requireValid(scope, asset, token.replaceFirst("^[0-9]+", "1")))
                .isInstanceOf(AppException.class);
        var admin = new AssetScope(actor, AssetPurpose.RETURN_DOCUMENT, subject, true);
        assertThatThrownBy(() -> tickets.requireValid(admin, asset, token)).isInstanceOf(AppException.class);
    }

    @Test
    void rejectsMultipleOrEmptyRangesWithoutOpeningStorageAndSupportsSuffixes() throws Exception {
        for (String range : new String[]{"bytes=0-1,3-5", "bytes=10-", "bytes=-0"}) {
            var request = new MockHttpServletRequest("GET", "/content");
            request.addHeader("Range", range);
            var response = new MockHttpServletResponse();
            PrivateFileResponse.write(request, response, "clip.mp4", "video/mp4", 10, true,
                    ignored -> { throw new AssertionError("Storage must remain unopened"); });
            assertThat(response.getStatus()).isEqualTo(416);
            assertThat(response.getHeader("Content-Range")).isEqualTo("bytes */10");
        }
        var request = new MockHttpServletRequest("GET", "/content");
        request.addHeader("Range", "bytes=-2");
        var response = new MockHttpServletResponse();
        PrivateFileResponse.write(request, response, "clip.mp4", "video/mp4", 10, true, range -> {
            assertThat(range).isEqualTo("bytes=8-9");
            return new ByteArrayInputStream(new byte[]{8, 9});
        });
        assertThat(response.getStatus()).isEqualTo(206);
        assertThat(response.getHeader("Content-Range")).isEqualTo("bytes 8-9/10");
        assertThat(response.getContentAsByteArray()).containsExactly(8, 9);
    }
}
