package com.locnguyen.ecommerce.domains.storedasset.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

final class ReviewPosterFrame {
    private static final int MAX_BYTES = 64 * 1024;

    private ReviewPosterFrame() {}

    static byte[] extract(Path source) throws IOException {
        Path output = Files.createTempFile("review-poster-", ".jpg");
        Process process = null;
        try {
            var decoder = new ProcessBuilder("ffmpeg", "-nostdin", "-loglevel", "error", "-y",
                    "-max_alloc", "67108864", "-filter_threads", "1", "-protocol_whitelist", "file",
                    "-f", "mov", "-enable_drefs", "0", "-max_pixels", "8294400", "-threads", "1",
                    "-i", source.toString(), "-map", "0:V:0", "-frames:v", "1", "-map_metadata", "-1",
                    "-vf", "scale=240:240:force_original_aspect_ratio=decrease:force_divisible_by=2",
                    "-c:v", "mjpeg", "-q:v", "4", "-threads", "1", "-fs", Integer.toString(MAX_BYTES),
                    "-f", "image2", "-update", "1", output.toString())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            decoder.environment().clear();
            process = decoder.start();
            if (!process.waitFor(15, TimeUnit.SECONDS) || process.exitValue() != 0
                    || Files.size(output) == 0 || Files.size(output) > MAX_BYTES) {
                throw new IOException("Unable to extract a review video frame");
            }
            return Files.readAllBytes(output);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Review video poster extraction interrupted", e);
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
            Files.deleteIfExists(output);
        }
    }
}
