/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.operation;

import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceOperationException;
import java.util.Arrays;
import java.util.Locale;

/** The operations of the connector. */
public enum EInvoiceOperation {
    /** Read a ZUGFeRD / Factur-X PDF or an XRechnung (CII or UBL) XML into a map. */
    PARSE,
    /** Create an XRechnung or ZUGFeRD / Factur-X CII XML from invoice data. */
    CREATE_XML,
    /** Create a ZUGFeRD / Factur-X PDF/A-3 from invoice data. */
    CREATE_PDF,
    /** Check a document against the rules of EN 16931 and XRechnung. */
    VALIDATE;

    /**
     * @throws EInvoiceOperationException for an unknown operation
     */
    public static EInvoiceOperation parse(String text) {
        String name = text.trim().toUpperCase(Locale.ROOT);
        for (EInvoiceOperation operation : values()) {
            if (operation.name().equals(name)) {
                return operation;
            }
        }
        // no cause: the message of Enum.valueOf quotes the value, and a cause ends up in the stored stack trace
        throw new EInvoiceOperationException("Unknown operation '%s'; known: %s"
                .formatted(EInvoiceOperationException.name(text), Arrays.toString(values())));
    }
}
