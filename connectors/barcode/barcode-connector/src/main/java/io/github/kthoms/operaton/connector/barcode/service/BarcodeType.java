/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.service;

import com.google.zxing.BarcodeFormat;
import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import java.util.Arrays;
import java.util.Locale;

/**
 * The barcode formats the connector generates and decodes. Decoding looks for these formats only, so the decoded
 * {@code format} is always one of them.
 */
public enum BarcodeType {
    /** QR Code (ISO/IEC 18004); error correction {@code L}, {@code M} (default), {@code Q} or {@code H}; GS1. */
    QR_CODE(BarcodeFormat.QR_CODE, false, true, 4),
    /** Data Matrix ECC 200 (ISO/IEC 16022); fixed error correction; GS1. */
    DATA_MATRIX(BarcodeFormat.DATA_MATRIX, false, true, 1),
    /** PDF417 (ISO/IEC 15438); error correction level {@code 0} to {@code 8} (default 2). */
    PDF_417(BarcodeFormat.PDF_417, false, false, 2),
    /** Aztec (ISO/IEC 24778); error correction in percent of the symbol, {@code 5} to {@code 95} (default 33). */
    AZTEC(BarcodeFormat.AZTEC, false, false, 1),
    /** Code 128 (ISO/IEC 15417), ASCII; GS1-128 with {@code gs1=true}. */
    CODE_128(BarcodeFormat.CODE_128, true, true, 10),
    /** Code 39 (ISO/IEC 16388), the plain alphabet: 0-9, A-Z, space and - . $ / + %. */
    CODE_39(BarcodeFormat.CODE_39, true, false, 10),
    /** EAN-13: 12 digits (the check digit is added) or 13 digits (the check digit is verified). */
    EAN_13(BarcodeFormat.EAN_13, true, false, 10),
    /** EAN-8: 7 digits (the check digit is added) or 8 digits (the check digit is verified). */
    EAN_8(BarcodeFormat.EAN_8, true, false, 10),
    /** UPC-A: 11 digits (the check digit is added) or 12 digits (the check digit is verified). */
    UPC_A(BarcodeFormat.UPC_A, true, false, 10);

    private final BarcodeFormat zxing;
    private final boolean linear;
    private final boolean gs1;
    private final int defaultMargin;

    BarcodeType(BarcodeFormat zxing, boolean linear, boolean gs1, int defaultMargin) {
        this.zxing = zxing;
        this.linear = linear;
        this.gs1 = gs1;
        this.defaultMargin = defaultMargin;
    }

    /** The ZXing format. */
    BarcodeFormat zxing() {
        return zxing;
    }

    /** Whether this is a one-dimensional (linear) barcode: its bars take the full height of the image. */
    public boolean linear() {
        return linear;
    }

    /** Whether the format carries GS1 element strings ({@code gs1=true}). */
    public boolean supportsGs1() {
        return gs1;
    }

    /**
     * The quiet zone around the barcode when the call names no {@code margin}, in modules: the minimum the format's
     * specification asks for (10 for the linear formats, 4 for QR Code, 2 for PDF417, 1 for Data Matrix and Aztec).
     */
    public int defaultMargin() {
        return defaultMargin;
    }

    /** The type of a ZXing format, or {@code null} for a format this connector does not use. */
    static BarcodeType of(BarcodeFormat format) {
        for (BarcodeType type : values()) {
            if (type.zxing == format) {
                return type;
            }
        }
        return null;
    }

    /**
     * The type of a name, case-insensitive; {@code QR}, {@code CODE128}, {@code EAN13}, {@code DATAMATRIX},
     * {@code PDF417} and the other names without the underscore are accepted too.
     *
     * @param what the parameter the name comes from, for the message
     * @throws BarcodeConnectorException for an unknown name
     */
    public static BarcodeType parse(String name, String what) {
        if (name == null || name.isBlank()) {
            throw new BarcodeConnectorException("'%s' must be one of %s".formatted(what, Arrays.toString(values())));
        }
        String normalized =
                name.trim().toUpperCase(Locale.ROOT).replace("-", "").replace("_", "");
        if (normalized.equals("QR")) {
            return QR_CODE;
        }
        for (BarcodeType type : values()) {
            if (type.name().replace("_", "").equals(normalized)) {
                return type;
            }
        }
        throw new BarcodeConnectorException(
                "'%s' must be one of %s, was '%s'".formatted(what, Arrays.toString(values()), name));
    }
}
