/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Lists of names are never split at a comma (a value from process data must not add entries), while keywords
 * from a fixed vocabulary may be comma-separated.
 */
class ParamsTest {

    private static Params params(Object value) {
        return new Params("op", Map.of("v", value));
    }

    @Test
    void aTextOfNamesIsOneNameWholeEvenWithCommas() {
        assertThat(params("engineering,/admins").strings("v")).containsExactly("engineering,/admins");
        assertThat(params("/departments/engineering,/admins").strings("v"))
                .containsExactly("/departments/engineering,/admins");
        assertThat(params("  a, b ").strings("v")).containsExactly("a, b");
    }

    @Test
    void aListAndAJsonArrayGiveSeveralNames() {
        assertThat(params(List.of("a,b", " c ", "")).strings("v")).containsExactly("a,b", "c");
        assertThat(params("[\"a,b\", \"c\"]").strings("v")).containsExactly("a,b", "c");
    }

    @Test
    void invalidShapesFailLoudly() {
        assertThatThrownBy(() -> params(Map.of("a", "b")).strings("v")).isInstanceOf(KeycloakAdminException.class);
        assertThatThrownBy(() -> params("[1").strings("v")).isInstanceOf(KeycloakAdminException.class);
        assertThatThrownBy(() -> params(List.of(List.of("a"))).strings("v")).isInstanceOf(KeycloakAdminException.class);
    }

    @Test
    void keywordsMayBeCommaSeparated() {
        assertThat(params("VERIFY_EMAIL, UPDATE_PASSWORD").keywords("v"))
                .containsExactly("VERIFY_EMAIL", "UPDATE_PASSWORD");
        assertThat(params(List.of("A", "B")).keywords("v")).containsExactly("A", "B");
    }

    @Test
    void attributesMayNotCarryTheFieldsOfTheUser() {
        for (String key : List.of("email", "Email", "username", "firstName", "lastName", "emailVerified", "enabled")) {
            assertThatThrownBy(() -> params(Map.of(key, List.of("x"))).attributes("v"))
                    .as(key)
                    .isInstanceOf(KeycloakAdminException.class)
                    .hasMessageContaining("must not hold the key");
        }
        assertThat(params(Map.of("department", List.of("sales"))).attributes("v"))
                .containsEntry("department", List.of("sales"));
    }
}
