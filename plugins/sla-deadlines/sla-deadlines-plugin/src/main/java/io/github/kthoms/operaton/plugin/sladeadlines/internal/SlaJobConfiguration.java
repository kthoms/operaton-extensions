/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.operaton.bpm.engine.impl.jobexecutor.JobHandlerConfiguration;

/**
 * The persisted configuration of the breach job of a process SLA: {@code v1|name|processInstanceId|duration}, each
 * field URL-encoded. It holds no deadline: the same text is rebuilt when the process instance ends, to find the job
 * again (the engine looks jobs up by an exact configuration), and the deadline is the due date of the job. The text is
 * bounded by {@link #MAX_LENGTH}, the narrowest job table column of the supported databases (Oracle holds 2000).
 *
 * @param name the SLA name
 * @param processInstanceId id of the process instance the SLA belongs to
 * @param duration the {@code sla.duration} text as written in the model (a duration or an expression)
 */
public record SlaJobConfiguration(String name, String processInstanceId, String duration)
        implements JobHandlerConfiguration {

    /** Longest canonical text. */
    public static final int MAX_LENGTH = 2000;

    private static final String VERSION = "v1";
    private static final String SEPARATOR = "|";
    private static final int FIELDS = 4;

    @Override
    public String toCanonicalString() {
        String text = String.join(SEPARATOR, VERSION, encode(name), encode(processInstanceId), encode(duration));
        if (text.length() > MAX_LENGTH) {
            throw new SlaDeadlinesException("the configuration of the breach job of SLA '" + name + "' needs "
                    + text.length() + " characters, the job table holds " + MAX_LENGTH
                    + "; shorten sla.name or sla.duration");
        }
        return text;
    }

    /**
     * Parses the text stored in a job.
     *
     * @throws SlaDeadlinesException if the text is not a configuration of this version
     */
    public static SlaJobConfiguration parse(String canonical) {
        String[] parts = canonical.split("\\|", -1);
        if (parts.length != FIELDS || !VERSION.equals(parts[0])) {
            throw new SlaDeadlinesException("malformed SLA job configuration '" + canonical + "', expected " + FIELDS
                    + " fields starting with " + VERSION);
        }
        return new SlaJobConfiguration(decode(parts[1]), decode(parts[2]), decode(parts[3]));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }
}
