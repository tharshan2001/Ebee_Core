package com.ebee.importer.service;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A damaged or misnamed file is the uploader's mistake, not a server error. */
class TabularFileReaderUnreadableTest {

    private static ByteArrayInputStream bytes(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aFileThatIsNotReallyExcelIsRefused() {
        assertThatThrownBy(() -> TabularFileReader.read("stock.xlsx", bytes("name,quantity\nApple,1\n")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("could not be read");
    }

    @Test
    void aBrokenCsvIsRefused() {
        assertThatThrownBy(() -> TabularFileReader.read("stock.csv", bytes("name,quantity\n\"Apple,1\n")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("could not be read");
    }
}
