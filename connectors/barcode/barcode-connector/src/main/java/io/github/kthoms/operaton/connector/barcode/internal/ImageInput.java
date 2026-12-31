/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.internal;

import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;
import java.io.IOException;
import java.io.InputStream;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** Reads the image input of the decoding: file variables, typed values, byte arrays and streams. */
public final class ImageInput {

    private ImageInput() {}

    /**
     * Reads one image, at most {@code limit} bytes.
     *
     * @param value a {@code byte[]}, an {@link InputStream} (what a file variable resolves to in an expression), or a
     *     typed value wrapping one of these (a file variable)
     * @param limit the largest accepted size in bytes, 1 to {@link BarcodeService.Settings#MAX_IMAGE_BYTES_LIMIT}
     * @throws BarcodeConnectorException for another type, a missing value or an image over the limit
     * @throws IllegalArgumentException for a limit outside that range
     */
    public static byte[] read(String name, Object value, long limit) {
        if (limit < 1 || limit > BarcodeService.Settings.MAX_IMAGE_BYTES_LIMIT) {
            throw new IllegalArgumentException(
                    "limit must be between 1 and " + BarcodeService.Settings.MAX_IMAGE_BYTES_LIMIT + ", got " + limit);
        }
        if (value == null) {
            throw new BarcodeConnectorException(
                    "Parameter '%s' is required: pass a file variable or a byte array".formatted(name));
        }
        if (value instanceof TypedValue typed) {
            return read(name, typed.getValue(), limit);
        }
        if (value instanceof byte[] bytes) {
            if (bytes.length > limit) {
                throw tooLarge(name, limit);
            }
            return bytes;
        }
        if (value instanceof InputStream in) {
            try (in) {
                byte[] bytes = in.readNBytes((int) (limit + 1));
                if (bytes.length > limit) {
                    throw tooLarge(name, limit);
                }
                return bytes;
            } catch (IOException e) {
                throw BarcodeConnectorException.libraryFailure("'%s' cannot be read".formatted(name), e);
            }
        }
        throw new BarcodeConnectorException("'%s' has the unsupported type %s: pass a file variable or a byte array"
                .formatted(name, value.getClass().getName()));
    }

    private static BarcodeConnectorException tooLarge(String name, long limit) {
        return new BarcodeConnectorException(
                "'%s' is larger than the limit of %d bytes (max-image-size)".formatted(name, limit));
    }
}
