package com.locnguyen.ecommerce.domains.review.service.impl;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

final class ReviewImageProcessor {
    static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int MAX_DIMENSION = 4096;
    private static final int MAX_PIXELS = 12_000_000;
    private static final int THUMBNAIL_EDGE = 240;
    private static final Map<String, String> TYPES = Map.of(
            "jpeg", "image/jpeg", "png", "image/png", "webp", "image/webp");

    private ReviewImageProcessor() {}

    static ProcessedImage process(InputStream stream, String declaredType, long size) {
        if (size < 1 || size > MAX_BYTES || declaredType == null || !TYPES.containsValue(declaredType)) {
            throw invalidImage();
        }
        try (var input = new MemoryCacheImageInputStream(stream)) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw invalidImage();
            }
            var reader = readers.next();
            try {
                reader.setInput(input, false, true);
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (!declaredType.equals(TYPES.get(format)) || width < 1 || height < 1
                        || width > MAX_DIMENSION || height > MAX_DIMENSION || (long) width * height > MAX_PIXELS
                        || reader.getNumImages(true) != 1) {
                    throw invalidImage();
                }
                BufferedImage original = reader.read(0);
                // Re-encode pixels so the serving object contains no client metadata or appended content.
                boolean alpha = original.getColorModel().hasAlpha();
                String outputFormat = alpha || format.equals("png") ? "png" : "jpeg";
                byte[] image = encode(scale(original, width, height, alpha), outputFormat);
                double ratio = Math.min(1, (double) THUMBNAIL_EDGE / Math.max(width, height));
                byte[] thumbnail = encode(scale(original, Math.max(1, (int) Math.round(width * ratio)),
                        Math.max(1, (int) Math.round(height * ratio)), alpha), "png");
                return new ProcessedImage(TYPES.get(outputFormat), width, height, image, thumbnail);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException exception) {
            throw invalidImage();
        }
    }

    private static BufferedImage scale(BufferedImage source, int width, int height, boolean alpha) {
        var result = new BufferedImage(width, height, alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = result.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return result;
    }

    private static byte[] encode(BufferedImage image, String format) throws IOException {
        var buffer = new ByteArrayOutputStream();
        if (!ImageIO.write(image, format, buffer) || buffer.size() > MAX_BYTES) {
            throw invalidImage();
        }
        return buffer.toByteArray();
    }

    private static AppException invalidImage() {
        return new AppException(ErrorCode.STORAGE_METADATA_MISMATCH,
                "Expected a supported still image within the review image size and dimension limits");
    }

    record ProcessedImage(String contentType, int width, int height, byte[] image, byte[] thumbnail) {}
}
