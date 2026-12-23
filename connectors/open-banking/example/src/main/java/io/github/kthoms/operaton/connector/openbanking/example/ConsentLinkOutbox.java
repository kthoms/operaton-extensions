/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.example;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * "Send consent link to applicant": the stand-in for the mail or message service that would send the consent link to
 * the applicant. It runs in the transaction of "Create consent link" and reads the link from the transient variable
 * {@code consentLink}, so the link (a credential for a short time) is never stored as a process variable or in the
 * history. This class is a stand-in, not a design to copy: the "sent" link is kept in memory per process instance
 * (at most {@value #CAPACITY} links, the oldest is dropped first, and a link is removed when it is read) only so
 * that the test can read it; replace this bean with your mail or message sender, which keeps no link at all. The
 * link is never logged.
 */
@Component("consentLinkOutbox")
public class ConsentLinkOutbox implements JavaDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(ConsentLinkOutbox.class);

    static final int CAPACITY = 100;

    /** Insertion ordered and bounded; guarded by itself. */
    private final Map<String, String> sent = new LinkedHashMap<>() {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > CAPACITY;
        }
    };

    @Override
    public void execute(DelegateExecution execution) {
        if (!(execution.getVariable("consentLink") instanceof String link)) {
            throw new IllegalStateException("no consent link in this transaction: map the result 'link' of"
                    + " 'Create consent link' to the transient variable 'consentLink'");
        }
        synchronized (sent) {
            sent.put(execution.getProcessInstanceId(), link);
        }
        // nothing that identifies the applicant (personal data) and never the link
        LOG.info(
                "Sent a consent link (business key {}, process instance {})",
                execution.getProcessBusinessKey(),
                execution.getProcessInstanceId());
    }

    /** The link sent for a process instance, which is forgotten by this read; fails when none (or no longer) is held. */
    public String sentTo(String processInstanceId) {
        String link;
        synchronized (sent) {
            link = sent.remove(processInstanceId);
        }
        if (link == null) {
            throw new IllegalStateException("no consent link was sent for process instance " + processInstanceId);
        }
        return link;
    }
}
