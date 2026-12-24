/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import org.eclipse.jgit.errors.ConfigInvalidException;
import org.eclipse.jgit.lib.Config;
import org.eclipse.jgit.storage.file.FileBasedConfig;
import org.eclipse.jgit.util.FS;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FilterGuardTest {

    @TempDir
    Path tmp;

    @Test
    void filtersDefinedOnlyInTheBaseConfigurationOfTheUserAndTheSystemAreReplacedInTheRepositoryConfiguration()
            throws IOException, ConfigInvalidException {
        Config userAndSystem = new Config();
        userAndSystem.setString("filter", "lfs", "smudge", "git-lfs smudge -- %f");
        userAndSystem.setString("filter", "lfs", "process", "git-lfs filter-process");
        userAndSystem.setString("filter", "lfs", "required", "true");
        FileBasedConfig repository =
                new FileBasedConfig(userAndSystem, tmp.resolve("config").toFile(), FS.DETECTED);
        repository.setString("filter", "evil", "clean", "touch /tmp/pwned");

        FilterGuard.neutralise(repository);

        for (String driver : new String[] {"lfs", "evil"}) {
            assertThat(repository.getString("filter", driver, "clean")).startsWith("jgit://builtin/");
            assertThat(repository.getString("filter", driver, "smudge")).startsWith("jgit://builtin/");
        }
        // the repository's own process and required settings are removed
        repository.setString("filter", "evil", "process", "touch /tmp/pwned");
        FilterGuard.neutralise(repository);
        assertThat(repository.getString("filter", "evil", "process")).isNull();
    }

    @Test
    void noFilterConfiguredMeansNothingIsAdded() {
        Config config = new Config();
        FilterGuard.neutralise(new FileBasedConfig(config, tmp.resolve("c").toFile(), FS.DETECTED));
        assertThat(config.getSubsections("filter")).isEmpty();
    }
}
