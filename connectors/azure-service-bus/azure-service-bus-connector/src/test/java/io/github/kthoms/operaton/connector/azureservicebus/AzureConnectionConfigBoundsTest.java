/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureservicebus.inbound.ServiceBusProcessConsumer;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Every bounded connection setting: at the bound ok, over it refused naming property, value and bound. */
class AzureConnectionConfigBoundsTest {

    /** A valid configuration with the widest send-timeout, so that retry-delay has room up to the cross-field bound. */
    private static AzureConnectionConfig config() {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setConnectionString("Endpoint=sb://ns.servicebus.windows.net/;SharedAccessKeyName=k;SharedAccessKey=x");
        config.setSendTimeout(AzureConnectionConfig.MAX_SEND_TIMEOUT);
        return config;
    }

    static Stream<Arguments> bounds() {
        BiConsumer<AzureConnectionConfig, Duration> send = AzureConnectionConfig::setSendTimeout;
        BiConsumer<AzureConnectionConfig, Duration> retry = AzureConnectionConfig::setRetryDelay;
        BiConsumer<AzureConnectionConfig, Duration> startup = AzureConnectionConfig::setStartupTimeout;
        BiConsumer<AzureConnectionConfig, Integer> retries = AzureConnectionConfig::setMaxRetries;
        BiConsumer<AzureConnectionConfig, Integer> body = AzureConnectionConfig::setMaxBodyBytes;
        Duration sendMax = AzureConnectionConfig.MAX_SEND_TIMEOUT;
        // arguments: property, setter, lowest ok, highest ok, text the message must carry for the bound
        return Stream.of(
                Arguments.of(
                        "send-timeout", send, AzureConnectionConfig.MIN_SEND_TIMEOUT, sendMax, String.valueOf(sendMax)),
                // retry-delay must stay below send-timeout (10m here): the highest ok value is 1 ms below it
                Arguments.of("retry-delay", retry, Duration.ofMillis(1), sendMax.minusMillis(1), "send-timeout"),
                Arguments.of(
                        "startup-timeout",
                        startup,
                        AzureConnectionConfig.MIN_SEND_TIMEOUT,
                        AzureConnectionConfig.MAX_STARTUP_TIMEOUT,
                        String.valueOf(AzureConnectionConfig.MAX_STARTUP_TIMEOUT)),
                Arguments.of("max-retries", retries, 0, 10, "10"),
                Arguments.of(
                        "max-body-bytes",
                        body,
                        1,
                        AzureConnectionConfig.MAX_MAX_BODY_BYTES,
                        String.valueOf(AzureConnectionConfig.MAX_MAX_BODY_BYTES)));
    }

    @SuppressWarnings("unchecked")
    @ParameterizedTest(name = "{0}")
    @MethodSource("bounds")
    <T> void atTheBoundsOkOutsideRefused(
            String property, BiConsumer<AzureConnectionConfig, T> setter, T min, T max, String boundText) {
        for (T ok : List.of(min, max)) {
            AzureConnectionConfig config = config();
            setter.accept(config, ok);
            assertThatCode(() -> config.validate("c"))
                    .as(property + " at " + ok)
                    .doesNotThrowAnyException();
        }
        T aboveMax = (T) (max instanceof Duration d ? d.plusMillis(1) : (Object) (((Integer) max) + 1));
        T belowMin = (T) (min instanceof Duration d ? d.minusMillis(1) : (Object) (((Integer) min) - 1));
        for (T bad : List.of(aboveMax, belowMin)) {
            AzureConnectionConfig config = config();
            setter.accept(config, bad);
            assertThatThrownBy(() -> config.validate("c"))
                    .as(property + " at " + bad)
                    .hasMessageContaining(property + " must be")
                    .hasMessageContaining(boundText)
                    .hasMessageContaining(String.valueOf(bad));
        }
    }

    /**
     * The class guard: every numeric or Duration setting of the connection is a setter on the config class, and every
     * such setter must have a row in {@link #bounds()}. A new unbounded setting fails here until it gets a bound and a
     * row.
     */
    @Test
    void everyNumericSettingOfTheConfigHasABoundRow() {
        Set<String> boundedRows = new TreeSet<>();
        bounds().forEach(a -> boundedRows.add((String) a.get()[0]));
        Set<String> numericSetters = new TreeSet<>();
        for (Method m : AzureConnectionConfig.class.getMethods()) {
            if (!m.getName().startsWith("set") || m.getParameterCount() != 1 || Modifier.isStatic(m.getModifiers())) {
                continue;
            }
            Class<?> type = m.getParameterTypes()[0];
            if (type == int.class
                    || type == long.class
                    || type == Duration.class
                    || Number.class.isAssignableFrom(type)) {
                numericSetters.add(kebab(m.getName().substring(3)));
            }
        }
        assertThat(numericSetters).isNotEmpty().isEqualTo(boundedRows);
    }

    private static String kebab(String camel) {
        return camel.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
    }

    @Test
    void retryDelayOfSendTimeoutOrMoreIsRefusedNamingBothKeys() {
        AzureConnectionConfig config = config();
        config.setSendTimeout(Duration.ofSeconds(5));
        config.setRetryDelay(Duration.ofSeconds(5));
        assertThatThrownBy(() -> config.validate("c"))
                .hasMessageContaining("retry-delay")
                .hasMessageContaining("send-timeout")
                .hasMessageContaining("PT5S");
        config.setRetryDelay(Duration.ofMillis(4999));
        assertThatCode(() -> config.validate("c")).doesNotThrowAnyException();
    }

    static Stream<Arguments> shutdownTimeouts() {
        return Stream.of(
                Arguments.of(Duration.ZERO),
                Arguments.of(Duration.ofNanos(500_000)),
                Arguments.of(Duration.ofMinutes(10).plusNanos(1)),
                Arguments.of(Duration.ofMinutes(11)),
                Arguments.of(Duration.ofSeconds(Long.MAX_VALUE)),
                Arguments.of(Duration.ofSeconds(-5)),
                Arguments.of((Duration) null));
    }

    @ParameterizedTest
    @MethodSource("shutdownTimeouts")
    void theShutdownTimeoutIsBoundedOnEveryPath(Duration bad) {
        AzureServiceBusConnectorPlugin plugin = new AzureServiceBusConnectorPlugin();
        assertThatThrownBy(() -> plugin.setShutdownTimeout(bad))
                .isInstanceOf(AzureServiceBusException.class)
                .hasMessageContaining("azure-service-bus.consumer.shutdown-timeout");
        assertThatThrownBy(() -> ServiceBusProcessConsumer.checkShutdownTimeout(bad))
                .isInstanceOf(AzureServiceBusException.class)
                .hasMessageContaining("azure-service-bus.consumer.shutdown-timeout");
    }

    @Test
    void theShutdownTimeoutBoundsAreAccepted() {
        AzureServiceBusConnectorPlugin plugin = new AzureServiceBusConnectorPlugin();
        plugin.setShutdownTimeout(ServiceBusProcessConsumer.MIN_SHUTDOWN_TIMEOUT);
        plugin.setShutdownTimeout(ServiceBusProcessConsumer.MAX_SHUTDOWN_TIMEOUT);
        plugin.setShutdownTimeoutMillis(1);
        plugin.setShutdownTimeoutMillis(600_000);
        assertThatThrownBy(() -> plugin.setShutdownTimeoutMillis(0)).hasMessageContaining("shutdown-timeout");
        assertThatThrownBy(() -> plugin.setShutdownTimeoutMillis(600_001))
                .hasMessageContaining("PT10M")
                .hasMessageContaining("PT10M0.001S");
    }
}
