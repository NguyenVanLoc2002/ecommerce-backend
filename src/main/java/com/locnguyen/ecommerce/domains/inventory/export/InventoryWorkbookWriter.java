package com.locnguyen.ecommerce.domains.inventory.export;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
public class InventoryWorkbookWriter {

    private static final int[] TEXT_COLUMNS = {0, 1, 2, 3, 4, 5, 9, 11};
    private static final String[] HEADERS = {
        "warehouse_code", "warehouse_name", "sku", "inventory_id", "variant_id", "warehouse_id",
        "on_hand", "reserved", "available", "stock_version", "counted_on_hand", "reason"
    };

    public byte[] write(UUID countBatchCode, List<InventoryExportRow> rows) {
        try (var workbook = new SXSSFWorkbook(100); var bytes = new ByteArrayOutputStream()) {
            workbook.setCompressTempFiles(true);
            var instructions = workbook.createSheet("Instructions");
            instructions.setColumnWidth(0, 27 * 256);
            instructions.setColumnWidth(1, 105 * 256);
            writeTextRow(instructions.createRow(0), "template_version", "1");
            writeTextRow(instructions.createRow(1), "count_batch_code", countBatchCode.toString());
            writeTextRow(instructions.createRow(2), "exported_at_utc", Instant.now().toString());
            writeTextRow(instructions.createRow(4), "Nhập số kiểm kê", "Điền counted_on_hand bằng số nguyên không âm, và ghi lý do trong reason.");
            writeTextRow(instructions.createRow(5), "Ô trống và số 0", "Ô trống là chưa kiểm kê. Nhập 0 nếu đã kiểm và không còn sản phẩm.");
            writeTextRow(instructions.createRow(6), "Đối chiếu theo kho", "Đối chiếu warehouse_code, SKU và ID. Cùng SKU có thể xuất hiện ở nhiều kho.");
            writeTextRow(instructions.createRow(7), "Dữ liệu hệ thống", "Giữ nguyên mã đợt, phiên bản mẫu, tiêu đề, ID, stock_version và các lượng tồn đã xuất.");

            var data = workbook.createSheet("Inventory");
            data.createFreezePane(0, 1);
            writeTextRow(data.createRow(0), HEADERS);
            var textStyle = workbook.createCellStyle();
            textStyle.setDataFormat(workbook.createDataFormat().getFormat("@"));
            for (int i = 0; i < HEADERS.length; i++) {
                data.setColumnWidth(i, (i == 1 || (i >= 3 && i <= 5) ? 38 : 22) * 256);
            }
            for (int i : TEXT_COLUMNS) {
                data.setDefaultColumnStyle(i, textStyle);
            }

            int rowIndex = 1;
            for (var item : rows) {
                var row = data.createRow(rowIndex++);
                writeTextRow(row, item.warehouseCode(), item.warehouseName(), item.sku(),
                        item.inventoryId().toString(), item.variantId().toString(), item.warehouseId().toString());
                row.createCell(6).setCellValue(item.onHand());
                row.createCell(7).setCellValue(item.reserved());
                row.createCell(8).setCellValue(item.available());
                row.createCell(9).setCellValue(Long.toString(item.stockVersion()));
                row.createCell(10).setBlank();
                row.createCell(11).setBlank();
                for (int column : TEXT_COLUMNS) {
                    row.getCell(column).setCellStyle(textStyle);
                }
            }

            workbook.write(bytes);
            return bytes.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException("Unable to create inventory workbook", ex);
        }
    }

    private static void writeTextRow(Row row, String... values) {
        for (int i = 0; i < values.length; i++) {
            row.createCell(i).setCellValue(values[i]);
        }
    }
}
