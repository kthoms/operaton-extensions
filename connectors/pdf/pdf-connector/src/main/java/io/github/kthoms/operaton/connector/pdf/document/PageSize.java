/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.document;

import java.util.Arrays;
import java.util.Locale;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

/** Page sizes of a generated document (portrait). */
public enum PageSize {
    A3(PDRectangle.A3),
    A4(PDRectangle.A4),
    A5(PDRectangle.A5),
    LETTER(PDRectangle.LETTER),
    LEGAL(PDRectangle.LEGAL);

    private final PDRectangle rectangle;

    PageSize(PDRectangle rectangle) {
        this.rectangle = rectangle;
    }

    /** The page box in PDF points (1/72 inch). */
    public PDRectangle rectangle() {
        return rectangle;
    }

    /**
     * Parses a page size name, case-insensitively.
     *
     * @throws PdfOperationException for an unknown name
     */
    public static PageSize parse(String name) {
        for (PageSize size : values()) {
            if (size.name().equals(name.trim().toUpperCase(Locale.ROOT))) {
                return size;
            }
        }
        throw new PdfOperationException("Unknown page size; known: %s".formatted(Arrays.toString(values())));
    }
}
