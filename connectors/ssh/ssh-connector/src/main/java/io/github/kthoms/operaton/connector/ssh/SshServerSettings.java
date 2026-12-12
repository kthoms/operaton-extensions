/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import java.time.Duration;

/**
 * The settings of one {@link SshServer} without its secrets: whether a password or a private key
 * is configured is visible, the values are not.
 *
 * @param host host name or address
 * @param port TCP port
 * @param username login user
 * @param passwordAuthentication a password is configured
 * @param publicKeyAuthentication a private key is configured
 * @param knownHosts the known_hosts file, or {@code null} when a fingerprint is pinned
 * @param hostKeyFingerprint the pinned host key fingerprint, or {@code null} with a known_hosts file
 * @param connectTimeout time for TCP and the SSH transport
 * @param authTimeout time for authentication
 * @param commandTimeout longest run time of a command
 * @param heartbeatInterval interval of the SSH keepalive requests, zero when the heartbeat is off
 * @param heartbeatMaxMissed unanswered keepalive requests after which the connection is closed
 * @param maxOutputBytes cap of stdout and of stderr, each, in effect (the configured one or the
 *     string-variable-limit)
 * @param stringVariableLimit the longest string variable of the engine's database (2000 on Oracle)
 */
public record SshServerSettings(
        String host,
        int port,
        String username,
        boolean passwordAuthentication,
        boolean publicKeyAuthentication,
        String knownHosts,
        String hostKeyFingerprint,
        Duration connectTimeout,
        Duration authTimeout,
        Duration commandTimeout,
        Duration heartbeatInterval,
        int heartbeatMaxMissed,
        int maxOutputBytes,
        int stringVariableLimit) {}
