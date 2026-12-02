package com.ebee.export.dto;

import java.util.List;

/** A table to export: a file name stem, column headings and rows of cells (numbers, text, booleans, dates). */
public record TableFile(String name, List<String> headers, List<List<Object>> rows) {
}
