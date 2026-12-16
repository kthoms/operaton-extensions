/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import static io.github.kthoms.operaton.plugin.secretsprovider.SecretFunctionEngineTest.causeOfType;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The directory provider before the environment provider, with a one hour cache: provider order, caching,
 * explicit invalidation, and the leak check against cached values.
 */
@Deployment(resources = "processes/crm-sync.bpmn")
class DirectoryAndCacheEngineTest {

    @TempDir
    static Path secrets;

    final CrmClient crm = new CrmClient();
    final SecretsProviderPlugin plugin = new SecretsProviderPlugin();

    @RegisterExtension
    final ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurator(cfg -> {
                cfg.setBeans(Map.of("crmClient", crm));
                plugin.setProviders(List.of("directory", "environment"));
                plugin.setDirectoryPath(secrets.toString());
                plugin.setCacheTtl(Duration.ofHours(1));
                cfg.getProcessEnginePlugins().add(plugin);
            })
            .closeEngineAfterEachTest()
            .build();

    @BeforeEach
    void setUp() throws IOException {
        Files.createDirectories(secrets.resolve("erp"));
        Files.writeString(secrets.resolve("erp/password"), "erp-password-v1\n");
        Files.deleteIfExists(secrets.resolve("crm/api-token"));
    }

    private String sendWith(String secretName) {
        return SendModel.send(engine.getProcessEngine(), crm, secretName);
    }

    @AfterEach
    void undeploy() {
        SendModel.undeploy(engine.getProcessEngine());
    }

    @Test
    void theFirstProviderThatHoldsTheNameWins() throws IOException {
        assertThat(sendWith("erp/password")).isEqualTo("erp-password-v1");
        // not in the directory: the environment provider answers
        assertThat(sendWith("crm/api-token")).isEqualTo(SecretFunctionEngineTest.TOKEN);

        Files.createDirectories(secrets.resolve("crm"));
        Files.writeString(secrets.resolve("crm/api-token"), "from-the-directory");
        plugin.invalidate("crm/api-token");
        assertThat(sendWith("crm/api-token")).isEqualTo("from-the-directory");
    }

    @Test
    void aCachedValueIsUsedUntilItIsInvalidated() throws IOException {
        assertThat(sendWith("erp/password")).isEqualTo("erp-password-v1");

        Files.writeString(secrets.resolve("erp/password"), "erp-password-v2");
        assertThat(sendWith("erp/password")).as("cached").isEqualTo("erp-password-v1");

        assertThat(plugin.invalidate("erp/password")).isTrue();
        assertThat(sendWith("erp/password")).isEqualTo("erp-password-v2");

        Files.writeString(secrets.resolve("erp/password"), "erp-password-v3");
        plugin.invalidateAll();
        assertThat(sendWith("erp/password")).isEqualTo("erp-password-v3");
    }

    @Test
    void aMissingSecretIsLookedUpInEveryProviderAndNotCached() throws IOException {
        Throwable failure = catchThrowable(() -> sendWith("erp/api-key"));

        assertThat(causeOfType(failure, SecretNotFoundException.class))
                .hasMessage("Secret 'erp/api-key' was not found (directory: no file "
                        + secrets.resolve("erp").resolve("api-key")
                        + "; environment: environment variable OPERATON_SECRET_ERP_API_KEY is not set)");

        Files.writeString(secrets.resolve("erp/api-key"), "now-there");
        assertThat(sendWith("erp/api-key")).isEqualTo("now-there");
    }

    @Test
    void aCommandThatResolvedNoSecretLearnsNothingFromItsWrites() {
        assertThat(sendWith("erp/password")).isEqualTo("erp-password-v1"); // now cached

        // another caller (a REST client, a form) writes a guess that matches the cached secret and one that does
        // not: both are stored alike, so trying values reveals nothing about the secret
        String matching = engine.getRuntimeService()
                .startProcessInstanceByKey("wait-for-input", Map.of("guess", "a|b|erp-password-v1"))
                .getId();
        String other = engine.getRuntimeService()
                .startProcessInstanceByKey("wait-for-input", Map.of("guess", "a|b|erp-password-v9"))
                .getId();

        assertThat(engine.getRuntimeService().getVariable(matching, "guess")).isEqualTo("a|b|erp-password-v1");
        assertThat(engine.getRuntimeService().getVariable(other, "guess")).isEqualTo("a|b|erp-password-v9");
    }
}
