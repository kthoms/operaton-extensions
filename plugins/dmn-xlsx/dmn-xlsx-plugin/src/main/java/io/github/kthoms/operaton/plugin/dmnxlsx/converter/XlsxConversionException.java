/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.dmnxlsx.converter;

/** The workbook cannot be converted; the message names the sheet and cell at fault. */
public class XlsxConversionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public XlsxConversionException(String message) {
        super(message);
    }

    public XlsxConversionException(String message, Throwable cause) {
        super(message, cause);
    }
}
