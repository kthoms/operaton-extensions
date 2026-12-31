/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.service;

import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import java.util.Arrays;
import java.util.Locale;

/** The image formats a barcode is generated in. */
public enum ImageFormat {
    /** A black and white PNG image (1 bit per pixel) of exactly the requested size. */
    PNG("image/png", "png"),
    /**
     * An SVG image whose {@code width} and {@code height} are the requested size; the barcode is drawn with one
     * rectangle per run of modules, so it scales without loss.
     */
    SVG("image/svg+xml", "svg");

    private final String mediaType;
    private final String extension;

    ImageFormat(String mediaType, String extension) {
        this.mediaType = mediaType;
        this.extension = extension;
    }

    /** The media type of the image, for example {@code image/png}. */
    public String mediaType() {
        return mediaType;
    }

    /** The file name extension without the dot, for example {@code png}. */
    public String extension() {
        return extension;
    }

    /**
     * The format of a name, case-insensitive.
     *
     * @param what the parameter or property the name comes from, for the message
     * @throws BarcodeConnectorException for an unknown name
     */
    public static ImageFormat parse(String name, String what) {
        if (name == null) {
            throw new BarcodeConnectorException("'%s' must be one of %s".formatted(what, Arrays.toString(values())));
        }
        try {
            return valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BarcodeConnectorException(
                    "'%s' must be one of %s, was '%s'".formatted(what, Arrays.toString(values()), name), e);
        }
    }
}
