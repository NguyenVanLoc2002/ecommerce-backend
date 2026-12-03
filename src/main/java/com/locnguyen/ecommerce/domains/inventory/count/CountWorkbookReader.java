package com.locnguyen.ecommerce.domains.inventory.count;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Error;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Input;
import com.locnguyen.ecommerce.domains.inventory.dto.InventoryExportRequest;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.ParserConfigurationException;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.model.SharedStrings;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFRelation;
import org.springframework.stereotype.Component;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

@Component
public class CountWorkbookReader {

    private static final int MAX_UPLOAD = 10 * 1024 * 1024;
    private static final long MAX_EXPANDED = 64L * 1024 * 1024;
    private static final int MAX_CELL = 32_767;

    public record Upload(UUID batchId, String hash, List<Input> rows) {
    }

    public Upload read(InputStream input) {
        Path temporary = null;
        try {
            temporary = Files.createTempFile("inventory-count-", ".xlsx");
            var digest = MessageDigest.getInstance("SHA-256");
            try (var hashed = new DigestInputStream(input, digest);
                 var output = Files.newOutputStream(temporary)) {
                byte[] buffer = new byte[8192];
                int total = 0;
                for (int n; (n = hashed.read(buffer)) != -1; ) {
                    total += n;
                    require(total <= MAX_UPLOAD, "XLSX exceeds 10 MiB");
                    output.write(buffer, 0, n);
                }
            }
            checkArchiveSize(temporary);
            return parse(temporary, HexFormat.of().formatHex(digest.digest()));
        } catch (IOException | OpenXML4JException | SAXException | IllegalArgumentException | IndexOutOfBoundsException ex) {
            throw invalid("Invalid XLSX workbook");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ex) {
                    throw new java.io.UncheckedIOException("Unable to remove inventory import temporary file", ex);
                }
            }
        }
    }

    private void checkArchiveSize(Path path) throws IOException {
        int entries = 0;
        long total = 0;
        byte[] buffer = new byte[8192];
        try (var zip = new ZipInputStream(Files.newInputStream(path))) {
            while (zip.getNextEntry() != null) {
                require(++entries <= 256, "XLSX contains too many parts");
                for (int n; (n = zip.read(buffer)) != -1; ) {
                    total += n;
                    require(total <= MAX_EXPANDED, "Expanded XLSX exceeds 64 MiB");
                }
            }
        }
        require(entries > 0, "Invalid XLSX archive");
    }

    private Upload parse(Path path, String hash) throws IOException, OpenXML4JException, SAXException {
        UUID batchId = null;
        List<Input> rows = null;
        try (var workbook = OPCPackage.open(path.toFile(), PackageAccess.READ)) {
            require(workbook.getPartsByContentType(XSSFRelation.WORKBOOK.getContentType()).size() == 1,
                    "Expected a standard XLSX workbook");
            var reader = new XSSFReader(workbook);
            reader.setUseReadOnlySharedStringsTable(true);
            var strings = reader.getSharedStringsTable();
            var styles = reader.getStylesTable();
            var sheets = (XSSFReader.SheetIterator) reader.getSheetsData();
            while (sheets.hasNext()) {
                try (var sheet = sheets.next()) {
                    switch (sheets.getSheetName()) {
                        case CountWorkbook.INSTRUCTIONS -> {
                            require(batchId == null, "Duplicate Instructions sheet");
                            var instructions = new Sheet(strings, styles, true);
                            readSheet(sheet, instructions);
                            batchId = instructions.batchId;
                            require(batchId != null, "Missing or invalid count_batch_code");
                        }
                        case CountWorkbook.INVENTORY -> {
                            require(rows == null, "Duplicate Inventory sheet");
                            var inventory = new Sheet(strings, styles, false);
                            readSheet(sheet, inventory);
                            rows = inventory.rows;
                            require(inventory.header && !rows.isEmpty(), "Inventory requires a header and at least one row");
                        }
                        default -> { }
                    }
                }
            }
        }
        require(batchId != null && rows != null, "Instructions and Inventory sheets are required");
        return new Upload(batchId, hash, List.copyOf(rows));
    }

    private void readSheet(InputStream input, Sheet handler) throws SAXException, IOException {
        try {
            var xml = XMLHelper.newXMLReader();
            xml.setContentHandler(handler);
            xml.parse(new InputSource(input));
        } catch (ParserConfigurationException ex) {
            throw new IllegalStateException("Cannot initialize secure XLSX parser", ex);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw invalid(message);
        }
    }

    private static AppException invalid(String message) {
        return new AppException(ErrorCode.VALIDATION_ERROR, message);
    }

    private record Cell(String type, String value, boolean date) {

        boolean isText() {
            return "text".equals(type);
        }

        boolean blank() {
            return value.isBlank() && ("n".equals(type) || isText());
        }
    }

    private static final class Sheet extends DefaultHandler {

        private final SharedStrings strings;
        private final StylesTable styles;
        private final boolean instructions;
        private final Cell[] cells = new Cell[CountWorkbook.HEADERS.size()];
        private final List<Input> rows = new ArrayList<>();
        private final StringBuilder value = new StringBuilder();
        private UUID batchId;
        private boolean header;
        private boolean reading;
        private boolean formula;
        private boolean date;
        private boolean extraData;
        private int rowNumber;
        private int column;
        private String type;

        private Sheet(SharedStrings strings, StylesTable styles, boolean instructions) {
            this.strings = strings;
            this.styles = styles;
            this.instructions = instructions;
        }

        @Override
        public void startElement(String uri, String name, String qName, Attributes attrs) {
            switch (name) {
                case "row" -> {
                    int next = Integer.parseInt(attrs.getValue("r"));
                    require(next > rowNumber && next <= 1_048_576, "Invalid XLSX row order");
                    rowNumber = next;
                    column = -1;
                    extraData = false;
                    Arrays.fill(cells, null);
                }
                case "c" -> {
                    String address = attrs.getValue("r");
                    require(address != null && rowNumber > 0, "Missing XLSX cell address");
                    var reference = new CellReference(address);
                    require(reference.getRow() + 1 == rowNumber && reference.getCol() > column, "Invalid XLSX cell order");
                    column = reference.getCol();
                    type = attrs.getValue("t") == null ? "n" : attrs.getValue("t");
                    formula = false;
                    date = false;
                    value.setLength(0);
                    String style = attrs.getValue("s");
                    if ("n".equals(type) && style != null && styles != null) {
                        var entry = styles.getStyleAt(Integer.parseInt(style));
                        date = DateUtil.isADateFormat(entry.getDataFormat(), entry.getDataFormatString());
                    }
                }
                case "f" -> formula = true;
                case "v" -> reading = true;
                case "t" -> reading = "inlineStr".equals(type);
                default -> { }
            }
        }

        @Override
        public void characters(char[] chars, int start, int length) {
            if (reading) {
                require(value.length() + length <= MAX_CELL, "XLSX cell exceeds the supported size");
                value.append(chars, start, length);
            }
        }

        @Override
        public void endElement(String uri, String name, String qName) {
            switch (name) {
                case "v", "t" -> reading = false;
                case "c" -> {
                    Cell cell = cell();
                    if (column < cells.length) {
                        cells[column] = cell;
                    } else if (!cell.blank()) {
                        extraData = true;
                    }
                }
                case "row" -> finishRow();
                default -> { }
            }
        }

        private Cell cell() {
            String raw = value.toString();
            if (formula) {
                return new Cell("formula", "", false);
            }
            return switch (type) {
                case "s" -> {
                    require(strings != null, "Missing XLSX shared strings");
                    yield new Cell("text", strings.getItemAt(Integer.parseInt(raw)).getString(), false);
                }
                case "inlineStr" -> new Cell("text", raw, false);
                default -> new Cell(type, raw, date);
            };
        }

        private void finishRow() {
            if (instructions) {
                if (rowNumber == 1) {
                    header = matches(0, "template_version") && matches(1, CountWorkbook.VERSION);
                    require(header, "Unsupported template_version (Instructions!B1)");
                }
                if (rowNumber == 2) {
                    require(header && matches(0, "count_batch_code"), "Missing count_batch_code (Instructions!A2)");
                    batchId = uuid(text(1, 36, true, new ArrayList<>()));
                }
                return;
            }
            if (rowNumber == 1) {
                header = !extraData;
                for (int i = 0; i < cells.length; i++) {
                    header &= matches(i, CountWorkbook.HEADERS.get(i));
                }
                require(header, "Inventory row 1 must match the workbook v1 headers");
                return;
            }
            if (!extraData && Arrays.stream(cells).allMatch(c -> c == null || c.blank())) {
                return;
            }
            require(rows.size() < InventoryExportRequest.MAX_ROWS, "Inventory allows at most 10,000 rows");
            var errors = new ArrayList<Error>();
            String warehouse = text(0, 50, true, errors);
            String sku = text(2, 100, true, errors);
            UUID inventory = readUuid(3, errors);
            UUID variant = readUuid(4, errors);
            UUID warehouseId = readUuid(5, errors);
            Long version = version(errors);
            Integer count = count(errors);
            String reason = text(11, 500, false, errors);
            if (extraData) {
                errors.add(new Error("row", "EXTRA_COLUMN"));
            }
            rows.add(new Input(rowNumber, warehouse, sku, inventory, variant, warehouseId, version,
                    count, reason, List.copyOf(errors)));
        }

        private boolean matches(int index, String expected) {
            return cells[index] != null && cells[index].isText() && expected.equals(cells[index].value());
        }

        private String text(int index, int limit, boolean required, List<Error> errors) {
            Cell cell = cells[index];
            if (cell == null || cell.blank()) {
                if (required) {
                    error(index, "REQUIRED", errors);
                }
                return null;
            }
            if (!cell.isText() || cell.value().length() > limit) {
                error(index, "INVALID_TEXT", errors);
                return null;
            }
            return cell.value();
        }

        private UUID readUuid(int index, List<Error> errors) {
            String value = text(index, 36, true, errors);
            UUID parsed = uuid(value);
            if (value != null && parsed == null) {
                error(index, "INVALID_UUID", errors);
            }
            return parsed;
        }

        private Long version(List<Error> errors) {
            String raw = text(9, 19, true, errors);
            if (raw == null) {
                return null;
            }
            try {
                if (raw.matches("[0-9]+")) {
                    return Long.parseLong(raw);
                }
            } catch (NumberFormatException ignored) {
                // Report the invalid stock version with the cell location.
            }
            error(9, "INVALID_VERSION", errors);
            return null;
        }

        private Integer count(List<Error> errors) {
            Cell cell = cells[10];
            if (cell == null || cell.blank()) {
                error(10, "REQUIRED", errors);
                return null;
            }
            if ("n".equals(cell.type()) && !cell.date() && cell.value().length() <= 32) {
                try {
                    var numeric = new BigDecimal(cell.value()).stripTrailingZeros();
                    if (numeric.signum() >= 0 && numeric.scale() <= 0
                            && numeric.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) <= 0) {
                        return numeric.intValueExact();
                    }
                } catch (NumberFormatException | ArithmeticException ignored) {
                    // Fall through to the row error.
                }
            }
            error(10, "INVALID_COUNT", errors);
            return null;
        }

        private void error(int index, String code, List<Error> errors) {
            errors.add(new Error(CountWorkbook.HEADERS.get(index), code));
        }

        private static UUID uuid(String value) {
            if (value != null && value.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) {
                return UUID.fromString(value);
            }
            return null;
        }
    }
}
