package com.locnguyen.ecommerce.domains.inventory.count;

import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Balance;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Report;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.stereotype.Component;

@Component
public class CountReportWriter {

    public byte[] write(Report report) {
        var workbook = new SXSSFWorkbook(100);
        try (workbook; var bytes = new ByteArrayOutputStream()) {
            workbook.setCompressTempFiles(true);
            var summary = workbook.createSheet("Summary");
            text(summary.createRow(0), 0, "batch_id");
            text(summary.getRow(0), 1, report.id().toString());
            text(summary.createRow(1), 0, "status");
            text(summary.getRow(1), 1, report.status().name());
            summary.setColumnWidth(0, 22 * 256);
            summary.setColumnWidth(1, 40 * 256);
            var sheet = workbook.createSheet("Result");
            sheet.createFreezePane(0, 1);
            String[] headers = {"source_row", "warehouse_code", "sku", "counted_on_hand",
                "reason", "before_on_hand", "before_reserved", "before_available",
                "after_on_hand", "after_reserved", "after_available", "delta", "column", "error"};
            Row header = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                header.createCell(i).setCellValue(headers[i]);
                sheet.setColumnWidth(i, 22 * 256);
            }

            int index = 1;
            for (var line : report.preview().rows()) {
                var input = line.source();
                var errors = line.errors();
                for (int i = 0; i < Math.max(1, errors.size()); i++) {
                    Row row = sheet.createRow(index++);
                    row.createCell(0).setCellValue(input.row());
                    text(row, 1, input.warehouseCode());
                    text(row, 2, input.sku());
                    number(row, 3, input.countedOnHand());
                    text(row, 4, input.reason());
                    balance(row, 5, line.before());
                    balance(row, 8, line.after());
                    number(row, 11, line.delta());
                    if (!errors.isEmpty()) {
                        text(row, 12, errors.get(i).column());
                        text(row, 13, errors.get(i).code());
                    }
                }
            }
            workbook.write(bytes);
            return bytes.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot generate inventory count report", ex);
        } finally {
            workbook.dispose();
        }
    }

    private void balance(Row row, int start, Balance balance) {
        if (balance != null) {
            number(row, start, balance.onHand());
            number(row, start + 1, balance.reserved());
            number(row, start + 2, balance.available());
        }
    }

    private void number(Row row, int column, Integer value) {
        if (value != null) {
            row.createCell(column).setCellValue(value);
        }
    }

    private void text(Row row, int column, String value) {
        if (value != null) {
            row.createCell(column).setCellValue(value);
        }
    }
}
