/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.spring;

import io.github.kthoms.operaton.connector.barcode.BarcodePlugin;
import io.github.kthoms.operaton.connector.barcode.delegate.BarcodeDecodeDelegate;
import io.github.kthoms.operaton.connector.barcode.delegate.BarcodeEncodeDelegate;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;
import java.time.Duration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Configures the barcode connector: the {@link BarcodePlugin} (a process engine plugin, picked up by the Operaton
 * starter and closed with the context), the {@code barcodeEncode} and {@code barcodeDecode} delegate beans and the
 * {@link BarcodeService}. Switched off with {@code operaton.extensions.connector.barcode.enabled=false}.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(BarcodePlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.barcode", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(BarcodeProperties.class)
public class BarcodeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    BarcodePlugin barcodePlugin(BarcodeProperties properties) {
        BarcodePlugin plugin = new BarcodePlugin();
        plugin.setDefaultImageFormat(properties.getDefaultImageFormat());
        plugin.setDefaultWidth(properties.getDefaultWidth());
        plugin.setDefaultHeight(properties.getDefaultHeight());
        plugin.setMaxImageWidth(properties.getMaxImageWidth());
        plugin.setMaxImageHeight(properties.getMaxImageHeight());
        if (properties.getMaxImageSize() == null) {
            throw new IllegalArgumentException("max-image-size must be set");
        }
        plugin.setMaxImageBytes(properties.getMaxImageSize().toBytes());
        plugin.setMaxImagePixels(properties.getMaxImagePixels());
        plugin.setOperationTimeoutMillis(operationTimeoutMillis(properties.getOperationTimeout()));
        plugin.setMaxConcurrentOperations(properties.getMaxConcurrentOperations());
        plugin.setStringVariableLimit(properties.getStringVariableLimit());
        // Spring resolves ${barcodeEncode} and ${barcodeDecode} from the context
        plugin.setRegisterDelegateBeans(false);
        return plugin;
    }

    /** The operation timeout in milliseconds: at least 1 ms; a Duration too large for a long saturates. */
    static long operationTimeoutMillis(Duration operationTimeout) {
        if (operationTimeout == null) {
            throw new IllegalArgumentException("operation-timeout must be set");
        }
        if (operationTimeout.compareTo(Duration.ofMillis(1)) < 0) {
            throw new IllegalArgumentException("operation-timeout must be at least 1 ms, got " + operationTimeout);
        }
        try {
            return operationTimeout.toMillis();
        } catch (ArithmeticException e) {
            return Long.MAX_VALUE;
        }
    }

    @Bean(name = BarcodePlugin.ENCODE_DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = BarcodePlugin.ENCODE_DELEGATE_BEAN)
    BarcodeEncodeDelegate barcodeEncode(BarcodePlugin plugin) {
        return plugin.getEncodeDelegate();
    }

    @Bean(name = BarcodePlugin.DECODE_DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = BarcodePlugin.DECODE_DELEGATE_BEAN)
    BarcodeDecodeDelegate barcodeDecode(BarcodePlugin plugin) {
        return plugin.getDecodeDelegate();
    }

    // the plugin owns close(): Spring must not close the service before the engine and its job executor have stopped
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    BarcodeService barcodeService(BarcodePlugin plugin) {
        return plugin.getService();
    }
}
