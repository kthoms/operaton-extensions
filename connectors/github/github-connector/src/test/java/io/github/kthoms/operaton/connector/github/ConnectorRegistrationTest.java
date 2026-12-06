/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.github.internal.GithubAction;
import java.util.Arrays;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.operaton.connect.spi.ConnectorProvider;

/** Class-level invariant: every operation of {@link GithubAction} is a registered connector, and no other id is. */
class ConnectorRegistrationTest {

    @Test
    void everyActionHasExactlyOneRegisteredConnectorProvider() {
        Set<String> registered = StreamSupport.stream(
                        ServiceLoader.load(ConnectorProvider.class).spliterator(), false)
                .map(ConnectorProvider::getConnectorId)
                .filter(id -> id.startsWith("github-"))
                .collect(Collectors.toSet());
        Set<String> actions =
                Arrays.stream(GithubAction.values()).map(GithubAction::id).collect(Collectors.toSet());

        assertThat(registered).isEqualTo(actions);
        assertThat(actions).hasSize(GithubAction.values().length).allMatch(id -> id.startsWith("github-"));
    }
}
