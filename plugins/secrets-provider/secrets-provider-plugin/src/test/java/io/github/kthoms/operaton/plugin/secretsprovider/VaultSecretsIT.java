/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import static io.github.kthoms.operaton.plugin.secretsprovider.SecretFunctionEngineTest.causeOfType;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The Vault provider with token auth against a real Vault (KV version 2, dev mode), on an embedded engine. The token
 * comes from the environment variable {@code TEST_VAULT_TOKEN} through {@code vaultToken=env:TEST_VAULT_TOKEN}.
 */
@Testcontainers
@Deployment(resources = "processes/crm-sync.bpmn")
class VaultSecretsIT {

    @Container
    static final VaultContainer VAULT = new VaultContainer();

    @TempDir
    static Path files;

    final CrmClient crm = new CrmClient();
    final SecretsProviderPlugin plugin = new SecretsProviderPlugin();

    @RegisterExtension
    final ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurator(cfg -> {
                cfg.setBeans(Map.of("crmClient", crm));
                plugin.setProviders(List.of("vault", "environment"));
                plugin.setVaultAddress(VAULT.address());
                plugin.setVaultToken("env:TEST_VAULT_TOKEN");
                plugin.setCacheTtl(Duration.ofMinutes(10));
                cfg.getProcessEnginePlugins().add(plugin);
            })
            .closeEngineAfterEachTest()
            .build();

    @BeforeAll
    static void seed() {
        VAULT.put("crm", "{\"api-token\":\"vault-crm-token-0001\",\"region\":\"eu\"}");
        VAULT.put("erp", "{\"port\":5432}");
        VAULT.put("rotating", "{\"key\":\"rotating-v1\"}");
        VAULT.put("gone", "{\"key\":\"deleted-soon\"}");
        VAULT.delete("gone");
    }

    private String sendWith(String secretName) {
        return SendModel.send(engine.getProcessEngine(), crm, secretName);
    }

    @AfterEach
    void undeploy() {
        SendModel.undeploy(engine.getProcessEngine());
    }

    private Throwable failureOf(String secretName) {
        return catchThrowable(() -> sendWith(secretName));
    }

    @Test
    void theIssueScenarioWithVault() {
        engine.getRuntimeService().startProcessInstanceByKey("crm-sync", Map.of("customerId", "C-9"));

        assertThat(crm.delegateCalls.get(0).get("apiToken")).isEqualTo("vault-crm-token-0001");
        assertThat(crm.sendCalls).containsExactly("vault-crm-token-0001|C-9");
        assertThat(new Database(engine.getProcessEngine()).columnsContaining("vault-crm-token-0001"))
                .isEmpty();
    }

    @Test
    void namesThatVaultDoesNotHoldFallThroughToTheNextProvider() {
        // no key 'missing' in secret/crm, no OPERATON_SECRET_CRM_MISSING
        assertThat(causeOfType(failureOf("crm/missing"), SecretNotFoundException.class))
                .hasMessage("Secret 'crm/missing' was not found (vault: vault secret 'secret/crm' has no key 'missing';"
                        + " environment: environment variable OPERATON_SECRET_CRM_MISSING is not set)");
        assertThat(causeOfType(failureOf("nothing/key"), SecretNotFoundException.class))
                .hasMessageStartingWith(
                        "Secret 'nothing/key' was not found (vault: vault has no secret at" + " 'secret/nothing';");
        assertThat(causeOfType(failureOf("gone/key"), SecretNotFoundException.class))
                .hasMessageContaining("vault has no secret at 'secret/gone' (latest version deleted)");
        assertThat(causeOfType(failureOf("single"), SecretNotFoundException.class))
                .hasMessageContaining("vault: vault needs a name of the form <path>/<key>");
    }

    @Test
    void aValueThatIsNotAStringFails() {
        assertThat(causeOfType(failureOf("erp/port"), SecretsProviderException.class))
                .hasMessage("Secret 'erp/port': the key 'port' of the Vault secret 'secret/erp' is not a string but"
                        + " NUMBER");
    }

    @Test
    void aNewVersionIsReadAfterInvalidation() {
        assertThat(sendWith("rotating/key")).isEqualTo("rotating-v1");
        VAULT.put("rotating", "{\"key\":\"rotating-v2\"}");

        assertThat(sendWith("rotating/key")).as("cached").isEqualTo("rotating-v1");
        plugin.invalidate("rotating/key");
        assertThat(sendWith("rotating/key")).isEqualTo("rotating-v2");
    }

    @Test
    void aWrongTokenOrMountFailsLoudlyInsteadOfFallingThrough() throws Exception {
        assertThat(failureWith(p -> p.setVaultToken("hvs.wrong-token"), "crm/api-token"))
                .hasMessageStartingWith("Secret 'crm/api-token': Vault denied reading 'secret/crm' (HTTP 403; check the"
                        + " token or role and its policy): ")
                .hasMessageContaining("permission denied")
                .hasMessageNotContaining("hvs.wrong-token");
        assertThat(failureWith(p -> p.setVaultKvMount("kv-typo"), "crm/api-token"))
                .hasMessageStartingWith("Secret 'crm/api-token': Vault answered HTTP 404 for reading 'kv-typo/crm' (is"
                        + " the KV mount right?): no handler for route");
        Path token = Files.writeString(files.resolve("vault-token"), VaultContainer.ROOT_TOKEN + "\n");
        assertThat(resolveWith(p -> p.setVaultToken("file:" + token), "crm/api-token"))
                .isEqualTo("vault-crm-token-0001");
    }

    private SecretsProviderException failureWith(Consumer<SecretsProviderPlugin> settings, String name) {
        return causeOfType(catchThrowable(() -> resolveWith(settings, name)), SecretsProviderException.class);
    }

    /** Builds a separate engine with the given Vault settings and resolves one secret in a process instance. */
    private String resolveWith(Consumer<SecretsProviderPlugin> settings, String name) {
        SecretsProviderPlugin other = new SecretsProviderPlugin();
        other.setProviders(List.of("vault"));
        other.setVaultAddress(VAULT.address());
        other.setVaultToken("env:TEST_VAULT_TOKEN");
        settings.accept(other);
        CrmClient client = new CrmClient();
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("vault-settings-" + System.nanoTime());
        configuration.setJdbcUrl("jdbc:h2:mem:vault-settings-" + System.nanoTime());
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setBeans(Map.of("crmClient", client));
        configuration.getProcessEnginePlugins().add(other);
        ProcessEngine processEngine = configuration.buildProcessEngine();
        try {
            return SendModel.send(processEngine, client, name);
        } finally {
            processEngine.close();
        }
    }
}
