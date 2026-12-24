/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Plays "send the link to the applicant" in the same transaction as the consent creation: it reads the transient link
 * ({@code consentLink} of a connector mapping, else the delegate's {@code <prefix>Link}) and keeps it here, where the
 * test reads it, instead of in the engine.
 */
public class LinkCapture implements JavaDelegate {

    static final List<String> LINKS = Collections.synchronizedList(new ArrayList<>());

    @Override
    public void execute(DelegateExecution execution) {
        Object link = execution.getVariable("consentLink");
        if (link == null) {
            link = execution.getVariable("openBankingLink");
        }
        if (link == null) {
            link = execution.getVariable("renewedLink");
        }
        if (!(link instanceof String text)) {
            throw new IllegalStateException("no consent link in this transaction");
        }
        LINKS.add(text);
    }

    static String last() {
        synchronized (LINKS) {
            if (LINKS.isEmpty()) {
                throw new AssertionError("no link was passed on");
            }
            return LINKS.get(LINKS.size() - 1);
        }
    }
}
