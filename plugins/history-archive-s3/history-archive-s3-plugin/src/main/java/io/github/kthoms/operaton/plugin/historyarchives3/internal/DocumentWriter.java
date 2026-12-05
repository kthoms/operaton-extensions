/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import io.github.kthoms.operaton.plugin.historyarchives3.ArchivePart;
import io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchiveException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricDecisionInputInstance;
import org.operaton.bpm.engine.history.HistoricDecisionInstance;
import org.operaton.bpm.engine.history.HistoricDecisionOutputInstance;
import org.operaton.bpm.engine.history.HistoricExternalTaskLog;
import org.operaton.bpm.engine.history.HistoricIncident;
import org.operaton.bpm.engine.history.HistoricJobLog;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.history.HistoricTaskInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.history.UserOperationLogEntry;
import org.operaton.bpm.engine.task.Comment;
import org.operaton.bpm.engine.variable.value.BytesValue;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.SerializableValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Writes the archive document of one finished process instance as JSON, reading the history through
 * the engine's public services. Instances are stateless and thread-safe.
 *
 * <p>Parts that can hold many rows are read in pages that are ordered by a unique column, so the
 * memory use is bounded by the size of the written document, not by the history. The
 * {@code schemaVersion} field of the document is {@link #SCHEMA_VERSION}.
 */
public final class DocumentWriter {

    /** The version of the document layout; raised when a field is removed or changes meaning. */
    public static final int SCHEMA_VERSION = 1;

    private static final int PAGE_SIZE = 500;
    private static final JsonFactory JSON = new JsonFactory();

    private final Set<ArchivePart> parts;

    public DocumentWriter(Set<ArchivePart> parts) {
        this.parts = Set.copyOf(parts);
    }

    /**
     * Writes the document to the stream, which stays open.
     *
     * @param history the engine's history service
     * @param tasks the engine's task service
     * @param engineName the name of the engine
     * @param archivedAt when the archive is made
     * @param instance the finished process instance
     * @param out the target
     */
    public void write(
            HistoryService history,
            TaskService tasks,
            String engineName,
            Date archivedAt,
            HistoricProcessInstance instance,
            OutputStream out) {
        String id = instance.getId();
        try (JsonGenerator g = JSON.createGenerator(out)) {
            g.configure(JsonGenerator.Feature.AUTO_CLOSE_TARGET, false);
            g.writeStartObject();
            g.writeNumberField("schemaVersion", SCHEMA_VERSION);
            g.writeStringField("engine", engineName);
            g.writeStringField("archivedAt", iso(archivedAt));
            g.writeArrayFieldStart("parts");
            for (ArchivePart part : ArchivePart.values()) {
                if (parts.contains(part)) {
                    g.writeString(part.field());
                }
            }
            g.writeEndArray();
            g.writeFieldName("processInstance");
            writeProcessInstance(g, instance);

            if (parts.contains(ArchivePart.ACTIVITIES)) {
                paged(
                        g,
                        ArchivePart.ACTIVITIES,
                        (first, max) -> history.createHistoricActivityInstanceQuery()
                                .processInstanceId(id)
                                .orderPartiallyByOccurrence()
                                .asc()
                                .orderByHistoricActivityInstanceId()
                                .asc()
                                .listPage(first, max),
                        DocumentWriter::writeActivity);
            }
            if (parts.contains(ArchivePart.TASKS)) {
                paged(
                        g,
                        ArchivePart.TASKS,
                        (first, max) -> history.createHistoricTaskInstanceQuery()
                                .processInstanceId(id)
                                .orderByTaskId()
                                .asc()
                                .listPage(first, max),
                        DocumentWriter::writeTask);
            }
            if (parts.contains(ArchivePart.VARIABLES)) {
                paged(
                        g,
                        ArchivePart.VARIABLES,
                        (first, max) -> history.createHistoricVariableInstanceQuery()
                                .processInstanceId(id)
                                .disableCustomObjectDeserialization()
                                .orderByVariableId()
                                .asc()
                                .listPage(first, max),
                        DocumentWriter::writeVariable);
            }
            if (parts.contains(ArchivePart.INCIDENTS)) {
                paged(
                        g,
                        ArchivePart.INCIDENTS,
                        (first, max) -> history.createHistoricIncidentQuery()
                                .processInstanceId(id)
                                .orderByIncidentId()
                                .asc()
                                .listPage(first, max),
                        DocumentWriter::writeIncident);
            }
            if (parts.contains(ArchivePart.DECISIONS)) {
                paged(
                        g,
                        ArchivePart.DECISIONS,
                        (first, max) -> history.createHistoricDecisionInstanceQuery()
                                .processInstanceId(id)
                                .includeInputs()
                                .includeOutputs()
                                .disableCustomObjectDeserialization()
                                .orderByDecisionInstanceId()
                                .asc()
                                .listPage(first, max),
                        DocumentWriter::writeDecision);
            }
            // no unique sort column: read whole, the rows of one instance are few
            if (parts.contains(ArchivePart.USER_OPERATIONS)) {
                whole(
                        g,
                        ArchivePart.USER_OPERATIONS,
                        history.createUserOperationLogQuery()
                                .processInstanceId(id)
                                .orderByTimestamp()
                                .asc()
                                .list(),
                        DocumentWriter::writeUserOperation);
            }
            if (parts.contains(ArchivePart.JOB_LOGS)) {
                whole(
                        g,
                        ArchivePart.JOB_LOGS,
                        history.createHistoricJobLogQuery()
                                .processInstanceId(id)
                                .orderByTimestamp()
                                .asc()
                                .list(),
                        DocumentWriter::writeJobLog);
            }
            if (parts.contains(ArchivePart.EXTERNAL_TASK_LOGS)) {
                whole(
                        g,
                        ArchivePart.EXTERNAL_TASK_LOGS,
                        history.createHistoricExternalTaskLogQuery()
                                .processInstanceId(id)
                                .orderByTimestamp()
                                .asc()
                                .list(),
                        DocumentWriter::writeExternalTaskLog);
            }
            if (parts.contains(ArchivePart.COMMENTS)) {
                whole(g, ArchivePart.COMMENTS, commentsOf(history, tasks, id), DocumentWriter::writeComment);
            }
            g.writeEndObject();
        } catch (IOException e) {
            throw new HistoryArchiveException("Cannot write the archive document of process instance " + id, e);
        }
    }

    private static List<Comment> commentsOf(HistoryService history, TaskService tasks, String processInstanceId) {
        // the comments of the instance itself, then those of each of its tasks, ordered by time and id
        ArrayList<Comment> all = new ArrayList<>(tasks.getProcessInstanceComments(processInstanceId));
        for (HistoricTaskInstance task : history.createHistoricTaskInstanceQuery()
                .processInstanceId(processInstanceId)
                .list()) {
            for (Comment comment : tasks.getTaskComments(task.getId())) {
                if (all.stream().noneMatch(c -> c.getId().equals(comment.getId()))) {
                    all.add(comment);
                }
            }
        }
        all.sort(Comparator.comparing(Comment::getTime, Comparator.nullsFirst(Date::compareTo))
                .thenComparing(Comment::getId));
        return all;
    }

    // ---- array helpers ---------------------------------------------------------------------

    @FunctionalInterface
    private interface RowWriter<T> {
        void write(JsonGenerator g, T row) throws IOException;
    }

    private static <T> void paged(
            JsonGenerator g, ArchivePart part, BiFunction<Integer, Integer, List<T>> page, RowWriter<T> writer)
            throws IOException {
        g.writeArrayFieldStart(part.field());
        int first = 0;
        List<T> rows;
        do {
            rows = page.apply(first, PAGE_SIZE);
            for (T row : rows) {
                writer.write(g, row);
            }
            first += rows.size();
        } while (rows.size() == PAGE_SIZE);
        g.writeEndArray();
    }

    private static <T> void whole(JsonGenerator g, ArchivePart part, List<T> rows, RowWriter<T> writer)
            throws IOException {
        g.writeArrayFieldStart(part.field());
        for (T row : rows) {
            writer.write(g, row);
        }
        g.writeEndArray();
    }

    // ---- entities --------------------------------------------------------------------------

    private static void writeProcessInstance(JsonGenerator g, HistoricProcessInstance p) throws IOException {
        g.writeStartObject();
        s(g, "id", p.getId());
        s(g, "businessKey", p.getBusinessKey());
        s(g, "processDefinitionId", p.getProcessDefinitionId());
        s(g, "processDefinitionKey", p.getProcessDefinitionKey());
        s(g, "processDefinitionName", p.getProcessDefinitionName());
        n(g, "processDefinitionVersion", p.getProcessDefinitionVersion());
        d(g, "startTime", p.getStartTime());
        d(g, "endTime", p.getEndTime());
        d(g, "removalTime", p.getRemovalTime());
        n(g, "durationInMillis", p.getDurationInMillis());
        s(g, "startUserId", p.getStartUserId());
        s(g, "startActivityId", p.getStartActivityId());
        s(g, "endActivityId", p.getEndActivityId());
        s(g, "deleteReason", p.getDeleteReason());
        s(g, "superProcessInstanceId", p.getSuperProcessInstanceId());
        s(g, "rootProcessInstanceId", p.getRootProcessInstanceId());
        s(g, "restartedProcessInstanceId", p.getRestartedProcessInstanceId());
        s(g, "state", p.getState());
        s(g, "tenantId", p.getTenantId());
        g.writeEndObject();
    }

    private static void writeActivity(JsonGenerator g, HistoricActivityInstance a) throws IOException {
        g.writeStartObject();
        s(g, "id", a.getId());
        s(g, "parentActivityInstanceId", a.getParentActivityInstanceId());
        s(g, "activityId", a.getActivityId());
        s(g, "activityName", a.getActivityName());
        s(g, "activityType", a.getActivityType());
        s(g, "executionId", a.getExecutionId());
        s(g, "taskId", a.getTaskId());
        s(g, "calledProcessInstanceId", a.getCalledProcessInstanceId());
        s(g, "assignee", a.getAssignee());
        d(g, "startTime", a.getStartTime());
        d(g, "endTime", a.getEndTime());
        n(g, "durationInMillis", a.getDurationInMillis());
        g.writeBooleanField("completeScope", a.isCompleteScope());
        g.writeBooleanField("canceled", a.isCanceled());
        s(g, "tenantId", a.getTenantId());
        g.writeEndObject();
    }

    private static void writeTask(JsonGenerator g, HistoricTaskInstance t) throws IOException {
        g.writeStartObject();
        s(g, "id", t.getId());
        s(g, "taskDefinitionKey", t.getTaskDefinitionKey());
        s(g, "name", t.getName());
        s(g, "description", t.getDescription());
        s(g, "assignee", t.getAssignee());
        s(g, "owner", t.getOwner());
        s(g, "executionId", t.getExecutionId());
        s(g, "activityInstanceId", t.getActivityInstanceId());
        s(g, "parentTaskId", t.getParentTaskId());
        d(g, "startTime", t.getStartTime());
        d(g, "endTime", t.getEndTime());
        d(g, "dueDate", t.getDueDate());
        d(g, "followUpDate", t.getFollowUpDate());
        n(g, "durationInMillis", t.getDurationInMillis());
        g.writeNumberField("priority", t.getPriority());
        s(g, "deleteReason", t.getDeleteReason());
        s(g, "state", t.getTaskState());
        s(g, "tenantId", t.getTenantId());
        g.writeEndObject();
    }

    private static void writeVariable(JsonGenerator g, HistoricVariableInstance v) throws IOException {
        if (v.getErrorMessage() != null) {
            throw new HistoryArchiveException("The value of variable '" + v.getName() + "' (" + v.getId()
                    + ") of process instance " + v.getProcessInstanceId() + " cannot be read: " + v.getErrorMessage());
        }
        g.writeStartObject();
        s(g, "id", v.getId());
        s(g, "name", v.getName());
        s(g, "executionId", v.getExecutionId());
        s(g, "activityInstanceId", v.getActivityInstanceId());
        s(g, "taskId", v.getTaskId());
        d(g, "createTime", v.getCreateTime());
        s(g, "state", v.getState());
        s(g, "tenantId", v.getTenantId());
        g.writeFieldName("typedValue");
        writeTypedValue(g, v.getTypedValue(), "variable '" + v.getName() + "'");
        g.writeEndObject();
    }

    private static void writeIncident(JsonGenerator g, HistoricIncident i) throws IOException {
        g.writeStartObject();
        s(g, "id", i.getId());
        s(g, "incidentType", i.getIncidentType());
        s(g, "incidentMessage", i.getIncidentMessage());
        d(g, "createTime", i.getCreateTime());
        d(g, "endTime", i.getEndTime());
        s(g, "activityId", i.getActivityId());
        s(g, "failedActivityId", i.getFailedActivityId());
        s(g, "executionId", i.getExecutionId());
        s(g, "causeIncidentId", i.getCauseIncidentId());
        s(g, "rootCauseIncidentId", i.getRootCauseIncidentId());
        s(g, "configuration", i.getConfiguration());
        s(g, "jobDefinitionId", i.getJobDefinitionId());
        s(g, "annotation", i.getAnnotation());
        g.writeBooleanField("open", i.isOpen());
        g.writeBooleanField("resolved", i.isResolved());
        g.writeBooleanField("deleted", i.isDeleted());
        s(g, "tenantId", i.getTenantId());
        g.writeEndObject();
    }

    private static void writeDecision(JsonGenerator g, HistoricDecisionInstance d) throws IOException {
        g.writeStartObject();
        s(g, "id", d.getId());
        s(g, "decisionDefinitionId", d.getDecisionDefinitionId());
        s(g, "decisionDefinitionKey", d.getDecisionDefinitionKey());
        s(g, "decisionDefinitionName", d.getDecisionDefinitionName());
        d(g, "evaluationTime", d.getEvaluationTime());
        s(g, "userId", d.getUserId());
        s(g, "activityId", d.getActivityId());
        s(g, "activityInstanceId", d.getActivityInstanceId());
        s(g, "rootDecisionInstanceId", d.getRootDecisionInstanceId());
        n(g, "collectResultValue", d.getCollectResultValue());
        s(g, "tenantId", d.getTenantId());
        g.writeArrayFieldStart("inputs");
        for (HistoricDecisionInputInstance input : d.getInputs()) {
            checkReadable(input.getErrorMessage(), "input " + input.getClauseId(), d);
            g.writeStartObject();
            s(g, "id", input.getId());
            s(g, "clauseId", input.getClauseId());
            s(g, "clauseName", input.getClauseName());
            g.writeFieldName("typedValue");
            writeTypedValue(g, input.getTypedValue(), "input " + input.getClauseId() + " of decision " + d.getId());
            g.writeEndObject();
        }
        g.writeEndArray();
        g.writeArrayFieldStart("outputs");
        for (HistoricDecisionOutputInstance output : d.getOutputs()) {
            checkReadable(output.getErrorMessage(), "output " + output.getClauseId(), d);
            g.writeStartObject();
            s(g, "id", output.getId());
            s(g, "clauseId", output.getClauseId());
            s(g, "clauseName", output.getClauseName());
            s(g, "ruleId", output.getRuleId());
            n(g, "ruleOrder", output.getRuleOrder());
            s(g, "variableName", output.getVariableName());
            g.writeFieldName("typedValue");
            writeTypedValue(g, output.getTypedValue(), "output " + output.getClauseId() + " of decision " + d.getId());
            g.writeEndObject();
        }
        g.writeEndArray();
        g.writeEndObject();
    }

    private static void checkReadable(String errorMessage, String what, HistoricDecisionInstance decision) {
        if (errorMessage != null) {
            throw new HistoryArchiveException("The value of " + what + " of decision instance " + decision.getId()
                    + " cannot be read: " + errorMessage);
        }
    }

    private static void writeUserOperation(JsonGenerator g, UserOperationLogEntry e) throws IOException {
        g.writeStartObject();
        s(g, "id", e.getId());
        s(g, "operationId", e.getOperationId());
        s(g, "operationType", e.getOperationType());
        s(g, "entityType", e.getEntityType());
        s(g, "category", e.getCategory());
        s(g, "property", e.getProperty());
        s(g, "orgValue", e.getOrgValue());
        s(g, "newValue", e.getNewValue());
        s(g, "userId", e.getUserId());
        d(g, "timestamp", e.getTimestamp());
        s(g, "taskId", e.getTaskId());
        s(g, "executionId", e.getExecutionId());
        s(g, "jobId", e.getJobId());
        s(g, "externalTaskId", e.getExternalTaskId());
        s(g, "annotation", e.getAnnotation());
        s(g, "tenantId", e.getTenantId());
        g.writeEndObject();
    }

    private static void writeJobLog(JsonGenerator g, HistoricJobLog l) throws IOException {
        g.writeStartObject();
        s(g, "id", l.getId());
        d(g, "timestamp", l.getTimestamp());
        s(g, "jobId", l.getJobId());
        d(g, "jobDueDate", l.getJobDueDate());
        g.writeNumberField("jobRetries", l.getJobRetries());
        g.writeNumberField("jobPriority", l.getJobPriority());
        s(g, "jobExceptionMessage", l.getJobExceptionMessage());
        s(g, "jobDefinitionId", l.getJobDefinitionId());
        s(g, "jobDefinitionType", l.getJobDefinitionType());
        s(g, "activityId", l.getActivityId());
        s(g, "failedActivityId", l.getFailedActivityId());
        s(g, "executionId", l.getExecutionId());
        s(g, "hostname", l.getHostname());
        g.writeBooleanField("creationLog", l.isCreationLog());
        g.writeBooleanField("failureLog", l.isFailureLog());
        g.writeBooleanField("successLog", l.isSuccessLog());
        g.writeBooleanField("deletionLog", l.isDeletionLog());
        s(g, "tenantId", l.getTenantId());
        g.writeEndObject();
    }

    private static void writeExternalTaskLog(JsonGenerator g, HistoricExternalTaskLog l) throws IOException {
        g.writeStartObject();
        s(g, "id", l.getId());
        d(g, "timestamp", l.getTimestamp());
        s(g, "externalTaskId", l.getExternalTaskId());
        s(g, "topicName", l.getTopicName());
        s(g, "workerId", l.getWorkerId());
        n(g, "retries", l.getRetries());
        g.writeNumberField("priority", l.getPriority());
        s(g, "errorMessage", l.getErrorMessage());
        s(g, "activityId", l.getActivityId());
        s(g, "activityInstanceId", l.getActivityInstanceId());
        s(g, "executionId", l.getExecutionId());
        g.writeBooleanField("creationLog", l.isCreationLog());
        g.writeBooleanField("failureLog", l.isFailureLog());
        g.writeBooleanField("successLog", l.isSuccessLog());
        g.writeBooleanField("deletionLog", l.isDeletionLog());
        s(g, "tenantId", l.getTenantId());
        g.writeEndObject();
    }

    private static void writeComment(JsonGenerator g, Comment c) throws IOException {
        g.writeStartObject();
        s(g, "id", c.getId());
        s(g, "userId", c.getUserId());
        d(g, "time", c.getTime());
        s(g, "taskId", c.getTaskId());
        s(g, "message", c.getFullMessage());
        g.writeEndObject();
    }

    // ---- typed values ----------------------------------------------------------------------

    /**
     * Writes a typed value as {@code {"type": ..., "value": ...}}. Objects, JSON and XML are written
     * in their serialized form ({@code valueSerialized}), never deserialized; bytes and file content
     * are Base64. A value of an unknown kind fails: it is never dropped or stringified silently.
     */
    static void writeTypedValue(JsonGenerator g, TypedValue typed, String what) throws IOException {
        g.writeStartObject();
        g.writeStringField("type", typed.getType().getName());
        if (typed instanceof SerializableValue serializable) {
            s(g, "valueSerialized", serializable.getValueSerialized());
            if (typed instanceof ObjectValue object) {
                s(g, "objectTypeName", object.getObjectTypeName());
                s(g, "serializationDataFormat", object.getSerializationDataFormat());
            }
        } else if (typed instanceof FileValue file) {
            s(g, "filename", file.getFilename());
            s(g, "mimeType", file.getMimeType());
            s(g, "encoding", file.getEncoding());
            try (InputStream content = file.getValue()) {
                s(
                        g,
                        "valueBase64",
                        content == null ? null : Base64.getEncoder().encodeToString(content.readAllBytes()));
            }
        } else if (typed instanceof BytesValue bytes) {
            s(
                    g,
                    "valueBase64",
                    bytes.getValue() == null ? null : Base64.getEncoder().encodeToString(bytes.getValue()));
        } else {
            Object value = typed.getValue();
            g.writeFieldName("value");
            if (value == null) {
                g.writeNull();
            } else if (value instanceof String text) {
                g.writeString(text);
            } else if (value instanceof Boolean flag) {
                g.writeBoolean(flag);
            } else if (value instanceof Integer || value instanceof Short || value instanceof Byte) {
                g.writeNumber(((Number) value).intValue());
            } else if (value instanceof Long number) {
                g.writeNumber(number);
            } else if (value instanceof Double || value instanceof Float) {
                g.writeNumber(((Number) value).doubleValue());
            } else if (value instanceof Date date) {
                g.writeString(iso(date));
            } else {
                throw new HistoryArchiveException("The " + what + " has a value of type "
                        + value.getClass().getName() + " (" + typed.getType().getName()
                        + "), which the archive cannot represent");
            }
        }
        g.writeEndObject();
    }

    // ---- primitives ------------------------------------------------------------------------

    private static void s(JsonGenerator g, String name, String value) throws IOException {
        if (value == null) {
            g.writeNullField(name);
        } else {
            g.writeStringField(name, value);
        }
    }

    private static void d(JsonGenerator g, String name, Date value) throws IOException {
        s(g, name, value == null ? null : iso(value));
    }

    private static void n(JsonGenerator g, String name, Number value) throws IOException {
        if (value == null) {
            g.writeNullField(name);
        } else if (value instanceof Double || value instanceof Float) {
            g.writeNumberField(name, value.doubleValue());
        } else {
            g.writeNumberField(name, value.longValue());
        }
    }

    /** ISO 8601 in UTC with millisecond precision, for example {@code 2026-03-01T10:15:30.123Z}. */
    static String iso(Date date) {
        return DateTimeFormatter.ISO_INSTANT.format(date.toInstant());
    }
}
