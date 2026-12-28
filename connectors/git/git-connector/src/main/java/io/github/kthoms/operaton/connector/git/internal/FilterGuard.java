/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import org.eclipse.jgit.attributes.FilterCommand;
import org.eclipse.jgit.attributes.FilterCommandRegistry;
import org.eclipse.jgit.lib.StoredConfig;

/**
 * Keeps JGit from running a program for a content filter. JGit runs the command that a {@code
 * filter.<driver>.clean} or {@code .smudge} setting names whenever a {@code .gitattributes} file
 * (which the remote controls) selects that driver, and it reads those settings from the repository,
 * the engine user's and the system's Git configuration. The only defence is to give every driver the
 * configuration defines an in-process replacement that copies the content unchanged: a registered
 * built-in filter is run in the JVM, never through a shell. Not API.
 */
final class FilterGuard {

    private static final String CLEAN = "jgit://builtin/operaton-no-filter/clean";
    private static final String SMUDGE = "jgit://builtin/operaton-no-filter/smudge";

    static {
        // idempotent: the registry is a map, registering the same names again replaces them with equal factories
        FilterCommandRegistry.register(CLEAN, (repository, in, out) -> new Identity(in, out));
        FilterCommandRegistry.register(SMUDGE, (repository, in, out) -> new Identity(in, out));
    }

    private FilterGuard() {}

    /** Replaces the command of every configured filter driver, at any configuration level, in the repository's configuration. */
    static void neutralise(StoredConfig config) {
        for (String driver : config.getSubsections("filter")) {
            config.setString("filter", driver, "clean", CLEAN);
            config.setString("filter", driver, "smudge", SMUDGE);
            config.setBoolean("filter", driver, "useJGitBuiltin", false);
            config.unset("filter", driver, "process");
            config.unset("filter", driver, "required");
        }
    }

    /** Copies the content unchanged. */
    private static final class Identity extends FilterCommand {

        private final byte[] buffer = new byte[8192];

        Identity(InputStream in, OutputStream out) {
            super(in, out);
        }

        @Override
        public int run() throws IOException {
            int read = in.read(buffer);
            if (read < 0) {
                in.close();
                out.close();
                return -1;
            }
            out.write(buffer, 0, read);
            return read;
        }
    }
}
