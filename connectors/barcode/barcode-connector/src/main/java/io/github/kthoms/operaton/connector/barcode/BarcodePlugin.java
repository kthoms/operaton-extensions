/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode;

import io.github.kthoms.operaton.connector.barcode.connector.BarcodeConnector;
import io.github.kthoms.operaton.connector.barcode.delegate.BarcodeDecodeDelegate;
import io.github.kthoms.operaton.connector.barcode.delegate.BarcodeEncodeDelegate;
import io.github.kthoms.operaton.connector.barcode.internal.ConnectorWiring;
import io.github.kthoms.operaton.connector.barcode.internal.LongText;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;
import io.github.kthoms.operaton.connector.barcode.service.ImageFormat;
import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the barcode integration of one engine: the defaults and limits, the
 * {@code barcode-encode} and {@code barcode-decode} connectors and the {@link BarcodeEncodeDelegate} and
 * {@link BarcodeDecodeDelegate}.
 *
 * <pre>{@code
 * BarcodePlugin barcode = new BarcodePlugin();
 * barcode.setMaxImagePixels(20_000_000);
 * configuration.getProcessEnginePlugins().add(barcode);   // after ConnectProcessEnginePlugin
 * }</pre>
 *
 * <p>The delegates are registered as the expression beans {@value #ENCODE_DELEGATE_BEAN} and
 * {@value #DECODE_DELEGATE_BEAN} on engines that resolve beans from {@code ProcessEngineConfigurationImpl#getBeans()};
 * Spring applications get the same beans from the starter. The Operaton Connect SPI keeps connectors in a JVM-wide
 * registry, so the connectors use the service of the <em>last</em> plugin that was started in the JVM; use one plugin
 * per JVM. Properties are plain setters for XML configuration (text and primitive types). The configuration is
 * validated when the service is first requested, which {@code preInit} does: an invalid value stops the engine from
 * starting. The configuration is frozen from then on: a setter called after the service was created throws an
 * {@link IllegalStateException}. The service owns worker threads: {@link #close()} stops them (the Spring Boot starter
 * calls it when the context closes; a plain engine may call it after the engine is closed, and the threads are daemon
 * threads that end 30 seconds after their last operation in any case). Thread-safe after configuration.
 */
public class BarcodePlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the encoding delegate bean for {@code operaton:delegateExpression}. */
    public static final String ENCODE_DELEGATE_BEAN = "barcodeEncode";

    /** Name of the decoding delegate bean for {@code operaton:delegateExpression}. */
    public static final String DECODE_DELEGATE_BEAN = "barcodeDecode";

    /** Default {@code stringVariableLimit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private static final Logger LOG = LoggerFactory.getLogger(BarcodePlugin.class);

    private String defaultImageFormat = BarcodeService.Settings.DEFAULT_IMAGE_FORMAT.name();
    private int defaultWidth = BarcodeService.Settings.DEFAULT_SIZE;
    private int defaultHeight = BarcodeService.Settings.DEFAULT_SIZE;
    private int maxImageWidth = BarcodeService.Settings.DEFAULT_MAX_IMAGE_DIMENSION;
    private int maxImageHeight = BarcodeService.Settings.DEFAULT_MAX_IMAGE_DIMENSION;
    private long maxImageBytes = BarcodeService.Settings.DEFAULT_MAX_IMAGE_BYTES;
    private long maxImagePixels = BarcodeService.Settings.DEFAULT_MAX_IMAGE_PIXELS;
    private long operationTimeoutMillis = BarcodeService.Settings.DEFAULT_OPERATION_TIMEOUT_MILLIS;
    private int maxConcurrentOperations = BarcodeService.Settings.DEFAULT_MAX_CONCURRENT_OPERATIONS;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;
    private boolean registerDelegateBeans = true;

    private BarcodeService service;
    private BarcodeEncodeDelegate encodeDelegate;
    private BarcodeDecodeDelegate decodeDelegate;
    private boolean wired;

    /** The image format of an encoding that names none: {@code PNG} (default) or {@code SVG}. */
    public synchronized void setDefaultImageFormat(String defaultImageFormat) {
        checkNotFrozen();
        this.defaultImageFormat = defaultImageFormat;
    }

    /** The width in pixels of an encoding that names none; default 300, at most {@code maxImageWidth}. */
    public synchronized void setDefaultWidth(int defaultWidth) {
        checkNotFrozen();
        this.defaultWidth = defaultWidth;
    }

    /** The height in pixels of an encoding that names none; default 300, at most {@code maxImageHeight}. */
    public synchronized void setDefaultHeight(int defaultHeight) {
        checkNotFrozen();
        this.defaultHeight = defaultHeight;
    }

    /** The widest image an encoding generates, in pixels; default 4096, at most 10000. */
    public synchronized void setMaxImageWidth(int maxImageWidth) {
        checkNotFrozen();
        this.maxImageWidth = maxImageWidth;
    }

    /** The highest image an encoding generates, in pixels; default 4096, at most 10000. */
    public synchronized void setMaxImageHeight(int maxImageHeight) {
        checkNotFrozen();
        this.maxImageHeight = maxImageHeight;
    }

    /** The largest image accepted for decoding, in bytes; default 10 MiB. */
    public synchronized void setMaxImageBytes(long maxImageBytes) {
        checkNotFrozen();
        this.maxImageBytes = maxImageBytes;
    }

    /**
     * The most pixels (width × height, as the image's header declares them) of an image accepted for decoding; default
     * 16777216 (4096 × 4096), at most 100 million.
     */
    public synchronized void setMaxImagePixels(long maxImagePixels) {
        checkNotFrozen();
        this.maxImagePixels = maxImagePixels;
    }

    /** The longest an operation may take in milliseconds, waiting for a slot included; default 10000. */
    public synchronized void setOperationTimeoutMillis(long operationTimeoutMillis) {
        checkNotFrozen();
        this.operationTimeoutMillis = operationTimeoutMillis;
    }

    /** The largest number of operations that run at the same time in this engine, 1 to 1000; default 4. */
    public synchronized void setMaxConcurrentOperations(int maxConcurrentOperations) {
        checkNotFrozen();
        this.maxConcurrentOperations = maxConcurrentOperations;
    }

    /**
     * The longest text the delegates store as a string variable, 1 to 4000; longer text is stored as a JSON object
     * value (needs Spin JSON). The {@code barcode-decode} connector refuses a text over it unless the call names a
     * {@code textVariable}, which stores it the same way. Default 2000, the width of the engine's text column
     * ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000. A value outside 1 to 4000 stops the
     * engine at startup.
     */
    public synchronized void setStringVariableLimit(int stringVariableLimit) {
        checkNotFrozen();
        this.stringVariableLimit = stringVariableLimit;
    }

    public synchronized int getStringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * Whether {@code preInit} exposes the delegates as the expression beans {@value #ENCODE_DELEGATE_BEAN} and
     * {@value #DECODE_DELEGATE_BEAN} through {@code ProcessEngineConfigurationImpl#getBeans()} (default). Set to
     * {@code false} where expressions resolve beans from a container (Spring).
     */
    public synchronized void setRegisterDelegateBeans(boolean registerDelegateBeans) {
        checkNotFrozen();
        this.registerDelegateBeans = registerDelegateBeans;
    }

    /**
     * The configured service; created and validated on first use.
     *
     * @throws IllegalArgumentException when a default or limit is invalid (the plugin stays unfrozen, so the
     *     configuration can be corrected)
     * @throws BarcodeConnectorException when the {@code defaultImageFormat} is unknown or the
     *     {@code stringVariableLimit} is outside 1 to 4000
     */
    public synchronized BarcodeService getService() {
        if (service == null) {
            LongText.checkLimit(stringVariableLimit);
            service = new BarcodeService(new BarcodeService.Settings(
                    ImageFormat.parse(defaultImageFormat, "defaultImageFormat"),
                    defaultWidth,
                    defaultHeight,
                    maxImageWidth,
                    maxImageHeight,
                    maxImageBytes,
                    maxImagePixels,
                    operationTimeoutMillis,
                    maxConcurrentOperations));
        }
        return service;
    }

    /** The encoding delegate for {@code operaton:delegateExpression}; see {@link BarcodeEncodeDelegate}. */
    public synchronized BarcodeEncodeDelegate getEncodeDelegate() {
        if (encodeDelegate == null) {
            encodeDelegate = new BarcodeEncodeDelegate(getService(), stringVariableLimit);
        }
        return encodeDelegate;
    }

    /** The decoding delegate for {@code operaton:delegateExpression}; see {@link BarcodeDecodeDelegate}. */
    public synchronized BarcodeDecodeDelegate getDecodeDelegate() {
        if (decodeDelegate == null) {
            decodeDelegate = new BarcodeDecodeDelegate(getService(), stringVariableLimit);
        }
        return decodeDelegate;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        getService();
        if (registerDelegateBeans) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare the beans '{}' and '{}'"
                                + " there (the starter does)",
                        ENCODE_DELEGATE_BEAN,
                        DECODE_DELEGATE_BEAN);
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(ENCODE_DELEGATE_BEAN, getEncodeDelegate());
                beans.put(DECODE_DELEGATE_BEAN, getDecodeDelegate());
                configuration.setBeans(beans);
            }
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        // after every preInit: the connect plugin (re)loads the connectors in its preInit
        if (ConnectorWiring.available()) {
            ConnectorWiring.wire(getService(), stringVariableLimit);
            synchronized (this) {
                wired = true;
            }
        } else {
            LOG.info(
                    "Operaton Connect is not on the class path: the {} and {} connectors are not available",
                    BarcodeConnector.ENCODE_ID,
                    BarcodeConnector.DECODE_ID);
        }
    }

    /**
     * Stops the worker threads of the service and takes the service back from the connectors, which then refuse every
     * call (they never fall back to the default limits); idempotent.
     */
    @Override
    public synchronized void close() {
        if (service != null) {
            if (wired) {
                ConnectorWiring.unwire(service);
                wired = false;
            }
            service.close();
        }
    }

    private void checkNotFrozen() {
        if (service != null) {
            throw new IllegalStateException(
                    "The barcode connector configuration is frozen after the engine started: configure the plugin"
                            + " before getService(), the delegates or the engine start");
        }
    }
}
