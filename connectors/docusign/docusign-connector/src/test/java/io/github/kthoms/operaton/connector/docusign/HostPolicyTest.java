/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class HostPolicyTest {

    private final HostPolicy policy = new HostPolicy(DocusignConfig.DEFAULT_ALLOWED_HOSTS, false);

    @Test
    void acceptsDocusignHostsOverHttps() {
        assertThat(policy.require("https://demo.docusign.net", "x").getHost()).isEqualTo("demo.docusign.net");
        assertThat(policy.require("https://eu.docusign.com/restapi", "x")).isNotNull();
        assertThat(policy.require("https://EU.DOCUSIGN.NET", "x")).isNotNull();
    }

    @Test
    void refusesEverythingElse() {
        for (String url : List.of(
                "https://docusign.net", // the suffix itself is not matched by *.suffix
                "https://evil-docusign.net",
                "https://demo.docusign.net.evil.test",
                "https://evil.test/demo.docusign.net",
                "https://demo.docusign.net@evil.test",
                "https://user:pw@demo.docusign.net",
                "http://demo.docusign.net",
                "ftp://demo.docusign.net",
                "https://127.0.0.1",
                "https://169.254.169.254/latest",
                "not a url",
                "/relative")) {
            assertThatThrownBy(() -> policy.require(url, "base_uri")).as(url).isInstanceOf(DocusignException.class);
        }
    }

    @Test
    void httpNeedsTheExplicitSwitch() {
        assertThat(new HostPolicy(List.of("localhost"), true).require("http://localhost:8080", "x"))
                .isNotNull();
    }

    @Test
    void refusesMalformedPatterns() {
        for (String pattern : List.of("", "*", "a*.docusign.net", "https://docusign.net", "docusign.net:443", "*.")) {
            assertThatThrownBy(() -> new HostPolicy(List.of(pattern), false))
                    .as(pattern)
                    .isInstanceOf(DocusignException.class);
        }
        assertThatThrownBy(() -> new HostPolicy(List.of(), false)).isInstanceOf(DocusignException.class);
    }
}
