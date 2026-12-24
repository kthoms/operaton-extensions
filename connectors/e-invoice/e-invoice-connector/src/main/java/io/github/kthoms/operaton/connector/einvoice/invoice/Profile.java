/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import java.util.Locale;

/**
 * The profile (specification identifier, BT-24) of an invoice. {@link #MINIMUM} and {@link #BASIC_WL} carry no invoice
 * lines and are not EN 16931 conformant; {@link #BASIC}, {@link #EN16931}, {@link #EXTENDED} and {@link #XRECHNUNG}
 * are.
 */
public enum Profile {
    MINIMUM("urn:factur-x.eu:1p0:minimum"),
    BASIC_WL("urn:factur-x.eu:1p0:basicwl"),
    BASIC("urn:cen.eu:en16931:2017#compliant#urn:factur-x.eu:1p0:basic"),
    EN16931("urn:cen.eu:en16931:2017"),
    EXTENDED("urn:cen.eu:en16931:2017#conformant#urn:factur-x.eu:1p0:extended"),
    XRECHNUNG("urn:cen.eu:en16931:2017#compliant#urn:xeinkauf.de:kosit:xrechnung_3.0"),
    /** An identifier this connector does not know (for example Peppol BIS or ZUGFeRD 1.0). */
    UNKNOWN(null);

    private final String guidelineId;

    Profile(String guidelineId) {
        this.guidelineId = guidelineId;
    }

    /** The specification identifier written for this profile; {@code null} for {@link #UNKNOWN}. */
    public String guidelineId() {
        return guidelineId;
    }

    /** Whether the profile carries invoice lines and the full EN 16931 core model. */
    public boolean hasLines() {
        return this != MINIMUM && this != BASIC_WL;
    }

    /**
     * The profile named by a specification identifier.
     *
     * @param guidelineId BT-24 of a document; {@code null} gives {@link #UNKNOWN}
     */
    public static Profile of(String guidelineId) {
        if (guidelineId == null) {
            return UNKNOWN;
        }
        String id = guidelineId.strip().toLowerCase(Locale.ROOT);
        if (id.contains("xrechnung")) {
            return XRECHNUNG;
        }
        if (id.contains("factur-x.eu:1p0:minimum")) {
            return MINIMUM;
        }
        if (id.contains("factur-x.eu:1p0:basicwl")) {
            return BASIC_WL;
        }
        if (id.contains("factur-x.eu:1p0:basic")) {
            return BASIC;
        }
        if (id.contains("factur-x.eu:1p0:extended")) {
            return EXTENDED;
        }
        if (id.equals("urn:cen.eu:en16931:2017") || id.equals("urn:zugferd.de:2p0:en16931")) {
            return EN16931;
        }
        return UNKNOWN;
    }

    /**
     * The profile named by a parameter value: the enum name, case-insensitive, with {@code -} or a space for
     * {@code _}.
     *
     * @throws EInvoiceOperationException for a name that is not a creatable profile
     */
    public static Profile parse(String text) {
        String name = text.strip().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        if (name.equals("BASICWL")) {
            name = "BASIC_WL";
        }
        for (Profile profile : values()) {
            if (profile.name().equals(name) && profile != UNKNOWN) {
                return profile;
            }
        }
        throw new EInvoiceOperationException(
                "Unknown profile '%s'; known: MINIMUM, BASIC_WL, BASIC, EN16931, EXTENDED, XRECHNUNG"
                        .formatted(EInvoiceOperationException.name(text)));
    }
}
