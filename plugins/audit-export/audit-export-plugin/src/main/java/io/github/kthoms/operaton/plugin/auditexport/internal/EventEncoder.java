/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.internal;

import io.github.kthoms.operaton.plugin.auditexport.AuditEvent;
import io.github.kthoms.operaton.plugin.auditexport.AuditFormat;
import java.util.ArrayList;
import java.util.List;

/**
 * Renders events as JSON, CEF or RFC 5424 text. Stateless and thread-safe. Absent (null) fields are left out in every
 * format; the field names are the same in JSON and in the RFC 5424 structured data.
 */
public final class EventEncoder {

    /** Structured-data ID; 32473 is the enterprise number IANA reserves for documentation (RFC 5612). */
    public static final String SD_ID = "operatonAudit@32473";

    private final AuditFormat format;
    private final SyslogSettings syslog;
    private final String cefDeviceVersion;

    public EventEncoder(AuditFormat format, SyslogSettings syslog, String cefDeviceVersion) {
        this.format = format;
        this.syslog = syslog;
        this.cefDeviceVersion = cefDeviceVersion;
    }

    public AuditFormat format() {
        return format;
    }

    /**
     * One event as one line of text. With {@code syslogFrame} JSON and CEF become the message of an RFC 5424 line whose
     * structured data is empty ({@code -}), so the fields are carried once; without it they are returned bare. The
     * RFC 5424 format is always a syslog line with the fields as structured data and no message.
     */
    public String line(AuditEvent event, boolean syslogFrame) {
        return switch (format) {
            case JSON -> syslogFrame ? syslogLine(event, false, json(event)) : json(event);
            case CEF -> syslogFrame ? syslogLine(event, false, cef(event)) : cef(event);
            case RFC5424 -> syslogLine(event, true, null);
        };
    }

    /** The body of an HTTP request carrying a batch: a JSON array, or one line per event for CEF and RFC 5424. */
    public String httpBody(List<AuditEvent> batch) {
        if (format == AuditFormat.JSON) {
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < batch.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(json(batch.get(i)));
            }
            return sb.append(']').toString();
        }
        StringBuilder sb = new StringBuilder();
        for (AuditEvent event : batch) {
            sb.append(line(event, false)).append('\n');
        }
        return sb.toString();
    }

    public String httpContentType() {
        return format == AuditFormat.JSON ? "application/json" : "text/plain; charset=utf-8";
    }

    /** The event's fields in export order, absent ones left out. */
    static List<String[]> fields(AuditEvent e) {
        List<String[]> out = new ArrayList<>(27);
        add(out, "id", e.id());
        add(out, "timestamp", e.timestamp().toString());
        add(out, "engine", e.engine());
        add(out, "operationId", e.operationId());
        add(out, "userId", e.userId());
        add(out, "category", e.category());
        add(out, "entityType", e.entityType());
        add(out, "operationType", e.operationType());
        add(out, "property", e.property());
        add(out, "orgValue", e.orgValue());
        add(out, "newValue", e.newValue());
        add(out, "annotation", e.annotation());
        add(out, "tenantId", e.tenantId());
        add(out, "deploymentId", e.deploymentId());
        add(out, "processDefinitionId", e.processDefinitionId());
        add(out, "processDefinitionKey", e.processDefinitionKey());
        add(out, "processInstanceId", e.processInstanceId());
        add(out, "rootProcessInstanceId", e.rootProcessInstanceId());
        add(out, "executionId", e.executionId());
        add(out, "caseDefinitionId", e.caseDefinitionId());
        add(out, "caseInstanceId", e.caseInstanceId());
        add(out, "caseExecutionId", e.caseExecutionId());
        add(out, "taskId", e.taskId());
        add(out, "jobId", e.jobId());
        add(out, "jobDefinitionId", e.jobDefinitionId());
        add(out, "batchId", e.batchId());
        add(out, "externalTaskId", e.externalTaskId());
        return out;
    }

    private static void add(List<String[]> out, String name, String value) {
        if (value != null) {
            out.add(new String[] {name, value});
        }
    }

    // ---- JSON

    static String json(AuditEvent event) {
        StringBuilder sb = new StringBuilder(256).append('{');
        boolean first = true;
        for (String[] field : fields(event)) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            jsonString(sb, field[0]);
            sb.append(':');
            jsonString(sb, field[1]);
        }
        return sb.append('}').toString();
    }

    private static void jsonString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    // ---- CEF

    String cef(AuditEvent e) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("CEF:0|Operaton|Operaton BPM|");
        cefHeader(sb, cefDeviceVersion).append('|');
        cefHeader(sb, e.entityType() + "." + e.operationType()).append('|');
        cefHeader(sb, e.entityType() + " " + e.operationType()).append('|');
        sb.append(cefSeverity(e.entityType())).append('|');
        List<String> ext = new ArrayList<>();
        extension(ext, "rt", String.valueOf(e.timestamp().toEpochMilli()));
        extension(ext, "externalId", e.id());
        extension(ext, "suser", e.userId());
        extension(ext, "act", e.operationType());
        extension(ext, "cat", e.category());
        label(ext, "cs1", "entityType", e.entityType());
        label(ext, "cs2", "property", e.property());
        label(ext, "cs3", "orgValue", e.orgValue());
        label(ext, "cs4", "newValue", e.newValue());
        label(ext, "cs5", "operationId", e.operationId());
        label(ext, "cs6", "processInstanceId", e.processInstanceId());
        label(ext, "flexString1", "processDefinitionKey", e.processDefinitionKey());
        label(ext, "flexString2", "taskId", e.taskId());
        extension(ext, "dvchost", e.engine());
        String context = context(e);
        if (!context.isEmpty()) {
            extension(ext, "msg", context);
        }
        sb.append(String.join(" ", ext));
        return sb.toString();
    }

    /** The context ids that have no CEF dictionary field, as {@code key=value} text. */
    private static String context(AuditEvent e) {
        StringBuilder sb = new StringBuilder();
        append(sb, "tenantId", e.tenantId());
        append(sb, "annotation", e.annotation());
        append(sb, "deploymentId", e.deploymentId());
        append(sb, "processDefinitionId", e.processDefinitionId());
        append(sb, "rootProcessInstanceId", e.rootProcessInstanceId());
        append(sb, "executionId", e.executionId());
        append(sb, "caseDefinitionId", e.caseDefinitionId());
        append(sb, "caseInstanceId", e.caseInstanceId());
        append(sb, "caseExecutionId", e.caseExecutionId());
        append(sb, "jobId", e.jobId());
        append(sb, "jobDefinitionId", e.jobDefinitionId());
        append(sb, "batchId", e.batchId());
        append(sb, "externalTaskId", e.externalTaskId());
        return sb.toString();
    }

    private static void append(StringBuilder sb, String key, String value) {
        if (value != null) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(key).append('=').append(value);
        }
    }

    private static int cefSeverity(String entityType) {
        if (entityType == null) {
            return 3;
        }
        return switch (entityType) {
            case "AuditExport" -> 8; // the exporter's own gap event
            case "Authorization", "User", "Group", "GroupMembership", "Tenant", "TenantMembership" -> 5;
            default -> 3;
        };
    }

    private static StringBuilder cefHeader(StringBuilder sb, String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' || c == '|') {
                sb.append('\\');
            }
            if (c == '\n' || c == '\r') {
                sb.append(' ');
            } else if (isControl(c)) {
                controlEscape(sb, c);
            } else {
                sb.append(c);
            }
        }
        return sb;
    }

    /**
     * C0 and C1 controls, DEL and the Unicode line and paragraph separators: a SIEM console may interpret them (terminal
     * escapes) or split a line on them, so CEF and RFC 5424 values carry them as the visible text {@code \\uXXXX} (a
     * literal backslash, which both formats escape, followed by the code). JSON escapes them its own way.
     */
    private static boolean isControl(char c) {
        return c < 0x20 || (c >= 0x7f && c <= 0x9f) || c == '\u2028' || c == '\u2029';
    }

    private static void controlEscape(StringBuilder sb, char c) {
        sb.append("\\\\u").append(String.format("%04x", (int) c));
    }

    private static void label(List<String> ext, String key, String label, String value) {
        if (value != null) {
            ext.add(key + "Label=" + cefValue(label));
            ext.add(key + "=" + cefValue(value));
        }
    }

    private static void extension(List<String> ext, String key, String value) {
        if (value != null) {
            ext.add(key + "=" + cefValue(value));
        }
    }

    private static String cefValue(String value) {
        StringBuilder sb = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '=' -> sb.append("\\=");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                default -> {
                    if (isControl(c)) {
                        controlEscape(sb, c);
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    // ---- RFC 5424

    /** {@code <PRI>1 TIMESTAMP HOSTNAME APP-NAME PROCID MSGID [structured data] MSG}; the message is optional. */
    private String syslogLine(AuditEvent e, boolean structuredData, String message) {
        StringBuilder sb = new StringBuilder(384);
        sb.append('<').append(syslog.priority()).append(">1 ");
        sb.append(e.timestamp()).append(' ');
        sb.append(syslog.hostname()).append(' ');
        sb.append(syslog.appName()).append(" - ");
        sb.append(msgId(e)).append(' ');
        if (structuredData) {
            sb.append('[').append(SD_ID);
            for (String[] field : fields(e)) {
                sb.append(' ').append(field[0]).append("=\"");
                sdValue(sb, field[1]);
                sb.append('"');
            }
            sb.append(']');
        } else {
            sb.append('-');
        }
        if (message != null) {
            sb.append(' ').append(message);
        }
        return sb.toString();
    }

    private static String msgId(AuditEvent e) {
        StringBuilder sb = new StringBuilder();
        String raw = e.entityType() + "." + e.operationType();
        for (int i = 0; i < raw.length() && sb.length() < 32; i++) {
            char c = raw.charAt(i);
            sb.append(c >= 33 && c <= 126 ? c : '_');
        }
        return sb.toString();
    }

    private static void sdValue(StringBuilder sb, String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"', '\\', ']' -> sb.append('\\').append(c);
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                default -> {
                    if (isControl(c)) {
                        controlEscape(sb, c);
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
    }
}
