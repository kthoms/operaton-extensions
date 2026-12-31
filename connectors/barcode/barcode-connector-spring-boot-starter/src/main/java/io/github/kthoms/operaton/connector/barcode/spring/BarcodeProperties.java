/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.spring;

import io.github.kthoms.operaton.connector.barcode.BarcodePlugin;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** Properties under {@code operaton.extensions.connector.barcode}. */
@ConfigurationProperties("operaton.extensions.connector.barcode")
public class BarcodeProperties {

    /** Whether the barcode connector is configured. */
    private boolean enabled = true;

    /** The image format of an encoding that names none: PNG or SVG. */
    private String defaultImageFormat = BarcodeService.Settings.DEFAULT_IMAGE_FORMAT.name();

    /** The width in pixels of an encoding that names none; at most max-image-width. */
    private int defaultWidth = BarcodeService.Settings.DEFAULT_SIZE;

    /** The height in pixels of an encoding that names none; at most max-image-height. */
    private int defaultHeight = BarcodeService.Settings.DEFAULT_SIZE;

    /** The widest image an encoding generates, in pixels, 1 to 10000. */
    private int maxImageWidth = BarcodeService.Settings.DEFAULT_MAX_IMAGE_DIMENSION;

    /** The highest image an encoding generates, in pixels, 1 to 10000. */
    private int maxImageHeight = BarcodeService.Settings.DEFAULT_MAX_IMAGE_DIMENSION;

    /** The largest image accepted for decoding. */
    private DataSize maxImageSize = DataSize.ofBytes(BarcodeService.Settings.DEFAULT_MAX_IMAGE_BYTES);

    /**
     * The most pixels (width × height, as the image's header declares them) of an image accepted for decoding, 1 to
     * 100 million; checked before the pixels are decoded.
     */
    private long maxImagePixels = BarcodeService.Settings.DEFAULT_MAX_IMAGE_PIXELS;

    /** The longest an encoding or decoding may take, waiting for a slot included. */
    private Duration operationTimeout = Duration.ofMillis(BarcodeService.Settings.DEFAULT_OPERATION_TIMEOUT_MILLIS);

    /** The largest number of encodings and decodings that run at the same time, 1 to 1000. */
    private int maxConcurrentOperations = BarcodeService.Settings.DEFAULT_MAX_CONCURRENT_OPERATIONS;

    /**
     * The longest text stored as a string variable, 1 to 4000; a longer decoded text is stored as a JSON object value.
     * Default 2000, the width of ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000.
     */
    private int stringVariableLimit = BarcodePlugin.DEFAULT_STRING_VARIABLE_LIMIT;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDefaultImageFormat() {
        return defaultImageFormat;
    }

    public void setDefaultImageFormat(String defaultImageFormat) {
        this.defaultImageFormat = defaultImageFormat;
    }

    public int getDefaultWidth() {
        return defaultWidth;
    }

    public void setDefaultWidth(int defaultWidth) {
        this.defaultWidth = defaultWidth;
    }

    public int getDefaultHeight() {
        return defaultHeight;
    }

    public void setDefaultHeight(int defaultHeight) {
        this.defaultHeight = defaultHeight;
    }

    public int getMaxImageWidth() {
        return maxImageWidth;
    }

    public void setMaxImageWidth(int maxImageWidth) {
        this.maxImageWidth = maxImageWidth;
    }

    public int getMaxImageHeight() {
        return maxImageHeight;
    }

    public void setMaxImageHeight(int maxImageHeight) {
        this.maxImageHeight = maxImageHeight;
    }

    public DataSize getMaxImageSize() {
        return maxImageSize;
    }

    public void setMaxImageSize(DataSize maxImageSize) {
        this.maxImageSize = maxImageSize;
    }

    public long getMaxImagePixels() {
        return maxImagePixels;
    }

    public void setMaxImagePixels(long maxImagePixels) {
        this.maxImagePixels = maxImagePixels;
    }

    public Duration getOperationTimeout() {
        return operationTimeout;
    }

    public void setOperationTimeout(Duration operationTimeout) {
        this.operationTimeout = operationTimeout;
    }

    public int getMaxConcurrentOperations() {
        return maxConcurrentOperations;
    }

    public void setMaxConcurrentOperations(int maxConcurrentOperations) {
        this.maxConcurrentOperations = maxConcurrentOperations;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }
}
