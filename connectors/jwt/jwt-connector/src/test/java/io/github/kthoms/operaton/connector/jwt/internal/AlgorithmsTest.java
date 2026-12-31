/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The algorithm tables are shared by every key of every engine: read-only after class initialisation. */
class AlgorithmsTest {

    @Test
    void theTablesAreUnmodifiable() {
        for (Map<String, ?> table : List.of(Algorithms.JWS, Algorithms.JWE, Algorithms.ENC, Algorithms.REFUSED)) {
            assertThat(table).isNotEmpty();
            assertThatThrownBy(table::clear).isInstanceOf(UnsupportedOperationException.class);
            assertThatThrownBy(() -> table.remove("RS256")).isInstanceOf(UnsupportedOperationException.class);
        }
        assertThatThrownBy(() -> Algorithms.REFUSED.put("RS256", "refused by a caller"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> Algorithms.JWS.put("none", null)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void theDeclarationOrderIsKept() {
        assertThat(Algorithms.JWS.keySet())
                .startsWith("HS256", "HS384", "HS512", "RS256")
                .endsWith("ES512", "EdDSA", "Ed25519");
        assertThat(Algorithms.JWE.keySet())
                .startsWith("RSA-OAEP", "RSA-OAEP-256")
                .endsWith("A256GCMKW");
        assertThat(Algorithms.ENC.keySet())
                .containsExactly("A128GCM", "A192GCM", "A256GCM", "A128CBC-HS256", "A192CBC-HS384", "A256CBC-HS512");
        assertThat(Algorithms.REFUSED.keySet()).startsWith("none", "RSA1_5").endsWith("XC20P");
        assertThat(Algorithms.JWS).hasSize(14);
        assertThat(Algorithms.JWE).hasSize(15);
    }
}
