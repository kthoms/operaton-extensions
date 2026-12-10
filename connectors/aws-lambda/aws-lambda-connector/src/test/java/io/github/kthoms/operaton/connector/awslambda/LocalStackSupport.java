/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudwatchlogs.CloudWatchLogsClient;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.model.FunctionCode;
import software.amazon.awssdk.services.lambda.model.Runtime;

/**
 * One LocalStack (Lambda and CloudWatch Logs) container shared by all tests of the JVM, with the
 * test function deployed once. Its endpoint and the test credentials are also published as the
 * system properties {@code lambda.test.endpoint}, {@code lambda.test.accessKey} and {@code
 * lambda.test.secretKey}, which the engine configuration reads.
 */
final class LocalStackSupport {

    /** The name of the function that {@link #HANDLER} implements. */
    static final String FUNCTION = "operaton-test-function";

    /** What the function does is chosen by the {@code mode} of the event. */
    private static final String HANDLER = """
            import json
            import time

            class OrderRejected(Exception):
                pass

            def handler(event, context):
                mode = event.get("mode") if isinstance(event, dict) else None
                print("invoked mode=%s marker=%s" % (mode, event.get("marker") if isinstance(event, dict) else None))
                if mode == "fail":
                    raise ValueError("boom")
                if mode == "reject":
                    raise OrderRejected("order 4711 rejected")
                if mode == "errorPayload":
                    return {"errorType": "OrderRejected", "errorMessage": "returned, not raised"}
                if mode == "big":
                    return {"data": "x" * 5000}
                if mode == "context":
                    custom = context.client_context.custom if context.client_context else None
                    return {"custom": custom}
                if mode == "text":
                    return "plain text"
                if mode == "sleep":
                    time.sleep(event["seconds"])
                    return {"slept": event["seconds"]}
                return {"echo": event, "function": context.function_name, "version": context.function_version}
            """;

    static final LocalStackContainer CONTAINER =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:3.8")).withServices("lambda", "logs");

    static {
        CONTAINER.start();
        System.setProperty("lambda.test.endpoint", CONTAINER.getEndpoint().toString());
        System.setProperty("lambda.test.accessKey", CONTAINER.getAccessKey());
        System.setProperty("lambda.test.secretKey", CONTAINER.getSecretKey());
        try (LambdaClient admin = admin()) {
            admin.createFunction(b -> b.functionName(FUNCTION)
                    .runtime(Runtime.PYTHON3_12)
                    .handler("handler.handler")
                    .role("arn:aws:iam::000000000000:role/lambda-role")
                    .timeout(10)
                    .code(FunctionCode.builder()
                            .zipFile(SdkBytes.fromByteArray(zip("handler.py", HANDLER)))
                            .build()));
            admin.waiter().waitUntilFunctionActiveV2(b -> b.functionName(FUNCTION));
        }
    }

    private LocalStackSupport() {}

    /** Forces the class initialisation (starts the container and deploys the function). */
    static void ensureStarted() {
        // the static initializer did the work
    }

    static String endpoint() {
        return CONTAINER.getEndpoint().toString();
    }

    /** A client that bypasses the code under test, for arranging and asserting. */
    static LambdaClient admin() {
        return LambdaClient.builder()
                .endpointOverride(URI.create(endpoint()))
                .region(Region.of(CONTAINER.getRegion()))
                .credentialsProvider(credentials())
                .build();
    }

    static CloudWatchLogsClient logs() {
        return CloudWatchLogsClient.builder()
                .endpointOverride(URI.create(endpoint()))
                .region(Region.of(CONTAINER.getRegion()))
                .credentialsProvider(credentials())
                .build();
    }

    private static StaticCredentialsProvider credentials() {
        return StaticCredentialsProvider.create(
                AwsBasicCredentials.create(CONTAINER.getAccessKey(), CONTAINER.getSecretKey()));
    }

    private static byte[] zip(String name, String content) {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(name));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.finish();
            return bytes.toByteArray();
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Cannot build the function archive", e);
        }
    }
}
