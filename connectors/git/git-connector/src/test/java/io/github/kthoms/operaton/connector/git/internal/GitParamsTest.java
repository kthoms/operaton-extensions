/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.git.GitConnectorException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GitParamsTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "token",
                "Token",
                "githubToken",
                "APITOKEN",
                "GITHUBTOKEN",
                "mypassword",
                "password",
                "dbPassword",
                "secret",
                "url",
                "URL",
                "privateKey",
                "sshPrivateKey",
                "passphrase",
                "knownHosts",
                "hostKeyFingerprint",
                "username",
                "authorName",
                "authorEmail",
                "allowLocalRemote",
                "remote"
            })
    void credentialsAndConfigurationAreRefusedWithoutEchoingTheValue(String name) {
        GitParams params = new GitParams("git-clone", Map.of(name, "super-secret-value"));
        assertThatThrownBy(params::rejectCredentials)
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("is not accepted on a call")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("super-secret-value"));
    }

    @Test
    void ordinaryNamesAreNotRefused() {
        new GitParams("git-clone", Map.of("repository", "a", "branch", "b", "depth", 1)).rejectCredentials();
    }

    @Test
    void unknownNamesAreRefusedWithTheirNamesCleaned() {
        GitParams params = new GitParams("git-pull", Map.of("workspac\u0000e", "x"));
        assertThatThrownBy(() -> params.rejectUnknown(Set.of("workspace")))
                .isInstanceOf(GitConnectorException.class)
                .hasMessageContaining("workspac?e")
                .hasMessageContaining("known: [workspace]");
    }

    @Test
    void typesAreCheckedAndNamedWithoutTheValue() {
        GitParams params = new GitParams("git-log", Map.of("maxCount", "many secret-value", "since", 42));
        assertThatThrownBy(() -> params.integer("maxCount"))
                .hasMessageContaining("'maxCount' must be a whole number")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret-value"));
        assertThatThrownBy(() -> params.string("since")).hasMessageContaining("'since' must be text");
    }

    @Test
    void numbersBooleansAndListsAreConverted() {
        GitParams params = new GitParams(
                "git-commit",
                Map.of("a", 5L, "b", " 7 ", "c", "x", "d", List.of("x", "y"), "e", "p, q", "f", new String[] {"z"}));
        assertThat(params.integer("a")).isEqualTo(5);
        assertThat(params.integer("b")).isEqualTo(7);
        assertThat(params.integer("missing")).isNull();
        assertThat(params.stringList("d")).containsExactly("x", "y");
        assertThat(params.stringList("e")).containsExactly("p", "q");
        assertThat(params.stringList("f")).containsExactly("z");
        assertThat(params.stringList("missing")).isNull();
    }

    @Test
    void credentialNamesAreMatchedAsWholeWordsNotSubstrings() {
        for (String refused : new String[] {
            "token",
            "apiToken",
            "api_token",
            "api-token",
            "gitPassword",
            "SECRET",
            "clientSecret",
            "sshPassphrase",
            "privateKey",
            "url",
            "username"
        }) {
            assertThat(GitParams.isRefusedName(refused)).as(refused).isTrue();
        }
        for (String allowed : new String[] {
            "secretary", "tokenizer", "passwordless", "workspace", "path", "content", "urlCount", "resultPrefix"
        }) {
            assertThat(GitParams.isRefusedName(allowed)).as(allowed).isFalse();
        }
    }

    @Test
    void blankRequiredNamesTheParameter() {
        GitParams params = new GitParams("git-tag", Map.of("name", "  "));
        assertThatThrownBy(() -> params.requiredString("name")).hasMessage("git-tag: parameter 'name' is required");
        assertThatThrownBy(() -> params.requiredString("other")).hasMessage("git-tag: parameter 'other' is required");
    }

    @Test
    void aListWithANonTextElementIsRefused() {
        GitParams params = new GitParams("git-commit", Map.of("paths", List.of("a", 5)));
        assertThatThrownBy(() -> params.stringList("paths")).hasMessageContaining("'paths' must contain only texts");
    }
}
