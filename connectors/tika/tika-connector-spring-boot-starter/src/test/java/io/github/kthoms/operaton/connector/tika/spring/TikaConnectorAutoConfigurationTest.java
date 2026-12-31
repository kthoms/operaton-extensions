/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.tika.TikaConnectorPlugin;
import io.github.kthoms.operaton.connector.tika.connector.TikaDelegate;
import io.github.kthoms.operaton.connector.tika.document.TikaService;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Auto-configuration and property binding; no engine is needed. */
class TikaConnectorAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TikaConnectorAutoConfiguration.class));

    @Test
    void defaultsAreAppliedWithoutAnyProperty() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(TikaConnectorPlugin.class);
            assertThat(context.getBean("tika")).isInstanceOf(TikaDelegate.class);
            assertThat(context.getBean(TikaService.class).settings()).isEqualTo(TikaService.Settings.defaults());
            assertThat(context.getBean(TikaConnectorPlugin.class).getStringVariableLimit())
                    .isEqualTo(2000);
        });
    }

    @Test
    void propertiesAreBoundOntoTheService() {
        runner.withPropertyValues(
                        "operaton.extensions.connector.tika.max-document-size=2MB",
                        "operaton.extensions.connector.tika.max-text-length=1234",
                        "operaton.extensions.connector.tika.parse-timeout=7s",
                        "operaton.extensions.connector.tika.max-concurrent-parses=3",
                        "operaton.extensions.connector.tika.max-metadata-entries=11",
                        "operaton.extensions.connector.tika.max-metadata-value-length=222",
                        "operaton.extensions.connector.tika.max-metadata-values=5",
                        "operaton.extensions.connector.tika.max-unpacked-size=3MB")
                .run(context -> assertThat(context.getBean(TikaService.class).settings())
                        .isEqualTo(new TikaService.Settings(
                                2L * 1024 * 1024, 1234, 7000, 3, 11, 222, 5, 3L * 1024 * 1024)));
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        runner.run(
                context -> assertThat(context.getBean(TikaConnectorPlugin.class).getStringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues("operaton.extensions.connector.tika.string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(TikaConnectorPlugin.class).getStringVariableLimit())
                        .isEqualTo(4000));
    }

    @Test
    void aStringVariableLimitOutsideOneTo4000StopsTheStartup() {
        for (String value : new String[] {"0", "4001"}) {
            runner.withPropertyValues("operaton.extensions.connector.tika.string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }

    @Test
    void disabledConfiguresNothing() {
        runner.withPropertyValues("operaton.extensions.connector.tika.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(TikaConnectorPlugin.class));
    }

    @Test
    void everyLimitBelowItsMinimumStopsTheStartupAndNamesTheLimit() {
        String[][] invalid = {
            {"max-document-size=0B", "maxDocumentBytes must be positive"},
            {"max-text-length=0", "maxTextLength must be positive"},
            {"parse-timeout=0s", "parse-timeout must be at least 1 ms, got PT0S"},
            {"max-concurrent-parses=0", "max-concurrent-parses must be between 1 and 1000, got 0"},
            {"max-concurrent-parses=1001", "max-concurrent-parses must be between 1 and 1000, got 1001"},
            {"max-concurrent-parses=2147483647", "max-concurrent-parses must be between 1 and 1000, got 2147483647"},
            {"max-metadata-entries=0", "maxMetadataEntries must be positive"},
            {"max-metadata-value-length=0", "maxMetadataValueLength must be positive"},
            {"max-metadata-values=0", "maxMetadataValues must be positive"},
            {"max-unpacked-size=0B", "maxUnpackedBytes must be positive"},
            {"max-document-size=2GB", "maxDocumentBytes must be at most"},
            {"max-metadata-value-length=2001", "must not be above the stringVariableLimit (2000)"}
        };
        for (String[] property : invalid) {
            runner.withPropertyValues("operaton.extensions.connector.tika." + property[0])
                    .run(context -> assertThat(context)
                            .as(property[0])
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining(property[1]));
        }
    }

    @Test
    void aUserDefinedPluginOrServiceReplacesTheAutoConfiguredOne() {
        TikaConnectorPlugin own = new TikaConnectorPlugin();
        own.setMaxTextLength(77);
        runner.withBean(TikaConnectorPlugin.class, () -> own).run(context -> {
            assertThat(context.getBeansOfType(TikaConnectorPlugin.class)).containsValue(own);
            assertThat(context.getBean(TikaService.class).settings().maxTextLength())
                    .isEqualTo(77);
        });
    }

    @Test
    void aParseTimeoutBelowOneMillisecondStopsTheStartupAndNamesTheProperty() {
        runner.withPropertyValues("operaton.extensions.connector.tika.parse-timeout=500us")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("parse-timeout must be at least 1 ms"));
    }

    @Test
    void aMissingParseTimeoutStopsTheStartupAndNamesTheProperty() {
        assertThatThrownBy(() -> TikaConnectorAutoConfiguration.parseTimeoutMillis(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("parse-timeout must be set");
    }

    @Test
    void aHugelyNegativeParseTimeoutFailsInsteadOfSaturating() {
        assertThatThrownBy(() -> TikaConnectorAutoConfiguration.parseTimeoutMillis(
                        java.time.Duration.ofSeconds(Long.MIN_VALUE / 2)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("parse-timeout must be at least 1 ms, got");
    }

    @Test
    void aHugeParseTimeoutSaturatesInsteadOfOverflowing() {
        assertThat(TikaConnectorAutoConfiguration.parseTimeoutMillis(java.time.Duration.ofSeconds(Long.MAX_VALUE)))
                .isEqualTo(Long.MAX_VALUE);
        runner.withPropertyValues("operaton.extensions.connector.tika.parse-timeout=9223372036854775807s")
                .run(context -> assertThat(
                                context.getBean(TikaService.class).settings().parseTimeoutMillis())
                        .isEqualTo(Long.MAX_VALUE));
    }

    @Test
    void theServiceBeanIsNotClosedBySpringButByThePlugin() {
        runner.run(context -> {
            var definition = context.getBeanFactory().getBeanDefinition("tikaService");
            assertThat(definition.getDestroyMethodName()).isEmpty();
            TikaService service = context.getBean(TikaService.class);
            // Spring's own destruction of the bean does not close the service; the plugin does
            context.getBeanFactory().destroyBean("tikaService", service);
            assertThat(service.detect(new byte[] {1, 2, 3}, null)).isNotNull();
            context.getBean(TikaConnectorPlugin.class).close();
            assertThatThrownBy(() -> service.detect(new byte[] {1, 2, 3}, null))
                    .hasMessage("The Tika service is closed");
        });
    }

    @Test
    void closingTheContextStopsTheParseThreadsOfTheService() {
        AtomicReference<TikaService> service = new AtomicReference<>();
        runner.run(context -> service.set(context.getBean(TikaService.class)));

        assertThatThrownBy(() -> service.get().detect(new byte[] {1, 2, 3}, null))
                .hasMessage("The Tika service is closed");
    }
}
