/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

/** Builds the workspaces of {@code operaton.cfg.xml} from the WireMock port that {@link AbstractEngineTest} publishes. */
public final class TestWorkspaces {

    private TestWorkspaces() {}

    public static NotionWorkspaceConfig team() {
        return Fixture.workspace(System.getProperty("notion.test.wiremock"));
    }

    /** The same fake with {@code string-variable-limit} raised to 4000 (databases other than Oracle). */
    public static NotionWorkspaceConfig wide() {
        NotionWorkspaceConfig config = team();
        config.setStringVariableLimit(NotionWorkspaceConfig.MAX_STRING_VARIABLE_LIMIT);
        return config;
    }
}
