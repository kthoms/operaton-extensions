/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.connector.awslambda.internal.LambdaInvokeAction;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The credential chain branches the README promises (a profile with {@code role_arn}, web identity)
 * need the SDK's {@code sts} module. A local server plays Lambda and STS (the global
 * {@code endpoint_url}, here the system property {@code aws.endpointUrl}, points the SDK's STS client
 * at it), so a missing module or a broken chain fails here and the credentials that signed the Lambda
 * request are the ones STS handed out.
 */
class LambdaCredentialChainTest {

    private static final String ASSUMED_KEY = "ASIAASSUMEDKEY1234";
    private static final String ASSUMED_SECRET = "assumed-Secret-Distinctive-5e4d3c2b";
    private static final String ASSUMED_TOKEN = "assumed-Token-Distinctive-0a1b2c3d";

    private static final String[] PROPERTIES = {
        "aws.configFile",
        "aws.sharedCredentialsFile",
        "aws.endpointUrl",
        "aws.roleArn",
        "aws.webIdentityTokenFile",
        "aws.roleSessionName",
        "aws.region"
    };

    private HttpServer server;
    private final List<String> stsRequests = new CopyOnWriteArrayList<>();
    private final List<Map<String, String>> lambdaRequests = new CopyOnWriteArrayList<>();
    private final Map<String, String> saved = new java.util.HashMap<>();
    private LambdaRegistry registry;

    @BeforeEach
    void startServer() throws IOException {
        for (String property : PROPERTIES) {
            saved.put(property, System.getProperty(property));
        }
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (registry != null) {
            registry.close();
        }
        server.stop(0);
        saved.forEach((property, value) -> {
            if (value == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, value);
            }
        });
    }

    private String endpoint() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        byte[] request = exchange.getRequestBody().readAllBytes();
        byte[] response;
        String contentType;
        if (path.startsWith("/2015-03-31/functions/")) {
            Map<String, String> headers = new java.util.HashMap<>();
            exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.get(0)));
            lambdaRequests.add(headers);
            response = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            contentType = "application/json";
        } else {
            String form = new String(request, StandardCharsets.UTF_8);
            stsRequests.add(form);
            String action =
                    form.contains("Action=AssumeRoleWithWebIdentity") ? "AssumeRoleWithWebIdentity" : "AssumeRole";
            response = ("<" + action + "Response xmlns=\"https://sts.amazonaws.com/doc/2011-06-15/\"><" + action
                            + "Result><Credentials><AccessKeyId>" + ASSUMED_KEY + "</AccessKeyId><SecretAccessKey>"
                            + ASSUMED_SECRET + "</SecretAccessKey><SessionToken>" + ASSUMED_TOKEN
                            + "</SessionToken><Expiration>2090-01-01T00:00:00Z</Expiration></Credentials>"
                            + "<AssumedRoleUser><AssumedRoleId>ID:session</AssumedRoleId>"
                            + "<Arn>arn:aws:sts::123456789012:assumed-role/target/session</Arn></AssumedRoleUser></"
                            + action + "Result><ResponseMetadata><RequestId>r1</RequestId></ResponseMetadata></"
                            + action + "Response>")
                    .getBytes(StandardCharsets.UTF_8);
            contentType = "text/xml";
        }
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.getResponseHeaders().add("x-amzn-RequestId", "req");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }

    private LambdaRegistry connectWith(LambdaConfig config) {
        config.setEndpoint(endpoint());
        config.setRegion("us-east-1");
        registry = new LambdaRegistry(Map.of("chain", config), null);
        return registry;
    }

    private void assertSignedWithTheAssumedRole() {
        assertThat(stsRequests).hasSize(1);
        assertThat(lambdaRequests).hasSize(1);
        Map<String, String> headers = lambdaRequests.get(0);
        assertThat(headers.get("authorization")).contains("Credential=" + ASSUMED_KEY + "/");
        assertThat(headers.get("x-amz-security-token")).isEqualTo(ASSUMED_TOKEN);
    }

    @Test
    void aProfileWithRoleArnAssumesTheRoleThroughSts(@TempDir Path dir) throws IOException {
        Path config = dir.resolve("config");
        Path credentials = dir.resolve("credentials");
        Files.writeString(
                config,
                "[profile target]\nrole_arn = arn:aws:iam::123456789012:role/target\nsource_profile = base\n"
                        + "region = us-east-1\n[profile base]\nregion = us-east-1\n");
        Files.writeString(
                credentials, "[base]\naws_access_key_id = AKIABASEKEY0000\naws_secret_access_key = base-secret\n");
        System.setProperty("aws.configFile", config.toString());
        System.setProperty("aws.sharedCredentialsFile", credentials.toString());
        System.setProperty("aws.endpointUrl", endpoint());
        LambdaConfig lambda = new LambdaConfig();
        lambda.setProfile("target");

        LambdaInvokeAction.execute(connectWith(lambda), Map.of("functionName", "fn", "payload", "{}"));

        assertSignedWithTheAssumedRole();
        assertThat(stsRequests.get(0))
                .contains("Action=AssumeRole")
                .contains("RoleArn=arn%3Aaws%3Aiam%3A%3A123456789012%3Arole%2Ftarget");
    }

    /**
     * The web identity provider of the default chain loads the SDK's {@code sts} support when it is
     * built and throws without it. Resolving credentials would call the live STS (the SDK's web
     * identity client ignores {@code aws.endpointUrl}), so the test stops at building the provider.
     */
    @Test
    void theWebIdentityProviderCanBeBuiltBecauseTheStsModuleIsPresent(@TempDir Path dir) throws IOException {
        Path token = dir.resolve("token");
        Files.writeString(token, "web-identity-jwt");
        System.setProperty("aws.roleArn", "arn:aws:iam::123456789012:role/target");
        System.setProperty("aws.webIdentityTokenFile", token.toString());
        System.setProperty("aws.roleSessionName", "session");
        System.setProperty("aws.region", "us-east-1");

        try (var provider = software.amazon.awssdk.auth.credentials.WebIdentityTokenFileCredentialsProvider.create()) {
            assertThat(provider).isNotNull();
        }
    }

    @Test
    void theSdkModulesBehindTheDocumentedCredentialSourcesAreOnTheClasspath() throws ClassNotFoundException {
        for (String type : List.of(
                "software.amazon.awssdk.services.sts.StsClient",
                "software.amazon.awssdk.services.sso.SsoClient",
                "software.amazon.awssdk.services.ssooidc.SsoOidcClient")) {
            assertThat(Class.forName(type)).isNotNull();
        }
    }
}
