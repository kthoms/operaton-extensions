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
        // the old generated code wrote every file answer to a temporary file "download*.tmp"; look for the files only
        // this code made
        Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
        java.util.function.Supplier<java.util.Set<String>> downloads = () -> {
            try (var files = Files.list(tmp)) {
                return files.map(f -> f.getFileName().toString())
                        .filter(n -> n.matches("(download|openapi|operaton).*\\.tmp"))
                        .collect(java.util.stream.Collectors.toSet());
            } catch (java.io.IOException e) {
                throw new IllegalStateException("cannot list " + tmp, e);
            }
        };
        var before = downloads.get();
        stub.answering(StubServer.Response.of(200, "application/octet-stream", allByteValuesTwice()));
        BinaryContent content = new ProcessInstanceApi(stub.apiClient()).getProcessInstanceVariableBinary("p1", "v");

        assertThat(downloads.get()).isEqualTo(before);
        // and the type has no file or path in it
        for (var field : BinaryContent.class.getDeclaredFields()) {
            assertThat(field.getType()).isNotIn(java.io.File.class, Path.class);
        }
        assertThat(content.getBytes()).isEqualTo(allByteValuesTwice());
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
                        .data(BinaryContent.of("größe (1) 'x'.bpmn", bytes))
                        .build());

        StubServer.Request request = stub.last();
        assertThat(request.header("Content-Type")).startsWith("multipart/form-data; boundary=");
        String boundary = request.header("Content-Type").substring("multipart/form-data; boundary=".length());
        String raw = new String(request.body(), StandardCharsets.ISO_8859_1);
        assertThat(raw).startsWith("--" + boundary + "\r\n").endsWith("--" + boundary + "--\r\n");
        assertThat(raw).contains("Content-Disposition: form-data; name=\"deployment-name\"\r\n\r\nn\r\n");
        assertThat(raw).contains("Content-Disposition: form-data; name=\"tenant-id\"\r\n\r\nt\r\n");
        String utf8Name =
                new String("größe (1) 'x'.bpmn".getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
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

    @Test
    void aFileNameThatCannotBeSentUnchangedIsRefusedWhereverItComesFrom() {
        for (String name : java.util.List.of("a\"b", "a\rb", "a\nb", "a\tb", "a\u007fb")) {
            assertThatThrownBy(() -> BinaryContent.of(name, new byte[0]))
                    .as(name)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        // a name read from an answer (filename*= with a quote) is checked again when it is uploaded
        java.net.http.HttpHeaders headers = java.net.http.HttpHeaders.of(
                java.util.Map.of(
                        "Content-Disposition", java.util.List.of("attachment; filename*=UTF-8''a%22b.txt"),
                        "Content-Type", java.util.List.of("text/plain")),
                (k, v) -> true);
        BinaryContent read = BinaryContent.fromResponse(headers, new byte[] {1});
        assertThatThrownBy(() -> new MultipartFormData().addFile("data", read))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("double quote");
        // spaces, umlauts and apostrophes are written as they are, in UTF-8
        MultipartFormData form =
                new MultipartFormData().addFile("data", BinaryContent.of("größe 'x'.txt", new byte[] {1}));
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        form.publisher().subscribe(new java.util.concurrent.Flow.Subscriber<>() {
            public void onSubscribe(java.util.concurrent.Flow.Subscription s) {
                s.request(Long.MAX_VALUE);
            }

            public void onNext(java.nio.ByteBuffer b) {
                byte[] bytes = new byte[b.remaining()];
                b.get(bytes);
                out.writeBytes(bytes);
            }

            public void onError(Throwable t) {
                throw new AssertionError(t);
            }

            public void onComplete() {}
        });
        assertThat(out.toString(java.nio.charset.StandardCharsets.UTF_8)).contains("filename=\"größe 'x'.txt\"");
    }

    @Test
    void whiteSpaceInAFileNameMeansAsciiWhiteSpaceAsTheEngineSeesIt() {
        // an encoded word with a no-break space inside is still one for the engine
        for (String name : java.util.List.of(
                "=?UTF-8?Q?a\u00a0b?=", "x =?UTF-8?Q?a\u00a0b?=", "=?UTF-8?Q?a\u3000b?=.txt", "=?UTF-8?B?\u00a0?=")) {
            assertThatThrownBy(() -> BinaryContent.of(name, new byte[0]))
                    .as(name)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("encoded word");
        }
        // the engine keeps a name that starts or ends with, or only has, a no-break or ideographic space: not refused
        for (String name :
                java.util.List.of("\u00a0a.txt", "a.txt\u00a0", "\u3000a.txt", "a.txt\u3000", "\u00a0", "\u3000")) {
            assertThat(BinaryContent.of(name, new byte[] {1}).getFileName())
                    .as(name)
                    .isEqualTo(name);
        }
        // ASCII space at the ends and blank names are still refused
        for (String name : java.util.List.of(" a.txt", "a.txt ", " ", "\t ", "")) {
            assertThatThrownBy(() -> BinaryContent.of(name, new byte[0]))
                    .as(name)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
