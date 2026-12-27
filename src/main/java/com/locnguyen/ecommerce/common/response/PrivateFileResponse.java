package com.locnguyen.ecommerce.common.response;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Function;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;

public final class PrivateFileResponse {
    private PrivateFileResponse() {}

    public static void write(HttpServletRequest request, HttpServletResponse response, String filename,
                             String contentType, long length, boolean inline, Function<String, InputStream> open)
            throws IOException {
        String requested = request.getHeader(HttpHeaders.RANGE);
        String range = null;
        long size = length;
        String contentRange = null;
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader(HttpHeaders.ACCEPT_RANGES, "bytes");
        response.setHeader("X-Content-Type-Options", "nosniff");
        if (requested != null) {
            try {
                if (requested.length() > 120) throw new IllegalArgumentException();
                List<HttpRange> ranges = HttpRange.parseRanges(requested);
                if (ranges.size() != 1) throw new IllegalArgumentException();
                long start = ranges.get(0).getRangeStart(length);
                long end = ranges.get(0).getRangeEnd(length);
                if (start < 0 || start >= length || end < start) throw new IllegalArgumentException();
                range = "bytes=" + start + "-" + end;
                size = end - start + 1;
                contentRange = "bytes " + start + "-" + end + "/" + length;
            } catch (IllegalArgumentException e) {
                response.setStatus(HttpServletResponse.SC_REQUESTED_RANGE_NOT_SATISFIABLE);
                response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes */" + length);
                return;
            }
        }
        // Resolve provider failures before committing any success headers or file bytes.
        try (InputStream input = "HEAD".equals(request.getMethod()) ? InputStream.nullInputStream() : open.apply(range)) {
            if (contentRange != null) {
                response.setStatus(HttpServletResponse.SC_PARTIAL_CONTENT);
                response.setHeader(HttpHeaders.CONTENT_RANGE, contentRange);
            }
            response.setContentType(contentType);
            response.setContentLengthLong(size);
            var disposition = inline ? ContentDisposition.inline() : ContentDisposition.attachment();
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, disposition.filename(filename, StandardCharsets.UTF_8).build().toString());
            if (!"HEAD".equals(request.getMethod())) input.transferTo(response.getOutputStream());
        }
    }
}
