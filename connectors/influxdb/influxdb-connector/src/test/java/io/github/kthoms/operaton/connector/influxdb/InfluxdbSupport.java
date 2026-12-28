/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * One real InfluxDB 2.7 for every test class of the JVM (started on first use, stopped by Testcontainers' Ryuk),
 * with a throwaway organisation, bucket and token, and helpers to call it.
 */
final class InfluxdbSupport {

    /** The InfluxDB image of every test of this extension (a patch tag); example/compose.yaml uses the same tag. */
    static final String IMAGE = "influxdb:2.7.12";

    static final String ORG = "plant";
    static final String BUCKET = "sensors";

    /** A throwaway token that exists only inside the test container. */
    static final String TOKEN = "throwaway-test-token-0123456789abcdef";

    /** Starts the container on first use, so tests that need no InfluxDB never start one. */
    private static final class Server {
        static final GenericContainer<?> INFLUX = new GenericContainer<>(IMAGE)
                .withEnv("DOCKER_INFLUXDB_INIT_MODE", "setup")
                .withEnv("DOCKER_INFLUXDB_INIT_USERNAME", "admin")
                .withEnv("DOCKER_INFLUXDB_INIT_PASSWORD", "throwaway-password-1")
                .withEnv("DOCKER_INFLUXDB_INIT_ORG", ORG)
                .withEnv("DOCKER_INFLUXDB_INIT_BUCKET", BUCKET)
                .withEnv("DOCKER_INFLUXDB_INIT_ADMIN_TOKEN", TOKEN)
                .withTmpFs(Map.of("/var/lib/influxdb2", "rw"))
                .withExposedPorts(8086)
                .waitingFor(Wait.forHttp("/health").forPort(8086).withStartupTimeout(Duration.ofMinutes(2)));

        static {
            INFLUX.start();
        }
    }

    private InfluxdbSupport() {}

    static String url() {
        return "http://" + Server.INFLUX.getHost() + ":" + Server.INFLUX.getMappedPort(8086);
    }

    /** Settings of the test instance; the caller may change them before building a registry. */
    static InfluxdbInstance instance() {
        InfluxdbInstance instance = new InfluxdbInstance();
        instance.setUrl(url());
        instance.setToken(TOKEN);
        instance.setOrg(ORG);
        instance.setBucket(BUCKET);
        instance.setRequestTimeout(Duration.ofSeconds(30));
        return instance;
    }

    static InfluxdbRegistry registry() {
        return new InfluxdbRegistry(Map.of("default", instance()), 2000);
    }

    /** A measurement name no other test uses. */
    static String uniqueMeasurement() {
        return "m_" + UUID.randomUUID().toString().replace("-", "");
    }

    static Map<String, Object> in(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    static Map<String, Object> point(
            String measurement, Map<String, Object> tags, Map<String, Object> fields, Object timestamp) {
        Map<String, Object> point = in("measurement", measurement, "tags", tags, "fields", fields);
        if (timestamp != null) {
            point.put("timestamp", timestamp);
        }
        return point;
    }

    /** All points of a measurement, one row per field. */
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> rows(InfluxdbRegistry registry, String measurement) {
        Map<String, Object> result = registry.execute(
                InfluxdbOperation.QUERY,
                in(
                        "query",
                        "from(bucket: params.bucket) |> range(start: 1970-01-01T00:00:00Z)"
                                + " |> filter(fn: (r) => r._measurement == params.measurement)",
                        "params",
                        in("bucket", BUCKET, "measurement", measurement)));
        return (List<Map<String, Object>>) result.get("rows");
    }
}
