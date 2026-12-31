/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The percent-encoding of values that go into URL paths (SEC-4) and the refusal of dot segments. */
class UrisTest {

    @Test
    void aSegmentNeverChangesTheStructureOfThePath() {
        assertThat(Uris.segment("a/b?c")).isEqualTo("a%2Fb%3Fc");
        assertThat(Uris.segment("a/../b")).isEqualTo("a%2F..%2Fb");
        assertThat(Uris.segment("x?exact=false&max=100")).isEqualTo("x%3Fexact%3Dfalse%26max%3D100");
        assertThat(Uris.segment("%2e%2e")).isEqualTo("%252e%252e");
        assertThat(Uris.segment("ö&=")).isEqualTo("%C3%B6%26%3D");
        assertThat(Uris.segment("a b+c")).isEqualTo("a%20b%2Bc");
        assertThat(Uris.segment("...")).isEqualTo("...");
    }

    @Test
    void dotSegmentsAreRefused() {
        for (String dots : List.of(".", "..")) {
            assertThatThrownBy(() -> Uris.segment(dots)).isInstanceOf(KeycloakAdminException.class);
        }
        assertThat(Uris.isDotSegment(".")).isTrue();
        assertThat(Uris.isDotSegment("..")).isTrue();
        assertThat(Uris.isDotSegment("...")).isFalse();
        assertThat(Uris.isDotSegment(".a")).isFalse();
        assertThat(Uris.isDotSegment("")).isFalse();
    }
}
