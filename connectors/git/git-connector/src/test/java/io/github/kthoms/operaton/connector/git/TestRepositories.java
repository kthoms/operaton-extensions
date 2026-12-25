/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Repository configurations for operaton.cfg.xml: one local bare repository shared by the engine tests. */
public final class TestRepositories {

    private static LocalRemote remote;

    private TestRepositories() {}

    /** The remote the engine tests push to and read from; created once per JVM. */
    public static synchronized LocalRemote remote() {
        if (remote == null) {
            try {
                Path directory = Files.createTempDirectory("git-connector-remote");
                directory.toFile().deleteOnExit();
                remote = LocalRemote.create(directory);
            } catch (IOException e) {
                throw new IllegalStateException("the test remote could not be created", e);
            }
        }
        return remote;
    }

    public static GitRepositoryConfig local() {
        return GitTestSupport.localConfig(remote());
    }
}
