/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class RemoteUrlsTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://git.example/ops/releases.git",
                "https://git.example:8443/ops/releases.git",
                "ssh://git@git.example/ops/releases.git",
                "ssh://git.example:2222/ops/releases.git",
                "http://127.0.0.1:3000/ops/releases.git",
                "http://127.255.255.254/ops/releases.git",
                "http://[::1]:3000/ops/releases.git"
            })
    void acceptsTheDocumentedRemotes(String url) {
        assertThat(RemoteUrls.validate("r", url, false).url()).isEqualTo(url);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://git.example/ops/releases.git",
                "http://127.0.0.1.evil.example/ops/releases.git",
                "http://127.0.0.256/ops/releases.git",
                "http://localhost/ops/releases.git",
                "http://127.1/ops/releases.git",
                "http://0.0.0.0/ops/releases.git",
                "git://git.example/ops/releases.git",
                "ftp://git.example/ops/releases.git",
                "file:///srv/git/releases.git",
                "/srv/git/releases.git",
                "relative/releases.git",
                "git@git.example:ops/releases.git",
                "ext::sh -c touch% /tmp/pwned",
                "https://user:secret-value@git.example/ops/releases.git",
                "https://token-only@git.example/ops/releases.git",
                "ssh://git:secret-value@git.example/ops/releases.git",
                "https://git.example/ops/releases.git?x=secret-value",
                "https://git.example/ops/releases.git#secret-value",
                "https://git.example/ops/rel eases.git",
                "https://git.example",
                "https:///ops/releases.git"
            })
    void refusesEverythingElse(String url) {
        assertThatThrownBy(() -> RemoteUrls.validate("r", url, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("repository 'r'")
                .satisfies(e -> assertThat(e.getMessage())
                        .doesNotContain("secret-value")
                        .doesNotContain("git.example"));
    }

    @Test
    void localRemotesNeedTheExplicitOptIn() {
        assertThat(RemoteUrls.validate("r", "/srv/git/releases.git", true).kind())
                .isEqualTo(RemoteUrls.Kind.LOCAL);
        assertThat(RemoteUrls.validate("r", "file:///srv/git/releases.git", true)
                        .kind())
                .isEqualTo(RemoteUrls.Kind.LOCAL);
        assertThatThrownBy(() -> RemoteUrls.validate("r", "file://host/srv/git/releases.git", true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anExtRemoteIsNeverAccepted() {
        assertThatThrownBy(() -> RemoteUrls.validate("r", "ext::sh -c id", true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RemoteUrls.validate("r", "ext::sh%20-c%20id", true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theLengthIsBounded() {
        String cap = "https://git.example/" + "a".repeat(RemoteUrls.MAX_URL_LENGTH - "https://git.example/".length());
        assertThat(cap).hasSize(RemoteUrls.MAX_URL_LENGTH);
        assertThat(RemoteUrls.validate("r", cap, false).kind()).isEqualTo(RemoteUrls.Kind.HTTP);
        assertThatThrownBy(() -> RemoteUrls.validate("r", cap + "a", false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource({
        "127.0.0.1,true",
        "127.255.255.255,true",
        "[::1],true",
        "127.0.0.1.evil.example,false",
        "127.0.0.01,false",
        "128.0.0.1,false",
        "localhost,false",
        "127.0.0.1x,false"
    })
    void loopbackLiteralsAreMatchedExactly(String host, boolean loopback) {
        assertThat(RemoteUrls.isLoopbackLiteral(host)).isEqualTo(loopback);
    }
}
