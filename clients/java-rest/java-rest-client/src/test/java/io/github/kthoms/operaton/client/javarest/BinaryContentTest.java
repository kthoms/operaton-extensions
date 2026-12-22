/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.client.javarest.api.DeploymentApi;
import io.github.kthoms.operaton.client.javarest.api.JobApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessInstanceApi;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Binary answers arrive byte for byte, text answers as text, and an upload keeps the file name (CLI-12). */
class BinaryContentTest {

    private StubServer stub;

    @BeforeEach
    void start() {
        stub = new StubServer();
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    private static byte[] allByteValuesTwice() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < 256; i++) {
                out.write(i);
            }
        }
        return out.toByteArray();
    }

    @Test
    void aBinaryAnswerArrivesByteForByteWithItsFileNameAndType() throws Exception {
        byte[] bytes = allByteValuesTwice();
        stub.answering(new StubServer.Response(
                200,
                Map.of(
                        "Content-Type",
                        "application/octet-stream",
                        "Content-Disposition",
                        "attachment; filename=\"my file.bin\""),
                bytes,
                0));

        BinaryContent content = new ProcessInstanceApi(stub.apiClient()).getProcessInstanceVariableBinary("p1", "v");

        assertThat(content.getBytes()).isEqualTo(bytes);
        assertThat(content.size()).isEqualTo(bytes.length);
        assertThat(content.getFileName()).isEqualTo("my file.bin");
        assertThat(content.getContentType()).isEqualTo("application/octet-stream");
        assertThat(stub.last().header("Accept")).contains("application/octet-stream");
    }

    @Test
    void anAnswerWithoutContentDispositionHasNoFileName() throws Exception {
        stub.answering(StubServer.Response.of(200, "application/octet-stream", new byte[] {1, 2, 3}));

        BinaryContent content = new ProcessInstanceApi(stub.apiClient()).getProcessInstanceVariableBinary("p1", "v");

        assertThat(content.getFileName()).isNull();
        assertThat(content.getBytes()).containsExactly(1, 2, 3);
    }

    @Test
    void nothingIsWrittenToTheDisk() throws Exception {
        Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
        long before;
        try (var files = Files.list(tmp)) {
            before = files.count();
        }
        stub.answering(StubServer.Response.of(200, "application/octet-stream", allByteValuesTwice()));
        new ProcessInstanceApi(stub.apiClient()).getProcessInstanceVariableBinary("p1", "v");
        long after;
        try (var files = Files.list(tmp)) {
            after = files.count();
        }
        assertThat(after).isEqualTo(before);
    }

    @Test
    void aTextAnswerIsDecodedAsUtf8EvenWithoutACharset() throws Exception {
        String trace = "java.lang.RuntimeException: Größe ✓\n\tat x.Y(Y.java:1)";
        stub.answering(StubServer.Response.of(200, "text/plain", trace.getBytes(StandardCharsets.UTF_8)));

        assertThat(new JobApi(stub.apiClient()).getStacktrace("j1")).isEqualTo(trace);
    }

    @Test
    void aTextAnswerHonoursTheCharsetOfItsContentType() throws Exception {
        String trace = "Größe";
        stub.answering(StubServer.Response.of(
                200, "text/plain;charset=ISO-8859-1", trace.getBytes(StandardCharsets.ISO_8859_1)));

        assertThat(new JobApi(stub.apiClient()).getStacktrace("j1")).isEqualTo(trace);
    }

    @Test
    void aTextAnswerWithAnotherContentTypeIsStillText() throws Exception {
        stub.answering(StubServer.Response.of(200, "application/json", "plain text".getBytes(StandardCharsets.UTF_8)));

        assertThat(new JobApi(stub.apiClient()).getStacktrace("j1")).isEqualTo("plain text");
    }

    @Test
    void fileNamesOfContentDispositionAreReadInAllForms() {
        java.net.http.HttpHeaders quoted = java.net.http.HttpHeaders.of(
                Map.of("Content-Disposition", java.util.List.of("attachment; filename=\"a \\\"b\\\".bin\"")),
                (a, b) -> true);
        java.net.http.HttpHeaders token = java.net.http.HttpHeaders.of(
                Map.of("Content-Disposition", java.util.List.of("attachment; filename=plain.bin")), (a, b) -> true);
        java.net.http.HttpHeaders star = java.net.http.HttpHeaders.of(
                Map.of(
                        "Content-Disposition",
                        java.util.List.of(
                                "attachment; filename=\"fallback.bin\"; filename*=UTF-8''gr%C3%B6%C3%9Fe%20x.bin")),
                (a, b) -> true);

        assertThat(BinaryContent.fromResponse(quoted, new byte[0]).getFileName())
                .isEqualTo("a \"b\".bin");
        assertThat(BinaryContent.fromResponse(token, new byte[0]).getFileName()).isEqualTo("plain.bin");
        assertThat(BinaryContent.fromResponse(star, new byte[0]).getFileName()).isEqualTo("größe x.bin");
    }

    @Test
    void anUploadFromMemoryKeepsTheFileNameAndTheBytes() throws Exception {
        byte[] bytes = allByteValuesTwice();
        stub.answering(StubServer.Response.json(200, "{\"id\":\"d1\"}"));

        new DeploymentApi(stub.apiClient())
                .createDeployment(DeploymentApi.APICreateDeploymentRequest.newBuilder()
                        .deploymentName("n")
                        .tenantId("t")
                        .data(BinaryContent.of("größe \"1\".bpmn", bytes))
                        .build());

        StubServer.Request request = stub.last();
        assertThat(request.header("Content-Type")).startsWith("multipart/form-data; boundary=");
        String boundary = request.header("Content-Type").substring("multipart/form-data; boundary=".length());
        String raw = new String(request.body(), StandardCharsets.ISO_8859_1);
        assertThat(raw).startsWith("--" + boundary + "\r\n").endsWith("--" + boundary + "--\r\n");
        assertThat(raw).contains("Content-Disposition: form-data; name=\"deployment-name\"\r\n\r\nn\r\n");
        assertThat(raw).contains("Content-Disposition: form-data; name=\"tenant-id\"\r\n\r\nt\r\n");
        String utf8Name =
                new String("größe %221%22.bpmn".getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
        assertThat(raw)
                .contains("name=\"data\"; filename=\"" + utf8Name
                        + "\"\r\nContent-Type: application/octet-stream\r\n\r\n");
        String header = "Content-Type: application/octet-stream\r\n\r\n";
        int start = raw.indexOf(header) + header.length();
        byte[] sent = java.util.Arrays.copyOfRange(request.body(), start, start + bytes.length);
        assertThat(sent).isEqualTo(bytes);
        assertThat(raw.substring(start + bytes.length)).isEqualTo("\r\n--" + boundary + "--\r\n");
    }

    @Test
    void anUploadFromAFileKeepsTheNameOfTheFile(@TempDir Path dir) throws Exception {
        Path file = Files.writeString(dir.resolve("order-process.bpmn"), "<definitions/>");
        stub.answering(StubServer.Response.json(200, "{\"id\":\"d1\"}"));

        new DeploymentApi(stub.apiClient())
                .createDeployment(DeploymentApi.APICreateDeploymentRequest.newBuilder()
                        .data(BinaryContent.fromPath(file))
                        .build());

        assertThat(stub.last().bodyText())
                .contains("name=\"data\"; filename=\"order-process.bpmn\"")
                .contains("\r\n\r\n<definitions/>\r\n--");
    }

    @Test
    void anUploadNeedsAFileName() {
        assertThatThrownBy(() -> BinaryContent.of(" ", new byte[0])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BinaryContent.of(null, new byte[0])).isInstanceOf(NullPointerException.class);
    }

    @Test
    void theBytesCannotBeChangedAfterwards() {
        byte[] bytes = {1, 2, 3};
        BinaryContent content = BinaryContent.of("a.bin", bytes);
        bytes[0] = 9;
        content.getBytes()[1] = 9;

        assertThat(content.getBytes()).containsExactly(1, 2, 3);
        assertThat(content)
                .isEqualTo(BinaryContent.of("a.bin", new byte[] {1, 2, 3}))
                .hasToString("BinaryContent[fileName=a.bin, contentType=null, size=3]");
    }
}
