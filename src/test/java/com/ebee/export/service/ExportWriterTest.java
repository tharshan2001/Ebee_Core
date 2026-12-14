package com.ebee.export.service;

import com.ebee.export.dto.TableFile;
import com.ebee.export.service.ExportWriter.Format;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExportWriterTest {

    private final ExportWriter writer = new ExportWriter();
    private final TableFile table = new TableFile("demo", List.of("Name", "Qty", "Active", "Note"),
            List.of(Arrays.asList("Rice, 1 kg", new BigDecimal("2.500"), true, null),
                    Arrays.asList("Oil \"pure\"", new BigDecimal("0.000"), false, "line\nbreak")));

    @Test
    void csv_hasABom_quotesAwkwardText_andTidiesNumbers() throws Exception {
        byte[] bytes = writer.write(table, Format.CSV);

        assertThat(Arrays.copyOf(bytes, 3)).containsExactly((byte) 0xEF, (byte) 0xBB, (byte) 0xBF);
        try (CSVParser p = CSVParser.parse(new InputStreamReader(new ByteArrayInputStream(bytes, 3, bytes.length - 3), StandardCharsets.UTF_8),
                CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build())) {
            List<CSVRecord> rows = p.getRecords();
            assertThat(p.getHeaderNames()).containsExactly("Name", "Qty", "Active", "Note");
            assertThat(rows.get(0).toList()).containsExactly("Rice, 1 kg", "2.5", "Yes", "");
            assertThat(rows.get(1).toList()).containsExactly("Oil \"pure\"", "0", "No", "line\nbreak");
        }
    }

    @Test
    void xlsx_keepsNumbersAsNumbers_withABoldHeader() throws Exception {
        byte[] bytes = writer.write(table, Format.XLSX);

        try (Workbook book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet s = book.getSheetAt(0);
            assertThat(s.getRow(0).getCell(0).getStringCellValue()).isEqualTo("Name");
            assertThat(book.getFontAt(s.getRow(0).getCell(0).getCellStyle().getFontIndex()).getBold()).isTrue();
            assertThat(s.getRow(1).getCell(0).getStringCellValue()).isEqualTo("Rice, 1 kg");
            assertThat(s.getRow(1).getCell(1).getNumericCellValue()).isEqualTo(2.5);
            assertThat(s.getRow(1).getCell(2).getStringCellValue()).isEqualTo("Yes");
            assertThat(s.getRow(1).getCell(3)).isNull();
        }
    }

    @Test
    void csv_textThatASpreadsheetWouldRunIsQuoted() throws Exception {
        TableFile typed = new TableFile("demo", List.of("A", "B", "C", "D", "E"),
                List.of(Arrays.asList("=HYPERLINK(\"x\")", "@SUM(A1)", "+94771234567", "-2+3", new BigDecimal("-5"))));
        byte[] bytes = writer.write(typed, Format.CSV);

        try (CSVParser p = CSVParser.parse(new InputStreamReader(new ByteArrayInputStream(bytes, 3, bytes.length - 3), StandardCharsets.UTF_8),
                CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build())) {
            assertThat(p.getRecords().get(0).toList())
                    .containsExactly("'=HYPERLINK(\"x\")", "'@SUM(A1)", "+94771234567", "'-2+3", "-5");
        }
    }

    @Test
    void formatNames() {
        assertThat(Format.parse(null)).isEqualTo(Format.CSV);
        assertThat(Format.parse("XLSX")).isEqualTo(Format.XLSX);
        assertThat(Format.parse("excel")).isEqualTo(Format.XLSX);
        assertThatThrownBy(() -> Format.parse("pdf")).isInstanceOf(IllegalArgumentException.class);
    }
}
