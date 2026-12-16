/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

import com.hierynomus.mssmb2.SMB2Dialect;
import java.util.ArrayList;
import java.util.List;

/** The SMB dialects a connection may negotiate: the configured minimum and every newer one. */
final class SmbDialects {

    private static final List<SMB2Dialect> ORDER = List.of(
            SMB2Dialect.SMB_2_0_2,
            SMB2Dialect.SMB_2_1,
            SMB2Dialect.SMB_3_0,
            SMB2Dialect.SMB_3_0_2,
            SMB2Dialect.SMB_3_1_1);

    private SmbDialects() {}

    /** The configured minimum dialect, parsed. */
    record Minimum(SMB2Dialect dialect) {

        /** The dialects the client offers: the minimum and every newer one, newest first. */
        List<SMB2Dialect> offered() {
            List<SMB2Dialect> offered = new ArrayList<>();
            for (int i = ORDER.size() - 1; i >= ORDER.indexOf(dialect); i--) {
                offered.add(ORDER.get(i));
            }
            return offered;
        }

        boolean supportsEncryption() {
            return dialect.isSmb3x();
        }
    }

    /**
     * Parses {@code 3.0}, {@code 3.0.2}, {@code 3.1.1}, {@code 2.1} or {@code 2.0.2}.
     *
     * @throws SmbConnectorException for any other text and for an SMB 2 dialect without {@code allowSmb2}
     */
    static Minimum parse(String where, String text, boolean allowSmb2) {
        if (text == null) {
            throw new SmbConnectorException(where + "min-dialect must not be empty; use 3.0, 3.0.2 or 3.1.1");
        }
        SMB2Dialect dialect = switch (text) {
            case "3.1.1" -> SMB2Dialect.SMB_3_1_1;
            case "3.0.2" -> SMB2Dialect.SMB_3_0_2;
            case "3.0" -> SMB2Dialect.SMB_3_0;
            case "2.1" -> SMB2Dialect.SMB_2_1;
            case "2.0.2" -> SMB2Dialect.SMB_2_0_2;
            default ->
                throw new SmbConnectorException(
                        where + "min-dialect must be one of 3.0, 3.0.2, 3.1.1 (or 2.1, 2.0.2 with allow-smb2), was '"
                                + text + "'");
        };
        if (!dialect.isSmb3x() && !allowSmb2) {
            throw new SmbConnectorException(where + "min-dialect " + text
                    + " is SMB 2, which has no encryption and weaker signing; set allow-smb2=true to accept that, "
                    + "or use 3.0 or newer");
        }
        return new Minimum(dialect);
    }
}
