package com.locnguyen.ecommerce.domains.storedasset.service;

import com.locnguyen.ecommerce.domains.storedasset.model.AssetPurpose;
import java.io.EOFException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class PrivateFileFormat {
    record Metadata(Integer width, Integer height, Long durationMillis) {}
    private record Box(String type, long start, long end) {
        long length() { return end - start; }
    }

    private static final Set<String> MP4_BRANDS = Set.of("isom", "iso2", "iso4", "iso5", "iso6", "mp41", "mp42", "avc1", "M4V ");
    private static final int MAX_BOXES = 10_000;

    private PrivateFileFormat() {}

    static Metadata inspect(Path path, AssetPurpose purpose) throws IOException, InvalidFormat {
        try (var file = new RandomAccessFile(path.toFile(), "r")) {
            return purpose == AssetPurpose.REVIEW_VIDEO ? video(file) : pdf(file);
        } catch (EOFException e) {
            throw new InvalidFormat();
        }
    }

    private static Metadata pdf(RandomAccessFile file) throws IOException, InvalidFormat {
        if (file.length() < 16) throw new InvalidFormat();
        String header = ascii(file, 8);
        if (!header.matches("%PDF-(1\\.[0-7]|2\\.0)")) throw new InvalidFormat();
        int tailLength = (int) Math.min(file.length(), 4096);
        file.seek(file.length() - tailLength);
        String tail = ascii(file, tailLength).stripTrailing();
        int xref = tail.lastIndexOf("startxref");
        if (xref < 0 || !tail.substring(xref).matches("startxref\\s+[0-9]{1,10}\\s+%%EOF")) {
            throw new InvalidFormat();
        }
        long offset = Long.parseLong(tail.substring(xref + 9, tail.length() - 5).strip());
        if (offset < 8 || offset >= file.length()) throw new InvalidFormat();
        file.seek(offset);
        String crossReference = ascii(file, (int) Math.min(64, file.length() - offset));
        if (!crossReference.startsWith("xref") && !crossReference.matches("(?s)^[0-9]+\\s+[0-9]+\\s+obj\\b.*")) {
            throw new InvalidFormat();
        }
        return new Metadata(null, null, null);
    }

    private static Metadata video(RandomAccessFile file) throws IOException, InvalidFormat {
        var top = boxes(file, 0, file.length());
        if (top.isEmpty() || !top.get(0).type().equals("ftyp") || top.get(0).length() < 8
                || top.stream().noneMatch(box -> box.type().equals("mdat") && box.length() > 0)) {
            throw new InvalidFormat();
        }
        file.seek(top.get(0).start());
        if (!MP4_BRANDS.contains(ascii(file, 4))) throw new InvalidFormat();
        Box movie = top.stream().filter(box -> box.type().equals("moov")).findFirst().orElseThrow(InvalidFormat::new);
        var children = boxes(file, movie.start(), movie.end());
        Box header = children.stream().filter(box -> box.type().equals("mvhd")).findFirst().orElseThrow(InvalidFormat::new);
        long duration = duration(file, header);
        var tracks = children.stream().filter(box -> box.type().equals("trak")).toList();
        if (tracks.size() > 32) throw new InvalidFormat();
        for (Box track : tracks) {
            var trackChildren = boxes(file, track.start(), track.end());
            var media = trackChildren.stream().filter(box -> box.type().equals("mdia")).findFirst();
            if (media.isEmpty() || !videoHandler(file, media.get())) continue;
            Box geometry = trackChildren.stream().filter(box -> box.type().equals("tkhd")).findFirst()
                    .orElseThrow(InvalidFormat::new);
            if (geometry.length() < 84) throw new InvalidFormat();
            file.seek(geometry.end() - 8);
            int width = file.readInt() >>> 16;
            int height = file.readInt() >>> 16;
            if (width == 0 || height == 0) throw new InvalidFormat();
            return new Metadata(width, height, duration);
        }
        throw new InvalidFormat();
    }

    private static boolean videoHandler(RandomAccessFile file, Box media) throws IOException, InvalidFormat {
        for (Box box : boxes(file, media.start(), media.end())) {
            if (!box.type().equals("hdlr") || box.length() < 12) continue;
            file.seek(box.start() + 8);
            return ascii(file, 4).equals("vide");
        }
        return false;
    }

    private static long duration(RandomAccessFile file, Box header) throws IOException, InvalidFormat {
        if (header.length() < 20) throw new InvalidFormat();
        file.seek(header.start());
        int version = file.readUnsignedByte();
        if (version > 1 || (version == 1 && header.length() < 32)) throw new InvalidFormat();
        file.seek(header.start() + (version == 0 ? 12 : 20));
        long units = Integer.toUnsignedLong(file.readInt());
        long duration = version == 0 ? Integer.toUnsignedLong(file.readInt()) : file.readLong();
        if (units == 0 || duration <= 0 || duration > Long.MAX_VALUE / 1000) throw new InvalidFormat();
        return Math.max(1, duration * 1000 / units);
    }

    private static List<Box> boxes(RandomAccessFile file, long from, long end) throws IOException, InvalidFormat {
        var boxes = new ArrayList<Box>();
        for (long position = from; position < end; ) {
            if (end - position < 8 || boxes.size() == MAX_BOXES) throw new InvalidFormat();
            file.seek(position);
            long size = Integer.toUnsignedLong(file.readInt());
            String type = ascii(file, 4);
            int header = 8;
            if (size == 1) {
                size = file.readLong();
                header = 16;
            } else if (size == 0) {
                size = end - position;
            }
            if (size < header || size > end - position) throw new InvalidFormat();
            boxes.add(new Box(type, position + header, position + size));
            position += size;
        }
        return boxes;
    }

    private static String ascii(RandomAccessFile file, int length) throws IOException {
        byte[] data = new byte[length];
        file.readFully(data);
        return new String(data, StandardCharsets.US_ASCII);
    }

    static final class InvalidFormat extends Exception {}
}
