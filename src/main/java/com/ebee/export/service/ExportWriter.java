package com.ebee.export.service;

import com.ebee.export.dto.TableFile;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Writes a {@link TableFile} as CSV (UTF-8 with a byte-order mark so Excel reads it correctly) or as an Excel sheet. */
@Component
public class ExportWriter {

    public enum Format {
        CSV("text/csv; charset=UTF-8", "csv"),
        XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xlsx");

        public final String contentType;
        public final String extension;

        Format(String contentType, String extension) {
            this.contentType = contentType;
            this.extension = extension;
        }

        public static Format parse(String raw) {
            if (raw == null || raw.isBlank() || raw.equalsIgnoreCase("csv")) {
                return CSV;
            }
            if (raw.equalsIgnoreCase("xlsx") || raw.equalsIgnoreCase("excel")) {
                return XLSX;
            }
            throw new IllegalArgumentException("Format must be csv or xlsx");
        }
    }

    public byte[] write(TableFile table, Format format) {
        try {
            return format == Format.CSV ? csv(table) : xlsx(table);
        } catch (IOException e) {
            throw new IllegalStateException("Couldn't create the file: " + e.getMessage(), e);
        }
    }

    private byte[] csv(TableFile t) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        try (CSVPrinter printer = new CSVPrinter(new OutputStreamWriter(out, StandardCharsets.UTF_8), CSVFormat.DEFAULT)) {
            printer.printRecord(t.headers());
            for (List<Object> row : t.rows()) {
                printer.printRecord(row.stream().map(ExportWriter::csvText).toList());
            }
        }
        return out.toByteArray();
    }

    private byte[] xlsx(TableFile t) throws IOException {
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = book.createSheet("Export");
            CellStyle bold = book.createCellStyle();
            Font font = book.createFont();
            font.setBold(true);
            bold.setFont(font);
            Row head = sheet.createRow(0);
            for (int c = 0; c < t.headers().size(); c++) {
                Cell cell = head.createCell(c);
                cell.setCellValue(t.headers().get(c));
                cell.setCellStyle(bold);
            }
            int r = 1;
            for (List<Object> row : t.rows()) {
                Row xr = sheet.createRow(r++);
                for (int c = 0; c < row.size(); c++) {
                    Object v = row.get(c);
                    if (v == null) {
                        continue;
                    }
                    Cell cell = xr.createCell(c);
                    if (v instanceof BigDecimal || v instanceof Number) {
                        cell.setCellValue(((Number) v).doubleValue());
                    } else {
                        cell.setCellValue(text(v));
                    }
                }
            }
            sheet.createFreezePane(0, 1);
            for (int c = 0; c < t.headers().size(); c++) {
                sheet.setColumnWidth(c, Math.min(Math.max(t.headers().get(c).length() + 4, 12), 40) * 256);
            }
            book.write(out);
            return out.toByteArray();
        }
    }

    /**
     * A spreadsheet runs CSV text starting like this as a formula, so it gets a leading apostrophe.
     * Plain signed numbers such as +94771234567 are left alone. Excel cells are typed, so need nothing.
     */
    private static String csvText(Object v) {
        String text = text(v);
        boolean formula = !(v instanceof Number) && !text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0
                && !text.matches("[+-]?\\d+(\\.\\d+)?");
        return formula ? "'" + text : text;
    }

    /** Cell text: numbers without trailing zeros, booleans as Yes/No, empty for null. */
    static String text(Object v) {
        if (v == null) {
            return "";
        }
        if (v instanceof BigDecimal d) {
            return d.signum() == 0 ? "0" : d.stripTrailingZeros().toPlainString();
        }
        if (v instanceof Boolean b) {
            return b ? "Yes" : "No";
        }
        return v.toString();
    }
}
