/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.barcode.connector.BarcodeConnector;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeType;
import io.github.kthoms.operaton.connector.barcode.service.ImageFormat;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** The plugin's configuration: validation at startup, the freeze once the service exists, and the lifecycle. */
class PluginConfigurationTest {

    private static final List<Consumer<BarcodePlugin>> SETTERS = List.of(
            p -> p.setDefaultImageFormat("SVG"),
            p -> p.setDefaultWidth(10),
            p -> p.setDefaultHeight(10),
            p -> p.setMaxImageWidth(10),
            p -> p.setMaxImageHeight(10),
            p -> p.setMaxImageBytes(10),
            p -> p.setMaxImagePixels(10),
            p -> p.setOperationTimeoutMillis(10),
            p -> p.setMaxConcurrentOperations(1),
            p -> p.setStringVariableLimit(100),
            p -> p.setRegisterDelegateBeans(false));

    @Test
    void everySetterThrowsAfterTheServiceWasCreated() {
        for (int i = 0; i < SETTERS.size(); i++) {
            BarcodePlugin plugin = new BarcodePlugin();
            plugin.getService();
            int index = i;
            assertThatThrownBy(() -> SETTERS.get(index).accept(plugin))
                    .as("setter #%d after getService()", i)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("configuration is frozen after the engine started");
            plugin.close();
        }
    }

    @Test
    void theDelegatesFreezeTheConfigurationToo() {
        BarcodePlugin encode = new BarcodePlugin();
        encode.getEncodeDelegate();
        assertThatThrownBy(() -> encode.setMaxImageWidth(10)).isInstanceOf(IllegalStateException.class);
        encode.close();
        BarcodePlugin decode = new BarcodePlugin();
        decode.getDecodeDelegate();
        assertThatThrownBy(() -> decode.setMaxImagePixels(10)).isInstanceOf(IllegalStateException.class);
        decode.close();
    }

    @Test
    void theDefaultsAreTheDocumentedOnes() {
        BarcodePlugin plugin = new BarcodePlugin();

        BarcodeService.Settings settings = plugin.getService().settings();
        assertThat(settings).isEqualTo(BarcodeService.Settings.defaults());
        assertThat(settings)
                .isEqualTo(new BarcodeService.Settings(
                        ImageFormat.PNG, 300, 300, 4096, 4096, 10L * 1024 * 1024, 4096L * 4096, 10_000, 4));
        assertThat(plugin.getStringVariableLimit()).isEqualTo(2000);
        plugin.close();
    }

    @Test
    void setterValuesAreAppliedBeforeTheFreeze() {
        BarcodePlugin plugin = new BarcodePlugin();
        plugin.setDefaultImageFormat("svg");
        plugin.setDefaultWidth(200);
        plugin.setDefaultHeight(100);
        plugin.setMaxImageWidth(1000);
        plugin.setMaxImageHeight(800);
        plugin.setMaxImageBytes(4321);
        plugin.setMaxImagePixels(1_000_000);
        plugin.setOperationTimeoutMillis(5000);
        plugin.setMaxConcurrentOperations(7);

        assertThat(plugin.getService().settings())
                .isEqualTo(new BarcodeService.Settings(ImageFormat.SVG, 200, 100, 1000, 800, 4321, 1_000_000, 5000, 7));
        plugin.close();
    }

    @Test
    void anUnknownDefaultImageFormatFailsWhenTheServiceIsCreated() {
        BarcodePlugin plugin = new BarcodePlugin();
        plugin.setDefaultImageFormat("JPEG");
        assertThatThrownBy(plugin::getService)
                .isInstanceOf(BarcodeConnectorException.class)
                .hasMessage("'defaultImageFormat' must be one of [PNG, SVG], was 'JPEG'");
    }

    @Test
    void anInvalidLimitFailsWhenTheServiceIsCreatedAndLeavesThePluginConfigurable() {
        BarcodePlugin plugin = new BarcodePlugin();
        plugin.setMaxImageWidth(200);
        assertThatThrownBy(plugin::getService)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("defaultWidth must be between 1 and 200, got 300");

        plugin.setDefaultWidth(200);
        assertThat(plugin.getService().settings().maxImageWidth()).isEqualTo(200);
        plugin.close();
    }

    @Test
    void maxConcurrentOperationsIsBoundedToOneThousand() {
        BarcodePlugin tooMany = new BarcodePlugin();
        tooMany.setMaxConcurrentOperations(1001);
        assertThatThrownBy(tooMany::getService)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxConcurrentOperations must be between 1 and 1000, got 1001");

        BarcodePlugin limit = new BarcodePlugin();
        limit.setMaxConcurrentOperations(1000);
        assertThat(limit.getService().settings().maxConcurrentOperations()).isEqualTo(1000);
        limit.close();
    }

    @Test
    void closeIsIdempotentAndSafeBeforeTheServiceExists() {
        BarcodePlugin plugin = new BarcodePlugin();
        plugin.close();
        plugin.getService();
        plugin.close();
        plugin.close();

        assertThatThrownBy(() -> plugin.getService().encode(BarcodeService.EncodeRequest.of(BarcodeType.QR_CODE, "1")))
                .hasMessage("The barcode service is closed");
    }

    @Test
    void theConnectorsUseThePluginsSettingsAndLetGoOfThemWhenThePluginIsClosed() {
        BarcodePlugin plugin = new BarcodePlugin();
        plugin.setMaxImageWidth(100);
        plugin.setDefaultWidth(100);
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("barcode-lifecycle");
        configuration.setJdbcUrl("jdbc:h2:mem:barcode-lifecycle;DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin));
        ProcessEngine engine = configuration.buildProcessEngine();
        BarcodeConnector connector;
        try {
            assertThat(configuration.getBeans())
                    .containsEntry(BarcodePlugin.ENCODE_DELEGATE_BEAN, plugin.getEncodeDelegate())
                    .containsEntry(BarcodePlugin.DECODE_DELEGATE_BEAN, plugin.getDecodeDelegate());
            connector = (BarcodeConnector) Connectors.getConnector(BarcodeConnector.ENCODE_ID);
            assertThatThrownBy(() -> connector
                            .createRequest()
                            .with("format", "QR_CODE")
                            .with("content", "1")
                            .with("width", 101)
                            .execute())
                    .hasMessage("Connector 'barcode-encode' failed: 'width' must be between 1 and 100 pixels"
                            + " (max-image-width), was 101");
        } finally {
            engine.close();
            plugin.close();
        }

        // the connector neither keeps the closed service nor falls back to the default limits: it fails loudly
        assertThatThrownBy(() -> connector
                        .createRequest()
                        .with("format", "QR_CODE")
                        .with("content", "1")
                        .with("width", 101)
                        .with("height", 101)
                        .execute())
                .hasMessageContaining("was closed: the connector does not fall back to the default limits");
    }

    @Test
    void theIdsAndBeanNamesAreTheDocumentedOnes() {
        assertThat(BarcodeConnector.ENCODE_ID).isEqualTo("barcode-encode");
        assertThat(BarcodeConnector.DECODE_ID).isEqualTo("barcode-decode");
        assertThat(BarcodePlugin.ENCODE_DELEGATE_BEAN).isEqualTo("barcodeEncode");
        assertThat(BarcodePlugin.DECODE_DELEGATE_BEAN).isEqualTo("barcodeDecode");
    }
}
