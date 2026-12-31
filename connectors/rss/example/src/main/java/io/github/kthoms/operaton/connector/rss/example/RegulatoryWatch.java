/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.example;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/**
 * The code of the {@code feed-polling} process: the feed address, the marker of the last poll and the start of a
 * review per new notice.
 *
 * <p>The marker (the id of the newest notice seen, and the ETag and Last-Modified of the feed) is kept in the history
 * of the last finished poll, so no table of its own is needed: the next poll reads it back, asks the feed server
 * conditionally and gets only the notices published since.
 */
@Component("regulatoryWatch")
public class RegulatoryWatch {

    static final String POLLING_PROCESS = "feed-polling";
    static final String REVIEW_PROCESS = "regulation-review";
    /** The marker variables, set by the connector's outputs of the last poll. */
    static final List<String> MARKER = List.of("sinceId", "etag", "lastModified");

    private static final Logger LOG = LoggerFactory.getLogger(RegulatoryWatch.class);
    /** ACT_RU_EXECUTION.BUSINESS_KEY_ holds 255 characters. */
    private static final int MAX_BUSINESS_KEY = 255;

    private final String url;
    private final String pollCycle;
    private final HistoryService historyService;
    private final RuntimeService runtimeService;

    public RegulatoryWatch(
            @Value("${regwatch.feed-url}") String url,
            @Value("${regwatch.poll-cycle}") String pollCycle,
            @Lazy HistoryService historyService,
            @Lazy RuntimeService runtimeService) {
        this.url = url;
        this.pollCycle = pollCycle;
        this.historyService = historyService;
        this.runtimeService = runtimeService;
    }

    /**
     * The address of the regulator's feed, from {@code regwatch.feed-url}.
     *
     * @return the address
     */
    public String getUrl() {
        return url;
    }

    /**
     * How often the feed is read, from {@code regwatch.poll-cycle}: the cycle of the timer start event.
     *
     * @return an ISO-8601 repeating interval such as {@code R/PT5M}
     */
    public String getPollCycle() {
        return pollCycle;
    }

    /**
     * Sets {@code sinceId}, {@code etag} and {@code lastModified} from the last finished poll; null on the first poll,
     * which then reads every notice of the feed.
     *
     * @param execution the poll
     */
    public void loadMarker(DelegateExecution execution) {
        List<HistoricProcessInstance> last = historyService
                .createHistoricProcessInstanceQuery()
                .processDefinitionKey(POLLING_PROCESS)
                .completed()
                .orderByProcessInstanceEndTime()
                .desc()
                .listPage(0, 1);
        for (String name : MARKER) {
            execution.setVariable(name, null);
        }
        if (last.isEmpty()) {
            LOG.info("First poll of the regulator's feed: every notice is new");
            return;
        }
        for (HistoricVariableInstance variable : historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(last.get(0).getId())
                .variableNameIn(MARKER.toArray(String[]::new))
                .list()) {
            execution.setVariable(variable.getName(), variable.getValue());
        }
    }

    /**
     * Starts the review of one notice, unless one already exists for it (a poll that starts over without a marker
     * reads notices again).
     *
     * @param entry the notice, one entry of the connector's {@code entries}
     */
    public void startReview(Map<String, Object> entry) {
        String id = (String) entry.get("id");
        if (id == null) {
            throw new IllegalStateException("A notice of the feed has no id: it cannot be told apart from the others");
        }
        String businessKey = businessKey(id);
        long existing = historyService
                .createHistoricProcessInstanceQuery()
                .processDefinitionKey(REVIEW_PROCESS)
                .processInstanceBusinessKey(businessKey)
                .count();
        if (existing > 0) {
            LOG.info("A review of the notice {} exists already", businessKey);
            return;
        }
        runtimeService.startProcessInstanceByKey(
                REVIEW_PROCESS,
                businessKey,
                Variables.putValue("noticeId", id)
                        .putValue("noticeTitle", entry.get("title"))
                        .putValue("noticeLink", entry.get("link"))
                        .putValue("noticePublished", entry.get("published")));
    }

    /** The notice id, or its SHA-256 when it is longer than a business key may be. */
    static String businessKey(String id) {
        if (id.length() <= MAX_BUSINESS_KEY) {
            return id;
        }
        try {
            return "sha256:"
                    + HexFormat.of()
                            .formatHex(
                                    MessageDigest.getInstance("SHA-256").digest(id.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is missing from this Java runtime", e);
        }
    }
}
