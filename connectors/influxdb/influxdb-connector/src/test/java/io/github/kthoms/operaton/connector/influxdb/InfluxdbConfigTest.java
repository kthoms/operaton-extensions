/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/** Startup validation of every setting, the plugin lifecycle and the names a call may never carry. */
class InfluxdbConfigTest {

    private static final String TOKEN = "config-throwaway-token-0123456789";

    private static InfluxdbInstance valid() {
        InfluxdbInstance instance = new InfluxdbInstance();
        instance.setUrl("https://influx.example.org:8086/");
        instance.setToken(TOKEN);
        instance.setOrg("plant");
        return instance;
    }

    private static Map<String, InfluxdbInstance> connections(InfluxdbInstance instance) {
        Map<String, InfluxdbInstance> map = new LinkedHashMap<>();
        map.put("default", instance);
        return map;
    }

    static Stream<Arguments> invalidSettings() {
        return Stream.of(
                invalid("url", i -> i.setUrl(null)),
                invalid("url", i -> i.setUrl("ftp://host")),
                invalid("url", i -> i.setUrl("https://user:pw@host")),
                invalid("url", i -> i.setUrl("https://host?x=1")),
                invalid("url", i -> i.setUrl("not a url")),
                invalid("allow-insecure-http", i -> i.setUrl("http://influx.example.org:8086")),
                invalid("token", i -> i.setToken(null)),
                invalid("token", i -> i.setToken("has space inside")),
                invalid("token", i -> i.setToken("tökén")),
                invalid("org", i -> i.setOrg(" ")),
                invalid("connect-timeout", i -> i.setConnectTimeout(Duration.ZERO)),
                invalid("connect-timeout", i -> i.setConnectTimeout(null)),
                invalid("request-timeout", i -> i.setRequestTimeout(Duration.ofSeconds(-1))),
                invalid("max-response-bytes", i -> i.setMaxResponseBytes(1023)),
                invalid("max-response-bytes", i -> i.setMaxResponseBytes(InfluxdbInstance.MAX_MAX_RESPONSE_BYTES + 1)),
                invalid("max-rows", i -> i.setMaxRows(0)),
                invalid("max-rows", i -> i.setMaxRows(InfluxdbInstance.MAX_MAX_ROWS + 1)),
                invalid("max-points", i -> i.setMaxPoints(0)),
                invalid("max-points", i -> i.setMaxPoints(InfluxdbInstance.MAX_MAX_POINTS + 1)),
                invalid("max-write-bytes", i -> i.setMaxWriteBytes(1023)),
                invalid("max-write-bytes", i -> i.setMaxWriteBytes(InfluxdbInstance.MAX_MAX_WRITE_BYTES + 1)),
                invalid("ca-certificate-file", i -> i.setCaCertificateFile("/no/such/file.pem")));
    }

    private static Arguments invalid(String property, Consumer<InfluxdbInstance> change) {
        return Arguments.of(property, change);
    }

    @ParameterizedTest
    @MethodSource("invalidSettings")
    void anInvalidSettingStopsTheStartupNamingTheProperty(String property, Consumer<InfluxdbInstance> change) {
        InfluxdbInstance instance = valid();
        change.accept(instance);

        assertThatThrownBy(() -> new InfluxdbRegistry(connections(instance), 2000))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining(property)
                .hasMessageContaining("connection 'default'")
                .hasMessageNotContaining(TOKEN);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"https://user:pw-MARKER@host:8086", "https://user:pw-MARKER@ho st/", "https://pw-MARKER@host"})
    void aUrlWithUserInfoIsRefusedWithoutItAnywhereInTheCauseChain(String url) {
        InfluxdbInstance instance = valid();
        instance.setUrl(url);

        assertThatThrownBy(() -> new InfluxdbRegistry(connections(instance), 2000))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("url")
                .satisfies(e -> {
                    for (Throwable t = e; t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain("MARKER", "pw-");
                    }
                });
    }

    @Test
    void theBoundariesOfEverySettingAreAccepted() {
        InfluxdbInstance instance = valid();
        instance.setMaxResponseBytes(1024);
        instance.setMaxWriteBytes(InfluxdbInstance.MAX_MAX_WRITE_BYTES);
        instance.setMaxRows(InfluxdbInstance.MAX_MAX_ROWS);
        instance.setMaxPoints(1);
        assertThatCode(() -> new InfluxdbRegistry(connections(instance), 1)).doesNotThrowAnyException();
        instance.setMaxResponseBytes(InfluxdbInstance.MAX_MAX_RESPONSE_BYTES);
        assertThatCode(() -> new InfluxdbRegistry(connections(instance), 4000)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void theStringVariableLimitIsBoundedTo4000(int limit) {
        assertThatThrownBy(() -> new InfluxdbRegistry(connections(valid()), limit))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("string-variable-limit")
                .hasMessageContaining("4000");
    }

    @Test
    void noConnectionAtAllStopsTheStartup() {
        assertThatThrownBy(() -> new InfluxdbRegistry(Map.of(), 2000)).hasMessageContaining("No InfluxDB connection");
        assertThatThrownBy(() -> new InfluxdbRegistry(null, 2000)).hasMessageContaining("No InfluxDB connection");
        Map<String, InfluxdbInstance> nullSettings = new LinkedHashMap<>();
        nullSettings.put("a", null);
        assertThatThrownBy(() -> new InfluxdbRegistry(nullSettings, 2000)).hasMessageContaining("connection 'a'");
    }

    @Test
    void plainHttpIsAcceptedForLoopbackAndWithTheNamedOptIn() {
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        Logger logger = (Logger) LoggerFactory.getLogger(InfluxdbInstance.class);
        logger.addAppender(logs);
        try {
            plainHttp(logs);
        } finally {
            logger.detachAppender(logs);
        }
    }

    private void plainHttp(ListAppender<ILoggingEvent> logs) {
        InfluxdbInstance loopback = valid();
        loopback.setUrl("http://localhost:8086");
        assertThatCode(() -> new InfluxdbRegistry(connections(loopback), 2000)).doesNotThrowAnyException();
        loopback.setUrl("http://127.0.0.1:8086");
        assertThatCode(() -> new InfluxdbRegistry(connections(loopback), 2000)).doesNotThrowAnyException();
        assertThat(warnings(logs)).isEmpty();
        InfluxdbInstance remote = valid();
        remote.setUrl("http://influx.example.org:8086");
        remote.setAllowInsecureHttp(true);
        assertThatCode(() -> new InfluxdbRegistry(connections(remote), 2000)).doesNotThrowAnyException();
        assertThat(warnings(logs))
                .hasSize(1)
                .allSatisfy(message -> assertThat(message)
                        .contains("allow-insecure-http", "influx.example.org")
                        .doesNotContain("8086", "http://", TOKEN));
    }

    @Test
    void aFailingSecondConnectionFailsTheStartupNamingItAfterTheFirstWasValidated() {
        InfluxdbInstance broken = valid();
        broken.setOrg(null);
        Map<String, InfluxdbInstance> both = new LinkedHashMap<>();
        both.put("default", valid());
        both.put("second", broken);

        int built = InfluxdbRegistry.CLIENTS_BUILT.get();
        assertThatThrownBy(() -> new InfluxdbRegistry(both, 2000))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("connection 'second'")
                .hasMessageContaining("org");
        // validation of every connection comes first: not even the valid first connection got a client
        assertThat(InfluxdbRegistry.CLIENTS_BUILT.get()).isEqualTo(built);
    }

    private static List<String> warnings(ListAppender<ILoggingEvent> logs) {
        return logs.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    @Test
    void theSettingsAreCopiedAtStartup() {
        InfluxdbInstance instance = valid();
        InfluxdbRegistry registry = new InfluxdbRegistry(connections(instance), 2000);
        instance.setUrl(null);

        assertThat(registry.connectionNames()).containsExactly("default");
        assertThatThrownBy(() -> registry.execute(InfluxdbOperation.WRITE, Map.of("connection", "x")))
                .hasMessageContaining("unknown connection");
    }

    @Test
    void theTokenIsNeverInToString() {
        assertThat(valid().toString()).doesNotContain(TOKEN).contains("token hidden");
    }

    @Test
    void aCaFileThatIsNoCertificateStopsTheStartup(@TempDir Path dir) throws Exception {
        Path pem = dir.resolve("ca.pem");
        java.nio.file.Files.writeString(pem, "not a certificate");
        InfluxdbInstance instance = valid();
        instance.setCaCertificateFile(pem.toString());

        assertThatThrownBy(() -> new InfluxdbRegistry(connections(instance), 2000))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("ca-certificate-file");
    }

    @Test
    void aSecondConnectionWhoseClientCannotBeBuiltFailsTheStartup(@TempDir Path dir) throws Exception {
        Path pem = dir.resolve("ca.pem");
        java.nio.file.Files.writeString(pem, "not a certificate");
        InfluxdbInstance second = valid();
        second.setCaCertificateFile(pem.toString());
        Map<String, InfluxdbInstance> both = new LinkedHashMap<>();
        both.put("default", valid());
        both.put("second", second);

        int built = InfluxdbRegistry.CLIENTS_BUILT.get();
        int closed = InfluxdbRegistry.CLIENTS_CLOSED.get();
        assertThatThrownBy(() -> new InfluxdbRegistry(both, 2000))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("connection 'second'")
                .hasMessageContaining("ca-certificate-file");
        // the first client was built, and closed again when the second failed
        assertThat(InfluxdbRegistry.CLIENTS_BUILT.get()).isEqualTo(built + 1);
        assertThat(InfluxdbRegistry.CLIENTS_CLOSED.get()).isEqualTo(closed + 1);
    }

    @Test
    void thePluginRefusesTheRegistryBeforeInitAndAfterClose() {
        InfluxdbPlugin plugin = new InfluxdbPlugin();
        plugin.setConnections(connections(valid()));
        assertThatThrownBy(plugin::getRegistry)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not initialised");

        plugin.preInit(null);
        InfluxdbRegistry registry = plugin.getRegistry();
        plugin.preInit(null);
        assertThat(plugin.getRegistry()).isSameAs(registry);

        plugin.close();
        plugin.close();
        assertThatThrownBy(plugin::getRegistry)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
    }

    @Test
    void thePluginStopsTheEngineStartForAnInvalidSetting() {
        InfluxdbPlugin plugin = new InfluxdbPlugin();
        plugin.setConnections(Map.of());
        assertThatThrownBy(() -> plugin.preInit(null)).isInstanceOf(InfluxdbException.class);
        InfluxdbPlugin limited = new InfluxdbPlugin();
        limited.setConnections(connections(valid()));
        limited.setStringVariableLimit(5000);
        assertThatThrownBy(() -> limited.preInit(null)).hasMessageContaining("string-variable-limit");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "token",
                "Token",
                "TOKEN",
                "apiKey",
                "api_key",
                "password",
                "secret",
                "url",
                "baseUrl",
                "org",
                "orgId",
                "headers",
                "Authorization"
            })
    void credentialAndEndpointNamesAreNeverCallInput(String name) {
        assertThatThrownBy(() -> InfluxdbRegistry.rejectForbiddenParameters(Set.of(name), "influxdb-write"))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("'" + name + "'")
                .hasMessageContaining("configuration");
        assertThatThrownBy(() -> new InfluxdbRegistry(connections(valid()), 2000)
                        .execute(InfluxdbOperation.QUERY, Map.of(name, "SECRET-VALUE-1", "query", "x")))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageNotContaining("SECRET-VALUE-1");
    }

    @Test
    void otherLocalVariableNamesAreNotForbidden() {
        assertThatCode(() -> InfluxdbRegistry.rejectForbiddenParameters(
                        Set.of("customer", "bucket", "orgUnit"), "influxdb-write"))
                .doesNotThrowAnyException();
    }

    @Test
    void anUnknownParameterIsRejectedNotIgnored() {
        assertThatThrownBy(() -> new InfluxdbRegistry(connections(valid()), 2000)
                        .execute(InfluxdbOperation.WRITE, Map.of("pointz", "x")))
                .hasMessageContaining("unknown parameter 'pointz'")
                .hasMessageContaining("points");
    }
}
