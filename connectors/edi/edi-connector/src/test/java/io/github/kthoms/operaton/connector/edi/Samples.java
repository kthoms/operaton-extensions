/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Interchanges written for the tests: fictitious parties, fictitious GLNs and article numbers. */
public final class Samples {

    private Samples() {}

    /** An EDIFACT ORDERS D.96A, one message: a buyer, a supplier and two order lines. */
    public static final String ORDERS = "UNA:+.? '"
            + "UNB+UNOC:3+4012345000009:14+4098765000008:14+261224:0830+IC-1001'"
            + "UNH+1+ORDERS:D:96A:UN'"
            + "BGM+220+PO-1001+9'"
            + "DTM+137:20261224:102'"
            + "NAD+BY+4012345000009::9'"
            + "NAD+SU+4098765000008::9'"
            + "LIN+1++4000000000011:EN'"
            + "QTY+21:10'"
            + "LIN+2++4000000000028:EN'"
            + "QTY+21:5.5'"
            + "UNS+S'"
            + "CNT+2:2'"
            + "UNT+12+1'"
            + "UNZ+1+IC-1001'";

    /** An ANSI X12 850 purchase order in version 004010, one transaction. */
    public static final String PURCHASE_ORDER =
            "ISA*00*          *00*          *14*4012345000009  *14*4098765000008  *261224*0830*U*00401*000000905*0*T*>~"
                    + "GS*PO*4012345000009*4098765000008*20261224*0830*905*X*004010~"
                    + "ST*850*0001~"
                    + "BEG*00*SA*PO-1001**20261224~"
                    + "REF*ZZ*A>B~"
                    + "PO1*1*10*EA*12.50**UP*4000000000011~"
                    + "SE*5*0001~"
                    + "GE*1*905~"
                    + "IEA*1*000000905~";

    /** The reduced ORDERS schema in the StAEDI format. */
    public static byte[] ordersSchema() {
        return resource("/edi/orders-schema.xml");
    }

    public static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] resource(String path) {
        try (InputStream in = Samples.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing test resource " + path);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
