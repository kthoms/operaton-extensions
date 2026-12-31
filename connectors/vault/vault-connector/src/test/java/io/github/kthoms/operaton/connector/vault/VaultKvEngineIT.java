/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static io.github.kthoms.operaton.connector.vault.EngineSupport.inputs;
import static io.github.kthoms.operaton.connector.vault.EngineSupport.outputs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The KV version 2 connectors from BPMN in an embedded engine (H2, history level full) against a real
 * Vault: read into a transient variable (never stored), write, check-and-set, delete, and their
 * failures.
 */
@Testcontainers
class VaultKvEngineIT {

    static final String API_TOKEN = "provider-api-token-0815";

    @Container
    static VaultContainer vault = VaultContainer.vault();

    static final Recorder RECORDER = new Recorder();

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                VaultConnectorPlugin plugin = new VaultConnectorPlugin();
                plugin.setConnections(Map.of("default", vault.rootConnection()));
                configuration.setBeans(Map.of("recorder", RECORDER));
                configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(plugin);
            })
            .build();

    final EngineSupport support = new EngineSupport(engine);

    @BeforeEach
    void clear() {
        RECORDER.values.clear();
    }

    @Test
    void readsASecretIntoATransientMapThatTheNextTaskUses() {
        vault.put("kyc/provider", Map.of("apiToken", API_TOKEN, "region", "eu", "port", 8443));
        support.deploy(Processes.process("read-all")
                .connector(
                        "vault-kv-read",
                        inputs("path", "kyc/provider", "resultVariable", "provider"),
                        outputs("providerVersion", "${version}"))
                .expression("${recorder.record(provider.apiToken)}")
                .expression("${recorder.record(provider.port)}"));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("read-all");

        support.assertEnded(instance);
        assertThat(RECORDER.values).containsExactly(API_TOKEN, 8443);
        assertThat(support.historic(instance, "providerVersion")).isEqualTo(1);
        assertThat(support.historic(instance, "provider")).isNull();
        assertThat(Database.cellsContaining(engine.getProcessEngine(), API_TOKEN))
                .isEmpty();
    }

    @Test
    void readsOneFieldAndAnOlderVersion() {
        vault.put("versions", Map.of("password", "first-password", "nested", Map.of("a", 1)));
        vault.put("versions", Map.of("password", "second-password", "enabled", true));
        support.deploy(Processes.process("read-field")
                .connector(
                        "vault-kv-read",
                        inputs("path", "versions", "field", "password", "resultVariable", "current"),
                        outputs("currentVersion", "${version}"))
                .connector(
                        "vault-kv-read",
                        inputs("path", "versions", "field", "password", "version", "1", "resultVariable", "previous"),
                        outputs("previousVersion", "${version}"))
                .connector(
                        "vault-kv-read",
                        inputs("path", "versions", "field", "nested", "version", 1, "resultVariable", "nested"),
                        outputs())
                .connector(
                        "vault-kv-read",
                        inputs("path", "versions", "field", "enabled", "resultVariable", "enabled"),
                        outputs())
                .expression("${recorder.record(current)}")
                .expression("${recorder.record(previous)}")
                .expression("${recorder.record(nested.a)}")
                .expression("${recorder.record(enabled)}"));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("read-field");

        assertThat(RECORDER.values).containsExactly("second-password", "first-password", 1, true);
        assertThat(support.historic(instance, "currentVersion")).isEqualTo(2);
        assertThat(support.historic(instance, "previousVersion")).isEqualTo(1);
        assertThat(Database.cellsContaining(engine.getProcessEngine(), "-password"))
                .isEmpty();
    }

    @Test
    void writesAMapAndAJsonTextAndReturnsTheVersion() {
        Map<String, Object> first = support.call(
                VaultOperation.KV_WRITE,
                inputs("path", "customers/c-1", "data", Map.of("iban", "DE89370400440532013000")),
                "version");
        Map<String, Object> second = support.call(
                VaultOperation.KV_WRITE,
                inputs("path", "customers/c-1", "data", "{\"iban\":\"DE02120300000000202051\",\"tags\":[\"a\",1]}"),
                "version");

        assertThat(first.get("version")).isEqualTo(1);
        assertThat(second.get("version")).isEqualTo(2);
        assertThat(vault.read("customers/c-1").path("iban").asText()).isEqualTo("DE02120300000000202051");
        assertThat(vault.read("customers/c-1").path("tags").toString()).isEqualTo("[\"a\",1]");
    }

    @Test
    void checkAndSetWritesOnlyOnTheExpectedVersion() {
        assertThat(support.call(
                                VaultOperation.KV_WRITE,
                                inputs("path", "cas/new", "data", Map.of("v", "1"), "cas", "0"),
                                "version")
                        .get("version"))
                .isEqualTo(1);
        assertThat(support.call(
                                VaultOperation.KV_WRITE,
                                inputs("path", "cas/new", "data", Map.of("v", "2"), "cas", "1"),
                                "version")
                        .get("version"))
                .isEqualTo(2);

        assertThatThrownBy(() -> support.call(
                        VaultOperation.KV_WRITE, inputs("path", "cas/new", "data", Map.of("v", "lost"), "cas", "1")))
                .isInstanceOfSatisfying(
                        VaultCasMismatchException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(400))
                .hasMessage("Vault KV write of 'secret/cas/new' (connection 'default') failed with HTTP 400:"
                        + " check-and-set parameter did not match the current version (check-and-set: the secret has"
                        + " another current version; if an earlier attempt of this call was applied and only its"
                        + " answer was lost, that attempt wrote it; otherwise this write changed nothing)");
        assertThat(vault.read("cas/new").path("v").asText()).isEqualTo("2");
    }

    @Test
    void anEmptyGuardIsRefusedInsteadOfDroppedSilently() {
        vault.put("guard/s", Map.of("v", "1"));
        vault.put("guard/s", Map.of("v", "2"));

        for (Object empty : new Object[] {"", "  "}) {
            assertThatThrownBy(() -> support.call(
                            VaultOperation.KV_WRITE, inputs("path", "guard/s", "data", Map.of("v", "x"), "cas", empty)))
                    .isInstanceOf(VaultConnectorException.class)
                    .hasMessageContaining("vault-kv-write: input 'cas' is given but empty");
            assertThatThrownBy(() -> support.call(VaultOperation.KV_DELETE, inputs("path", "guard/s", "cas", empty)))
                    .isInstanceOf(VaultConnectorException.class)
                    .hasMessageContaining("vault-kv-delete: input 'cas' is given but empty");
            assertThatThrownBy(
                            () -> support.call(VaultOperation.KV_DELETE, inputs("path", "guard/s", "versions", empty)))
                    .isInstanceOf(VaultConnectorException.class)
                    .hasMessageContaining("vault-kv-delete: input 'versions' is given but empty");
            assertThatThrownBy(() -> support.call(
                            VaultOperation.KV_WRITE,
                            inputs(
                                    "path",
                                    "guard/s",
                                    "data",
                                    Map.of("v", "x"),
                                    "cas",
                                    "2",
                                    "casMismatchErrorCode",
                                    empty)))
                    .isInstanceOf(VaultConnectorException.class)
                    .hasMessageContaining("input 'casMismatchErrorCode' is given but empty");
        }

        // nothing was written or deleted by any of them
        assertThat(vault.read("guard/s").path("v").asText()).isEqualTo("2");
    }

    @Test
    void deletingTheLatestVersionAgainDeletesNothingMore() {
        vault.put("del/again", Map.of("v", "1"));
        vault.put("del/again", Map.of("v", "2"));

        support.call(VaultOperation.KV_DELETE, inputs("path", "del/again"));
        support.call(VaultOperation.KV_DELETE, inputs("path", "del/again"));

        // the README says so: a repeat is a no-op, version 1 is not touched
        assertThat(vault.metadata("del/again")
                        .path("versions")
                        .path("1")
                        .path("deletion_time")
                        .asText())
                .isEmpty();
        assertThat(vault.metadata("del/again")
                        .path("versions")
                        .path("2")
                        .path("deletion_time")
                        .asText())
                .isNotEmpty();
        assertThat(vault.metadata("del/again").path("current_version").asInt()).isEqualTo(2);
    }

    @Test
    void aCheckAndSetMismatchCanBeABpmnError() {
        vault.put("cas/modelled", Map.of("v", "1"));
        support.deploy(Processes.process("cas-bpmn")
                .connector(
                        "vault-kv-write",
                        inputs(
                                "path",
                                "cas/modelled",
                                "data",
                                Map.of("v", "2"),
                                "cas",
                                "0",
                                "casMismatchErrorCode",
                                "CONCURRENT_UPDATE"),
                        outputs(),
                        false,
                        "CONCURRENT_UPDATE"));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("cas-bpmn");

        assertThat(support.endedActivities(instance)).contains("caught").doesNotContain("end");
        assertThat(vault.read("cas/modelled").path("v").asText()).isEqualTo("1");
    }

    @Test
    void deletesTheLatestOrTheGivenVersions() {
        vault.put("del/latest", Map.of("v", "1"));
        vault.put("del/latest", Map.of("v", "2"));
        support.call(VaultOperation.KV_DELETE, inputs("path", "del/latest"));
        assertThat(vault.read("del/latest")).isNull();
        assertThat(vault.metadata("del/latest")
                        .path("versions")
                        .path("1")
                        .path("deletion_time")
                        .asText())
                .isEmpty();

        vault.put("del/versions", Map.of("v", "1"));
        vault.put("del/versions", Map.of("v", "2"));
        vault.put("del/versions", Map.of("v", "3"));
        support.call(VaultOperation.KV_DELETE, inputs("path", "del/versions", "versions", List.of("1", "2")));
        support.call(VaultOperation.KV_DELETE, inputs("path", "del/versions", "versions", "[3]"));
        assertThat(vault.metadata("del/versions")
                        .path("versions")
                        .path("1")
                        .path("deletion_time")
                        .asText())
                .isNotEmpty();
        assertThat(vault.metadata("del/versions")
                        .path("versions")
                        .path("2")
                        .path("deletion_time")
                        .asText())
                .isNotEmpty();
        assertThat(vault.read("del/versions")).isNull();
    }

    @Test
    void checkAndSetDeleteRemovesOnlyTheVersionThatWasSeen() {
        vault.put("del/cas", Map.of("v", "1"));
        vault.put("del/cas", Map.of("v", "2"));

        assertThatThrownBy(() -> support.call(VaultOperation.KV_DELETE, inputs("path", "del/cas", "cas", "1")))
                .isInstanceOf(VaultCasMismatchException.class)
                .hasMessage("Vault KV delete of 'secret/del/cas' (connection 'default') failed with HTTP 400:"
                        + " check-and-set version 1 is not the current version 2 (check-and-set: the secret has"
                        + " another current version; nothing was changed)");
        assertThat(vault.read("del/cas").path("v").asText()).isEqualTo("2");

        support.call(VaultOperation.KV_DELETE, inputs("path", "del/cas", "cas", 2));
        assertThat(vault.read("del/cas")).isNull();
        assertThat(vault.metadata("del/cas")
                        .path("versions")
                        .path("1")
                        .path("deletion_time")
                        .asText())
                .isEmpty();
    }

    @Test
    void aStaleCheckAndSetDeleteCanBeABpmnError() {
        vault.put("del/modelled", Map.of("v", "1"));
        vault.put("del/modelled", Map.of("v", "2"));
        support.deploy(Processes.process("del-bpmn")
                .connector(
                        "vault-kv-delete",
                        inputs("path", "del/modelled", "cas", "1", "casMismatchErrorCode", "STALE"),
                        outputs(),
                        false,
                        "STALE"));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("del-bpmn");

        assertThat(support.endedActivities(instance)).contains("caught");
        assertThat(vault.read("del/modelled").path("v").asText()).isEqualTo("2");
    }

    @Test
    void aMissingSecretFailsLoudly() {
        assertThatThrownBy(() ->
                        support.call(VaultOperation.KV_READ, inputs("path", "nothing/here", "resultVariable", "x")))
                .isInstanceOfSatisfying(
                        VaultApiException.class, e -> assertThat(e.getStatus()).isEqualTo(404))
                .hasMessage("Vault KV read of 'secret/nothing/here' (connection 'default') failed with HTTP 404 (no"
                        + " secret at this path, or its latest version is deleted)");
        vault.put("deleted", Map.of("v", "1"));
        support.call(VaultOperation.KV_DELETE, inputs("path", "deleted"));
        assertThatThrownBy(() -> support.call(
                        VaultOperation.KV_READ, inputs("path", "deleted", "version", "1", "resultVariable", "x")))
                .hasMessage("Vault KV read of 'secret/deleted' (connection 'default') failed with HTTP 404 (no version"
                        + " 1 at this path, or it is deleted)");
        vault.put("fields", Map.of("a", "1"));
        assertThatThrownBy(() -> support.call(
                        VaultOperation.KV_READ, inputs("path", "fields", "field", "b", "resultVariable", "x")))
                .hasMessage("Vault KV read of 'secret/fields' (connection 'default'): the secret has no field 'b'");
        String longField = "f".repeat(100);
        assertThatThrownBy(() -> support.call(
                        VaultOperation.KV_READ, inputs("path", "fields", "field", longField, "resultVariable", "x")))
                .hasMessage("Vault KV read of 'secret/fields' (connection 'default'): the secret has no field '"
                        + "f".repeat(32) + "...'");
    }

    @Test
    void inputsAreCheckedBeforeVaultIsCalled() {
        assertThatThrownBy(() -> support.call(VaultOperation.KV_WRITE, inputs("path", "../sys/policy", "data", "{}")))
                .hasMessage(
                        "vault-kv-write: input 'path' must be segments of letters, digits, '_', '.' and '-'"
                                + " separated by '/' (at most 512 characters, no '.' or '..' segment, no leading or trailing '/')");
        for (String path : new String[] {"a/./b", "a/../b", "..", ".", "a/..", "./a"}) {
            assertThatThrownBy(() -> support.call(VaultOperation.KV_READ, inputs("path", path, "resultVariable", "x")))
                    .as(path)
                    .hasMessageContaining("no '.' or '..' segment");
        }
        assertThatThrownBy(() ->
                        support.call(VaultOperation.KV_READ, inputs("path", "a", "field", "..", "resultVariable", "x")))
                .hasMessage("vault-kv-read: input 'field' must consist of letters, digits, '_', '.' and '-' (at most"
                        + " 128, not '.' or '..')");
        assertThatThrownBy(() -> support.call(
                        VaultOperation.KV_READ, inputs("path", "a", "field", "a b", "resultVariable", "x")))
                .hasMessageStartingWith("vault-kv-read: input 'field' must consist of");
        assertThatThrownBy(() -> support.call(
                        VaultOperation.KV_READ, inputs("path", "a", "field", "f".repeat(129), "resultVariable", "x")))
                .hasMessageStartingWith("vault-kv-read: input 'field' must consist of")
                .hasMessageNotContaining("fffff");
        assertThatThrownBy(() -> support.call(VaultOperation.KV_WRITE, inputs("path", "a/", "data", "{}")))
                .hasMessageStartingWith("vault-kv-write: input 'path' must be segments");
        assertThatThrownBy(() -> support.call(VaultOperation.KV_WRITE, inputs("path", "a", "data", "{}")))
                .hasMessage("vault-kv-write: input 'data' is required and must not be empty");
        assertThatThrownBy(
                        () -> support.call(VaultOperation.KV_WRITE, inputs("path", "a", "data", "{\"p\":\"s3cr3t\"")))
                .hasMessage("vault-kv-write: input 'data' must be a map or a JSON object text")
                .hasMessageNotContaining("s3cr3t");
        assertThatThrownBy(() -> new VaultRegistry(Map.of("default", vault.rootConnection()), null)
                        .execute(
                                VaultOperation.KV_WRITE,
                                inputs("path", "a", "data", Map.of("when", new Date())),
                                (op, name, value) -> {}))
                .hasMessage("vault-kv-write: input 'data' contains a value of type Date; only text, numbers,"
                        + " booleans, null, lists and maps are accepted");
        assertThatThrownBy(
                        () -> support.call(VaultOperation.KV_DELETE, inputs("path", "a", "cas", "1", "versions", "1")))
                .hasMessage("vault-kv-delete: give at most one of the inputs 'cas' and 'versions'");
        assertThatThrownBy(
                        () -> support.call(VaultOperation.KV_DELETE, inputs("path", "a", "casMismatchErrorCode", "X")))
                .hasMessage("vault-kv-delete: input 'casMismatchErrorCode' needs 'cas'");
        assertThatThrownBy(() -> support.call(VaultOperation.KV_DELETE, inputs("path", "a", "versions", "1,x")))
                .hasMessage("vault-kv-delete: input 'versions' must be a whole number");
        assertThatThrownBy(() -> support.call(
                        VaultOperation.KV_WRITE,
                        inputs("path", "a", "data", "{\"v\":1}", "cas", "0", "casMismatchErrorCode", "no spaces")))
                .hasMessage("vault-kv-write: input 'casMismatchErrorCode' must be 1 to 100 letters, digits, '_', '.'"
                        + " or '-'");
        assertThatThrownBy(() -> support.call(
                        VaultOperation.KV_READ, inputs("path", "a", "version", "-1", "resultVariable", "x")))
                .hasMessage("vault-kv-read: input 'version' must be between 1 and 2147483647");
    }
}
