package com.ebee.common.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MinioServiceSlugTest {

    @Test
    void namesBecomeLowercaseHyphenatedSlugs() {
        assertEquals("ord-1001-photo", MinioService.slugify("ORD-1001_Photo"));
        assertEquals("ag-0007-nic", MinioService.slugify("AG-0007_NIC"));
        assertEquals("steel-kettle-1", MinioService.slugify("steel-kettle-1"));
        assertEquals("cafe-creme", MinioService.slugify("Café Crème"));
    }

    @Test
    void emptyNamesFallBackToFile() {
        assertEquals("file", MinioService.slugify("  "));
        assertEquals("file", MinioService.slugify(null));
    }
}
