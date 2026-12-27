package com.locnguyen.ecommerce.infrastructure.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import org.junit.jupiter.api.Test;

class ClamAvScannerTest {
    @Test
    void onlyTheExplicitCleanVerdictPermitsDelivery() throws IOException {
        assertThat(ClamAvScanner.verdict("stream: OK")).isEqualTo(MalwareScanner.Verdict.CLEAN);
        assertThat(ClamAvScanner.verdict("stream: Synthetic.Fixture FOUND")).isEqualTo(MalwareScanner.Verdict.INFECTED);
        for (String reply : new String[]{"stream: Heuristics.Encrypted.PDF FOUND",
                "stream: Heuristics.Limits.Exceeded.MaxFileSize FOUND", "INSTREAM size limit exceeded. ERROR"}) {
            assertThat(ClamAvScanner.verdict(reply)).isEqualTo(MalwareScanner.Verdict.UNSCANNABLE);
        }
        assertThatThrownBy(() -> ClamAvScanner.verdict("stream: transport ERROR")).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> ClamAvScanner.verdict("")).isInstanceOf(IOException.class);
    }

    @Test
    void catalogPresignStringDoesNotContainTheUrl() {
        var upload = new PresignedUpload("https://example.test/?X-Amz-Signature=hidden", java.time.Instant.EPOCH);
        assertThat(upload.toString()).doesNotContain("https:", "X-Amz-Signature", "hidden");
    }
}
