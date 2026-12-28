/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.client.javarest.model.VariableValueDto;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

/** The client needs only {@code java.base}, {@code java.net.http} and {@code java.logging}: it runs in a small jlink image. */
class SmallRuntimeTest {

    /** Runs in a JVM that has only the modules above (no {@code java.sql}, no {@code java.xml}). */
    public static final class Main {
        public static void main(String[] args) throws Exception {
            if (!ModuleLayer.boot().findModule("java.sql").isEmpty()
                    || !ModuleLayer.boot().findModule("java.xml").isEmpty()) {
                throw new AssertionError("the runtime has more modules than the test asked for");
            }
            ApiClient client = OperatonClientConfig.builder()
                    .baseUrl("http://localhost:1/engine-rest")
                    .build()
                    .apiClient();
            OffsetDateTime date = OffsetDateTime.parse("2031-02-03T13:42:42.123456+05:30");
            String query = ApiClient.valueToString(date);
            String body = new String(
                    HttpExchange.jsonBody(
                            client, new VariableValueDto().type("Date").value(date)),
                    StandardCharsets.UTF_8);
            String text = ApiClient.valueToString("text") + ApiClient.valueToString(1) + ApiClient.valueToString(true);
            try {
                ApiClient.valueToString(java.time.LocalDateTime.now());
                throw new AssertionError("a date without a zone was accepted");
            } catch (ApiException expected) {
                // refused as in a full runtime
            }
            System.out.println(query + "|" + body.contains("2031-02-03T13:42:42.123+0530") + "|" + text);
        }
    }

    @Test
    void datesAndParametersWorkInARuntimeWithoutTheModulesJavaSqlAndJavaXml() throws Exception {
        String java = ProcessHandle.current().info().command().orElseThrow();
        Process process = new ProcessBuilder(
                        java,
                        "--limit-modules",
                        "java.base,java.net.http,java.logging",
                        "-cp",
                        System.getProperty("java.class.path"),
                        Main.class.getName())
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as(output).isZero();
        assertThat(output.strip()).isEqualTo("2031-02-03T13:42:42.123+0530|true|text1true");
    }
}
