/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

/** The XML syntax of an invoice. */
public enum Syntax {
    /** UN/CEFACT Cross Industry Invoice: the syntax of ZUGFeRD, Factur-X and XRechnung CII. */
    CII,
    /** OASIS Universal Business Language 2.1 Invoice or CreditNote: XRechnung UBL, Peppol BIS Billing 3.0. */
    UBL
}
