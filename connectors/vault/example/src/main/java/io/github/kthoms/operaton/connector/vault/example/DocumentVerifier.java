/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault.example;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Stands in for the identity verification provider: checks the check digit of a passport or ID card
 * number as ICAO Doc 9303 defines it (nine characters, then the check digit). A real provider is
 * called here with the decrypted number; the number is never logged.
 */
@Component("documentVerifier")
public class DocumentVerifier {

    private static final Logger LOG = LoggerFactory.getLogger(DocumentVerifier.class);
    private static final int[] WEIGHTS = {7, 3, 1};

    /**
     * Checks a document number.
     *
     * @param documentNumber nine characters of {@code A-Z}, {@code 0-9} or {@code <}, then the check digit
     * @return whether the format and the check digit are right
     */
    public boolean verify(String documentNumber) {
        if (documentNumber == null) {
            throw new IllegalArgumentException("no document number to verify (the decrypt step sets it)");
        }
        boolean valid = documentNumber.matches("[A-Z0-9<]{9}[0-9]")
                && checkDigit(documentNumber.substring(0, 9)) == documentNumber.charAt(9) - '0';
        LOG.info("Document number verified: {} (length {})", valid ? "valid" : "invalid", documentNumber.length());
        return valid;
    }

    static int checkDigit(String characters) {
        int sum = 0;
        for (int i = 0; i < characters.length(); i++) {
            sum += value(characters.charAt(i)) * WEIGHTS[i % 3];
        }
        return sum % 10;
    }

    private static int value(char c) {
        if (c == '<') {
            return 0;
        }
        return Character.isDigit(c) ? c - '0' : c - 'A' + 10;
    }
}
