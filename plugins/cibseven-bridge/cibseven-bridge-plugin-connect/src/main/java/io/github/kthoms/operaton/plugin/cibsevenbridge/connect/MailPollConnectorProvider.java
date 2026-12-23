/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.connect;

/** The CIB seven mail extension's {@code mail-poll} connector on Operaton. */
public final class MailPollConnectorProvider extends ForeignConnectorProvider {

    public MailPollConnectorProvider() {
        super("mail-poll");
    }
}
