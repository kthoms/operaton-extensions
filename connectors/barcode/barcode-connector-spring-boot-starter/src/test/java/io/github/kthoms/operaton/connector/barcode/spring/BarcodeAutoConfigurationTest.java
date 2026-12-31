/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.barcode.BarcodePlugin;
import io.github.kthoms.operaton.connector.barcode.delegate.BarcodeDecodeDelegate;
import io.github.kthoms.operaton.connector.barcode.delegate.BarcodeEncodeDelegate;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeType;
import io.github.kthoms.operaton.connector.barcode.service.ImageFormat;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Auto-configuration and property binding; no engine is needed. */
class BarcodeAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.connector.barcode.";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(BarcodeAutoConfiguration.class));

    @Test
    void defaultsAreAppliedWithoutAnyProperty() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(BarcodePlugin.class);
            assertThat(context.getBean(BarcodePlugin.ENCODE_DELEGATE_BEAN)).isInstanceOf(BarcodeEncodeDelegate.class);
            assertThat(context.getBean(BarcodePlugin.DECODE_DELEGATE_BEAN)).isInstanceOf(BarcodeDecodeDelegate.class);
            assertThat(context.getBean(BarcodeService.class).settings()).isEqualTo(BarcodeService.Settings.defaults());
            assertThat(context.getBean(BarcodePlugin.class).getStringVariableLimit())
                    .isEqualTo(2000);
        });
    }

    @Test
    void propertiesAreBoundOntoTheService() {
        runner.withPropertyValues(
                        PREFIX + "default-image-format=svg",
                        PREFIX + "default-width=200",
                        PREFIX + "default-height=100",
                        PREFIX + "max-image-width=1000",
                        PREFIX + "max-image-height=800",
                        PREFIX + "max-image-size=2MB",
                        PREFIX + "max-image-pixels=1000000",
                        PREFIX + "operation-timeout=7s",
                        PREFIX + "max-concurrent-operations=3",
                        PREFIX + "string-variable-limit=4000")
                .run(context -> {
                    assertThat(context.getBean(BarcodeService.class).settings())
                            .isEqualTo(new BarcodeService.Settings(
                                    ImageFormat.SVG, 200, 100, 1000, 800, 2L * 1024 * 1024, 1_000_000, 7000, 3));
                    assertThat(context.getBean(BarcodePlugin.class).getStringVariableLimit())
                            .isEqualTo(4000);
                    BarcodeService.EncodedImage image = context.getBean(BarcodeService.class)
                            .encode(BarcodeService.EncodeRequest.of(BarcodeType.QR_CODE, "4711"));
                    assertThat(image.format()).isEqualTo(ImageFormat.SVG);
                    assertThat(image.width()).isEqualTo(200);
                });
    }

    @Test
    void disabledConfiguresNothing() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).doesNotHaveBean(BarcodePlugin.class);
            assertThat(context).doesNotHaveBean(BarcodeService.class);
            assertThat(context).doesNotHaveBean(BarcodePlugin.ENCODE_DELEGATE_BEAN);
        });
    }

    @Test
    void everyInvalidPropertyStopsTheStartupAndNamesTheSetting() {
        String[][] invalid = {
            {"default-image-format=JPEG", "'defaultImageFormat' must be one of [PNG, SVG], was 'JPEG'"},
            {"default-width=0", "defaultWidth must be between 1 and 4096, got 0"},
            {"default-height=4097", "defaultHeight must be between 1 and 4096, got 4097"},
            {"max-image-width=10001", "maxImageWidth must be between 1 and 10000, got 10001"},
            {"max-image-height=0", "maxImageHeight must be between 1 and 10000, got 0"},
            {"max-image-size=0B", "maxImageBytes must be between 1 and 2147483638, got 0"},
            {"max-image-size=2GB", "maxImageBytes must be between 1 and 2147483638, got 2147483648"},
            {"max-image-pixels=100000001", "maxImagePixels must be between 1 and 100000000, got 100000001"},
            {"operation-timeout=0s", "operation-timeout must be at least 1 ms, got PT0S"},
            {"operation-timeout=500us", "operation-timeout must be at least 1 ms"},
            {"max-concurrent-operations=0", "maxConcurrentOperations must be between 1 and 1000, got 0"},
            {"max-concurrent-operations=1001", "maxConcurrentOperations must be between 1 and 1000, got 1001"},
            {
                "max-concurrent-operations=2147483647",
                "maxConcurrentOperations must be between 1 and 1000, got 2147483647"
            },
            {"string-variable-limit=0", "string-variable-limit must be between 1 and 4000, was 0"},
            {"string-variable-limit=4001", "string-variable-limit must be between 1 and 4000, was 4001"}
        };
        for (String[] property : invalid) {
            runner.withPropertyValues(PREFIX + property[0])
                    .run(context -> assertThat(context)
                            .as(property[0])
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining(property[1]));
        }
    }

    @Test
    void oneThousandConcurrentOperationsAreTheLargestAccepted() {
        runner.withPropertyValues(PREFIX + "max-concurrent-operations=1000")
                .run(context -> assertThat(
                                context.getBean(BarcodeService.class).settings().maxConcurrentOperations())
                        .isEqualTo(1000));
    }

    @Test
    void theOperationTimeoutIsValidatedAndSaturates() {
        assertThatThrownBy(() -> BarcodeAutoConfiguration.operationTimeoutMillis(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("operation-timeout must be set");
        assertThatThrownBy(
                        () -> BarcodeAutoConfiguration.operationTimeoutMillis(Duration.ofSeconds(Long.MIN_VALUE / 2)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("operation-timeout must be at least 1 ms, got");
        assertThat(BarcodeAutoConfiguration.operationTimeoutMillis(Duration.ofMillis(1)))
                .isEqualTo(1);
        assertThat(BarcodeAutoConfiguration.operationTimeoutMillis(Duration.ofSeconds(Long.MAX_VALUE)))
                .isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void aUserDefinedPluginOrDelegateReplacesTheAutoConfiguredOne() {
        BarcodePlugin own = new BarcodePlugin();
        own.setDefaultWidth(77);
        runner.withBean(BarcodePlugin.class, () -> own).run(context -> {
            assertThat(context.getBeansOfType(BarcodePlugin.class)).containsValue(own);
            assertThat(context.getBean(BarcodeService.class).settings().defaultWidth())
                    .isEqualTo(77);
        });
        runner.withBean(BarcodePlugin.ENCODE_DELEGATE_BEAN, String.class, () -> "user bean")
                .run(context -> assertThat(context.getBean(BarcodePlugin.ENCODE_DELEGATE_BEAN))
                        .isEqualTo("user bean"));
    }

    @Test
    void theServiceBeanIsNotClosedBySpringButByThePlugin() {
        runner.run(context -> {
            var definition = context.getBeanFactory().getBeanDefinition("barcodeService");
            assertThat(definition.getDestroyMethodName()).isEmpty();
            BarcodeService service = context.getBean(BarcodeService.class);
            // Spring's own destruction of the bean does not close the service; the plugin does
            context.getBeanFactory().destroyBean("barcodeService", service);
            assertThat(service.encode(BarcodeService.EncodeRequest.of(BarcodeType.QR_CODE, "1"))
                            .bytes())
                    .isNotEmpty();
            context.getBean(BarcodePlugin.class).close();
            assertThatThrownBy(() -> service.encode(BarcodeService.EncodeRequest.of(BarcodeType.QR_CODE, "1")))
                    .hasMessage("The barcode service is closed");
        });
    }

    @Test
    void closingTheContextStopsTheWorkerThreadsOfTheService() {
        AtomicReference<BarcodeService> service = new AtomicReference<>();
        runner.run(context -> service.set(context.getBean(BarcodeService.class)));

        assertThatThrownBy(() -> service.get().encode(BarcodeService.EncodeRequest.of(BarcodeType.QR_CODE, "1")))
                .hasMessage("The barcode service is closed");
    }
}
