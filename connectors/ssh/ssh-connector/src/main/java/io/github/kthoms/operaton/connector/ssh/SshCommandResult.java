/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import java.time.Duration;

/**
 * What a finished command returned.
 *
 * @param exitCode the exit code the server reported
 * @param stdout standard output, decoded as UTF-8 (malformed bytes become U+FFFD)
 * @param stderr standard error, decoded as UTF-8 (malformed bytes become U+FFFD)
 * @param duration from opening the channel until the server closed it
 */
public record SshCommandResult(int exitCode, String stdout, String stderr, Duration duration) {}
