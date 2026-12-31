/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.operaton.spin.Spin;
import org.operaton.spin.json.SpinJsonNode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.HttpWaitStrategy;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/**
 * Real Solr servers in standalone mode shared by the integration tests of the JVM: one open, one with basic
 * authentication. Each has the collections {@value #COLLECTION} and {@value #OTHER} (the {@code _default} configset:
 * schemaless, unique key {@code id}, auto soft commit every 3 s). The image is {@value #DEFAULT_IMAGE} unless
 * {@code -Dsolr.image=...} says otherwise (the build runs the tests once per claimed Solr line). Data lives in memory
 * ({@code tmpfs}); the containers are stopped by Testcontainers' resource reaper when the JVM exits.
 *
 * <p>An independent helper (the JDK's HTTP client and Solr's JSON answers read with Spin, not SolrJ) looks at what the
 * connector wrote.
 */
final class SolrSupport {

    static final String DEFAULT_IMAGE = "solr:10.1.0-slim";
    static final String IMAGE = System.getProperty("solr.image", DEFAULT_IMAGE);
    static final String COLLECTION = "documents";
    static final String OTHER = "archive";

    /** Throwaway credentials of the secured server, generated per run. */
    static final String USER = "operaton";

    static final String PASSWORD = "pw-" + UUID.randomUUID();

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private SolrSupport() {}

    /** Created on first use, so tests that do not need Solr never touch Docker. */
    private static final class Open {
        static final GenericContainer<?> SOLR = container(false);
    }

    private static final class Secured {
        static final GenericContainer<?> SOLR = container(true);
    }

    @SuppressWarnings("resource")
    private static GenericContainer<?> container(boolean secured) {
        String security = secured ? "cp /opt/operaton/security.json /var/solr/data/security.json && " : "";
        GenericContainer<?> container = new GenericContainer<>(IMAGE)
                .withExposedPorts(8983)
                .withEnv("SOLR_HEAP", "512m")
                .withEnv("SOLR_ULIMIT_CHECKS", "false")
                // data in memory: nothing is written to the container layer or to a volume
                .withTmpFs(Map.of("/var/solr", "rw,size=512m,uid=8983,gid=8983"))
                .withCommand(
                        "bash",
                        "-c",
                        // standalone ("user-managed") mode with two cores, as the image's solr-precreate does
                        "init-var-solr && " + security + "precreate-core " + COLLECTION + " && precreate-core " + OTHER
                                + " && exec solr-fg --user-managed");
        HttpWaitStrategy ready =
                Wait.forHttp("/solr/" + OTHER + "/admin/ping").forPort(8983).forStatusCode(200);
        if (secured) {
            ready.withBasicCredentials(USER, PASSWORD);
        }
        container.waitingFor(ready.withStartupTimeout(Duration.ofMinutes(3)));
        if (secured) {
            container.withCopyToContainer(Transferable.of(securityJson()), "/opt/operaton/security.json");
        }
        return container;
    }

    /** security.json with basic authentication for {@link #USER}, every request authenticated. */
    private static String securityJson() {
        byte[] salt = new byte[32];
        new SecureRandom().nextBytes(salt);
        String hash;
        try {
            // Solr's Sha256AuthenticationProvider: sha256(sha256(salt + password)), base64, then the base64 salt
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(salt);
            byte[] once = digest.digest(PASSWORD.getBytes(StandardCharsets.UTF_8));
            digest.reset();
            byte[] twice = digest.digest(once);
            hash = Base64.getEncoder().encodeToString(twice) + " "
                    + Base64.getEncoder().encodeToString(salt);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        return "{\"authentication\":{\"blockUnknown\":true,\"class\":\"solr.BasicAuthPlugin\",\"credentials\":{\""
                + USER + "\":\"" + hash + "\"}},\"authorization\":{\"class\":\"solr.RuleBasedAuthorizationPlugin\","
                + "\"permissions\":[{\"name\":\"all\",\"role\":\"admin\"}],\"user-role\":{\"" + USER
                + "\":\"admin\"}}}";
    }

    private static synchronized String start(GenericContainer<?> container) {
        if (!container.isRunning()) {
            container.start();
        }
        return "http://" + container.getHost() + ":" + container.getMappedPort(8983) + "/solr";
    }

    /** The base URL of the open server; starts it on first use. */
    static String url() {
        return start(Open.SOLR);
    }

    /** The base URL of the server with basic authentication; starts it on first use. */
    static String securedUrl() {
        return start(Secured.SOLR);
    }

    /** Connection settings for the open server, collection {@value #COLLECTION}, soft commit with every write. */
    static SolrConnectionProperties properties() {
        SolrConnectionProperties p = new SolrConnectionProperties();
        p.setBaseUrl(url());
        p.setCollection(COLLECTION);
        p.setCommit(CommitPolicy.SOFT);
        return p;
    }

    /** A fresh id prefix, so that tests never see each other's documents. */
    static String uniquePrefix() {
        return "t" + UUID.randomUUID().toString().replace("-", "").substring(0, 12) + "-";
    }

    static Map<String, Object> in(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    /** Runs a query straight against Solr ({@code wt=json}, after a soft commit) and returns its answer. */
    static SpinJsonNode select(String collection, String query) {
        get(collection, "/update?commit=true&softCommit=true&wt=json");
        return get(
                collection,
                "/select?wt=json&rows=100&fl=*,_version_&q=" + URLEncoder.encode(query, StandardCharsets.UTF_8));
    }

    /** How many documents match, after a soft commit. */
    static long count(String collection, String query) {
        return select(collection, query)
                .prop("response")
                .prop("numFound")
                .numberValue()
                .longValue();
    }

    /** How many documents match right now, without committing. */
    static long visibleCount(String collection, String query) {
        return get(collection, "/select?wt=json&rows=0&q=" + URLEncoder.encode(query, StandardCharsets.UTF_8))
                .prop("response")
                .prop("numFound")
                .numberValue()
                .longValue();
    }

    /** The stored document with the id, or null. */
    static SpinJsonNode document(String collection, String id) {
        SpinJsonNode docs =
                select(collection, "id:\"" + id + "\"").prop("response").prop("docs");
        return docs.elements().isEmpty() ? null : docs.elements().get(0);
    }

    private static SpinJsonNode get(String collection, String pathAndQuery) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url() + "/" + collection + pathAndQuery))
                    .GET()
                    .build();
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException(pathAndQuery + " -> " + response.statusCode() + " " + response.body());
            }
            return Spin.JSON(response.body());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
