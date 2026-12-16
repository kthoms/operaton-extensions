/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import io.github.kthoms.operaton.plugin.historyarchives3.ArchiveRequest;
import io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchiveException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.batch.Batch;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.history.HistoricProcessInstanceQuery;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.persistence.entity.PropertyEntity;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.repository.ProcessDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Selects finished process instances and creates archive batches, for explicit requests and for the
 * scheduled sweep. Stateless and thread-safe; the sweep's state lives in engine properties.
 *
 * <p><b>Main window.</b> A cursor marks the end time up to which instances are in a batch. A sweep
 * takes the instances that finished at or after the cursor and at or before {@code now - minAge},
 * oldest first, at most {@code sweepMaxInstances}, puts them into one batch and moves the cursor, all
 * in one transaction. {@code minAge} keeps the cursor behind transactions that commit late.
 *
 * <p><b>Removal times.</b> The engine's (removal-time based) history cleanup deletes the history of
 * an instance once the removal time on its row ({@code REMOVAL_TIME_}, set from the root instance of
 * its tree) is reached. When the main window is full (the sweep is behind), the sweep also takes the
 * instances beyond the window whose removal time comes before {@code now + lookahead} (the urgent
 * lane, lookahead = 2 x interval + minAge), so a backlog never starves instances that are about to be
 * cleaned; they are taken again, and skipped, when the main window reaches them. The sweep records
 * the earliest removal time of what it left behind, and the time of the run.
 *
 * <p><b>Reports.</b> The next sweep compares that with {@code now}: an instance left behind whose
 * removal time passed, or (for a sweep that comes later than the lookahead) instances that finished
 * after the previous run and whose root's time to live has passed since, may have been removed before
 * the sweep took them. That, and instances that were due for cleanup already when the sweep took them
 * (time to live shorter than the cadence, removal-time strategy {@code start}), raise an incident of
 * type {@value CleanupReports#INCIDENT_TYPE} (see {@link CleanupReports}). A report never stops the
 * sweep: archiving goes on. The first sweep logs instead (what cleanup removed before the plugin swept
 * was never the sweep's to archive), and marks the engine as initialised: a cursor that disappears
 * afterwards stops the sweep instead of restarting it silently.
 *
 * <p>Every read runs through {@link HistoryReads}: what is selected never depends on the caller's
 * authorizations or tenants; the entry points require the permission to create a batch instead.
 */
public final class Sweeper {

    /** Name of the engine property that holds the sweep cursor (ISO 8601 instant). */
    public static final String CURSOR_PROPERTY = "history-archive-s3.sweep.cursor";

    /** Name of the engine property that marks that the sweep ran (ISO 8601 instant of its first run). */
    public static final String INITIALIZED_PROPERTY = "history-archive-s3.sweep.initialized";

    /** Name of the engine property that holds what the previous sweep left behind (see {@link SweepState}). */
    public static final String STATE_PROPERTY = "history-archive-s3.sweep.state";

    private static final Logger LOG = LoggerFactory.getLogger(Sweeper.class);
    private static final Duration TIE_MARGIN = Duration.ofMillis(1);
    private static final Instant EARLIEST = Instant.parse("1900-01-01T00:00:00Z");

    private final Settings settings;
    private final ArchiveBatches batches;
    private final Set<String> warnedDefinitions = ConcurrentHashMap.newKeySet();
    private volatile String deploymentsSeen;

    public Sweeper(Settings settings, ArchiveBatches batches) {
        this.settings = settings;
        this.batches = batches;
    }

    /**
     * Creates a batch for an explicit request.
     *
     * @param commandContext the running command
     * @param request the request
     * @return the batch, or empty if no instance matched
     */
    public Optional<Batch> archive(CommandContext commandContext, ArchiveRequest request) {
        HistoryReads.requireArchivePermission(commandContext);
        return HistoryReads.unrestricted(commandContext, () -> archiveUnrestricted(commandContext, request));
    }

    private Optional<Batch> archiveUnrestricted(CommandContext commandContext, ArchiveRequest request) {
        if (!request.processInstanceIds().isEmpty()) {
            return Optional.of(batches.create(commandContext, List.copyOf(request.processInstanceIds())));
        }
        HistoricProcessInstanceQuery query = finished(commandContext)
                .orderByProcessInstanceEndTime()
                .asc()
                .orderByProcessInstanceId()
                .asc();
        if (request.finishedAfter() != null) {
            query.finishedAfter(Date.from(request.finishedAfter()));
        }
        if (request.finishedBefore() != null) {
            query.finishedBefore(Date.from(request.finishedBefore()));
        }
        applyFilters(query, request.processDefinitionKeys(), request.tenantIds());
        List<HistoricProcessInstance> found = request.limit() > 0 ? query.listPage(0, request.limit()) : query.list();
        if (found.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(batches.create(
                commandContext,
                found.stream().map(HistoricProcessInstance::getId).toList()));
    }

    /**
     * Runs one sweep: creates a batch for the instances after the cursor (and, when it is behind, for the
     * instances whose removal time comes soon) and moves the cursor.
     *
     * @param commandContext the running command
     * @return the batch, or empty if nothing is due
     * @throws HistoryArchiveException with the engine's {@code endTimeBased} cleanup strategy, or when
     *     the cursor disappeared after the sweep had run
     */
    public Optional<Batch> sweep(CommandContext commandContext) {
        HistoryReads.requireArchivePermission(commandContext);
        return HistoryReads.unrestricted(commandContext, () -> sweepUnrestricted(commandContext));
    }

    private Optional<Batch> sweepUnrestricted(CommandContext commandContext) {
        if (CleanupHorizon.isEndTimeBased(commandContext.getProcessEngineConfiguration())) {
            throw new HistoryArchiveException(CleanupHorizon.endTimeBasedRefusal());
        }
        PropertyEntity cursorProperty = property(commandContext, CURSOR_PROPERTY);
        PropertyEntity initialized = property(commandContext, INITIALIZED_PROPERTY);
        PropertyEntity stateProperty = property(commandContext, STATE_PROPERTY);
        if (cursorProperty == null && initialized != null) {
            throw new HistoryArchiveException("The engine property " + CURSOR_PROPERTY + " is missing, but the archive"
                    + " sweep has run since " + initialized.getValue() + ": starting again from sweep-start-from would"
                    + " hide which instances it took. Set the cursor with HistoryArchive.resetSweepCursor(instant), to"
                    + " the end time up to which instances were swept, and retry");
        }
        boolean first = initialized == null;
        Instant cursor = cursorProperty != null ? parseCursor(cursorProperty.getValue()) : settings.sweepStartFrom();
        Instant now = ClockUtil.getCurrentTime().toInstant();
        Instant upper = now.minus(settings.sweepMinAge());
        warnAboutShortTimeToLives(commandContext);
        SweepState previous = stateProperty == null ? null : SweepState.parse(stateProperty.getValue());
        if (!first && previous != null) {
            reportGaps(commandContext, previous, now);
        }

        List<HistoricProcessInstance> found;
        Instant newCursor;
        boolean behind;
        if (upper.isBefore(cursor)) {
            found = List.of();
            newCursor = cursor;
            behind = false;
        } else {
            // the engine's finishedAfter and finishedBefore are both inclusive: the window is [cursor, upper]
            HistoricProcessInstanceQuery query = finished(commandContext)
                    .finishedAfter(Date.from(cursor))
                    .finishedBefore(Date.from(upper))
                    .orderByProcessInstanceEndTime()
                    .asc()
                    .orderByProcessInstanceId()
                    .asc();
            applyFilters(query, settings.sweepProcessDefinitionKeys(), settings.sweepTenantIds());
            found = query.listPage(0, settings.sweepMaxInstances());
            behind = found.size() >= settings.sweepMaxInstances();
            if (!behind) {
                // the window held everything up to 'upper'; instants have millisecond precision
                newCursor = upper.plus(TIE_MARGIN);
            } else {
                Instant firstEnd = found.get(0).getEndTime().toInstant();
                Instant last = found.get(found.size() - 1).getEndTime().toInstant();
                if (last.equals(firstEnd)) {
                    // a full window that ends where it starts: more instances than sweepMaxInstances share one end
                    // time (one millisecond, or one second on a database that stores seconds). Taking them all is
                    // the only way past that end time, so this batch holds every instance with it: the one case in
                    // which the main window exceeds sweepMaxInstances, bounded by the instances of one end time.
                    HistoricProcessInstanceQuery ties = finished(commandContext)
                            .finishedAfter(Date.from(last))
                            .finishedBefore(Date.from(last))
                            .orderByProcessInstanceId()
                            .asc();
                    applyFilters(ties, settings.sweepProcessDefinitionKeys(), settings.sweepTenantIds());
                    found = ties.list();
                    newCursor = last.plus(TIE_MARGIN);
                    LOG.info(
                            "{} process instances share the end time {}: the sweep puts all of them into one batch,"
                                    + " more than sweepMaxInstances ({})",
                            found.size(),
                            last,
                            settings.sweepMaxInstances());
                } else {
                    // the next window starts at the last end time: the instances that share it are taken again
                    // (an archive that exists is skipped), and none is lost at the edge
                    newCursor = last;
                }
            }
        }

        Instant takenUpTo = null;
        Instant nextDeadline = null;
        List<HistoricProcessInstance> urgent = List.of();
        if (behind && !upper.isBefore(newCursor)) {
            RemovalTimeQueries removal = new RemovalTimeQueries(commandContext, settings);
            RemovalTimeQueries.Exclusion exclusion = previous != null && previous.takenUpTo() != null
                    ? new RemovalTimeQueries.Exclusion(previous.takenUpTo(), previous.upper())
                    : null;
            takenUpTo = urgentLimit(removal, newCursor, upper, now.plus(lookahead()), exclusion);
            urgent = removal.dueBy(newCursor, upper, takenUpTo, exclusion);
            nextDeadline = removal.earliestAfter(newCursor, upper, takenUpTo, exclusion).stream()
                    .findFirst()
                    .map(instance -> instance.getRemovalTime().toInstant())
                    .orElse(null);
            if (!urgent.isEmpty()) {
                LOG.info(
                        "The archive sweep is behind (cursor {}); it also takes {} instances whose removal time comes"
                                + " before {}",
                        newCursor,
                        urgent.size(),
                        takenUpTo);
            }
        }
        Map<String, HistoricProcessInstance> taken = new LinkedHashMap<>();
        found.forEach(instance -> taken.put(instance.getId(), instance));
        urgent.stream()
                .sorted(Comparator.comparing(HistoricProcessInstance::getRemovalTime)
                        .thenComparing(HistoricProcessInstance::getEndTime)
                        .thenComparing(HistoricProcessInstance::getId))
                .forEach(instance -> taken.putIfAbsent(instance.getId(), instance));

        reportDueInstances(commandContext, first, taken.values(), now, settings.incidentMessageLimit());
        storeProperty(commandContext, cursorProperty, CURSOR_PROPERTY, newCursor.toString());
        storeProperty(
                commandContext,
                stateProperty,
                STATE_PROPERTY,
                new SweepState(now, upper, takenUpTo, nextDeadline).format());
        if (first) {
            storeProperty(commandContext, null, INITIALIZED_PROPERTY, now.toString());
        }

        if (taken.isEmpty()) {
            return Optional.empty();
        }
        Batch batch = batches.create(commandContext, List.copyOf(taken.keySet()));
        LOG.debug(
                "Sweep created archive batch {} for {} process instances, cursor now {}",
                batch.getId(),
                taken.size(),
                newCursor);
        return Optional.of(batch);
    }

    /**
     * The removal time up to which the urgent lane takes instances: {@code until}, or less if more than
     * {@code sweepMaxInstances} are due by then (the largest bound that keeps the lane within the maximum,
     * found with counts; instances that share one removal time are taken together).
     */
    private Instant urgentLimit(
            RemovalTimeQueries removal,
            Instant fromEnd,
            Instant toEnd,
            Instant until,
            RemovalTimeQueries.Exclusion exclusion) {
        int max = settings.sweepMaxInstances();
        if (removal.countDueBy(fromEnd, toEnd, until, exclusion) <= max) {
            return until;
        }
        long low = EARLIEST.toEpochMilli();
        long high = until.toEpochMilli();
        if (removal.countDueBy(fromEnd, toEnd, EARLIEST, exclusion) > max) {
            return EARLIEST;
        }
        // invariant: count(low) <= max < count(high)
        while (high - low > 1) {
            long middle = low + (high - low) / 2;
            if (removal.countDueBy(fromEnd, toEnd, Instant.ofEpochMilli(middle), exclusion) <= max) {
                low = middle;
            } else {
                high = middle;
            }
        }
        Instant bound = Instant.ofEpochMilli(low);
        return removal.countDueBy(fromEnd, toEnd, bound, exclusion) > 0 ? bound : Instant.ofEpochMilli(high);
    }

    /** Reports, once, that cleanup may have removed instances while the sweep was not running. */
    private void reportGaps(CommandContext commandContext, SweepState previous, Instant now) {
        List<String> reasons = new ArrayList<>();
        if (previous.nextDeadline() != null && !previous.nextDeadline().isAfter(now)) {
            reasons.add("instances that the previous sweep left for later have removal times from "
                    + previous.nextDeadline() + " on, which have passed");
        }
        Duration lookahead = lookahead();
        if (Duration.between(previous.at(), now).compareTo(lookahead) > 0) {
            CleanupHorizon.smallestRootTtlLongerThan(commandContext, lookahead)
                    .filter(ttl -> !previous.upper().plus(ttl.duration()).isAfter(now))
                    .ifPresent(ttl -> reasons.add("instances that finished between " + previous.upper() + " and "
                            + now.minus(ttl.duration()) + " (after the previous sweep's window) can have been removed,"
                            + " since their process instance tree may have the time to live " + ttl.iso() + " of "
                            + ttl.source()));
        }
        if (reasons.isEmpty()) {
            return;
        }
        CleanupReports.report(
                commandContext,
                CleanupReports.GAP,
                null,
                "History cleanup may have removed process instances before the archive sweep took them: the previous"
                        + " sweep ran at " + previous.at() + ", this one at " + now + "; " + String.join("; ", reasons)
                        + ". The sweep goes on and archives what is still there. Find out why it ran late (an incident"
                        + " of the sweep timer, a stopped job executor), check the archive for the instances of that"
                        + " time, then resolve this incident with HistoryArchive.acceptCleanupGap()",
                settings.incidentMessageLimit());
    }

    /**
     * Reports instances that were due for cleanup already when the sweep took them: others like them may
     * have been removed first. Once per process definition while its incident is open; the first sweep
     * logs instead.
     */
    private static void reportDueInstances(
            CommandContext commandContext,
            boolean first,
            Collection<HistoricProcessInstance> taken,
            Instant now,
            int incidentMessageLimit) {
        Map<String, List<HistoricProcessInstance>> dueByDefinition = new LinkedHashMap<>();
        for (HistoricProcessInstance instance : taken) {
            if (instance.getRemovalTime() != null
                    && !instance.getRemovalTime().toInstant().isAfter(now)) {
                dueByDefinition
                        .computeIfAbsent(instance.getProcessDefinitionId(), id -> new ArrayList<>())
                        .add(instance);
            }
        }
        dueByDefinition.forEach((definitionId, due) -> {
            HistoricProcessInstance example = due.get(0);
            String message = due.size() + " process instances of process definition " + definitionId + " (e.g. "
                    + example.getId() + ", removal time "
                    + example.getRemovalTime().toInstant()
                    + ") were due for history cleanup already when the archive sweep took them at " + now
                    + ": they are archived now, but cleanup may have removed others of this definition (or of"
                    + " their process instance trees) before the sweep took them. A history time to live shorter than"
                    + " sweep-interval plus sweep-min-age, or the removal-time strategy 'start', causes this. Resolve"
                    + " this incident with HistoryArchive.acceptCleanupGap() once checked";
            if (first) {
                LOG.warn("The first archive sweep: {}", message);
            } else {
                CleanupReports.report(
                        commandContext,
                        CleanupReports.DUE + definitionId,
                        example.getTenantId(),
                        message,
                        incidentMessageLimit);
            }
        });
    }

    /**
     * Logs at WARN, once per process definition and node, every deployed definition whose history time to
     * live (P0D included) is shorter than twice {@code sweepInterval + sweepMinAge}: its instances can be
     * removed by cleanup before the sweep takes them, often without a trace. Lists the definitions only
     * when the deployments changed since the last check (their number or the latest one), so it is cheap
     * on every sweep and catches definitions deployed after the engine started. A time to live changed
     * later through {@code RepositoryService.updateProcessDefinitionHistoryTimeToLive} is seen with the
     * next deployment or engine start.
     *
     * @param commandContext the running command
     */
    public void warnAboutShortTimeToLives(CommandContext commandContext) {
        HistoryReads.unrestricted(commandContext, () -> {
            RepositoryService repository =
                    commandContext.getProcessEngineConfiguration().getRepositoryService();
            List<Deployment> latest = repository
                    .createDeploymentQuery()
                    .orderByDeploymentTime()
                    .desc()
                    .listPage(0, 1);
            String seen = repository.createDeploymentQuery().count() + ":"
                    + (latest.isEmpty() ? "" : latest.get(0).getId());
            if (seen.equals(deploymentsSeen)) {
                return null;
            }
            Duration twice = cadence().multipliedBy(2);
            for (ProcessDefinition definition :
                    repository.createProcessDefinitionQuery().list()) {
                Integer days = definition.getHistoryTimeToLive();
                if (days != null
                        && Duration.ofDays(days).compareTo(twice) < 0
                        && warnedDefinitions.add(definition.getId())) {
                    LOG.warn(
                            "History Archive S3: process definition '{}' version {} ({}) has the history time to live"
                                    + " P{}D, less than twice sweep-interval plus sweep-min-age ({}): history cleanup can"
                                    + " remove its instances (and those of the trees it is the root of) before the"
                                    + " sweep takes them, usually without a trace; archive them explicitly, raise the"
                                    + " time to live, or shorten the sweep cadence",
                            definition.getKey(),
                            definition.getVersion(),
                            definition.getId(),
                            days,
                            cadence());
                }
            }
            deploymentsSeen = seen;
            return null;
        });
    }

    /**
     * Logs at ERROR when the stored state shows that instances the last sweep left for later are already
     * past their removal time (the next sweep reports it as an incident).
     *
     * @param commandContext the running command
     */
    public void reportAtStart(CommandContext commandContext) {
        PropertyEntity stateProperty = property(commandContext, STATE_PROPERTY);
        if (stateProperty == null) {
            return;
        }
        SweepState state = SweepState.parse(stateProperty.getValue());
        Instant now = ClockUtil.getCurrentTime().toInstant();
        if (state.nextDeadline() != null && !state.nextDeadline().isAfter(now)) {
            LOG.error(
                    "History Archive S3: the last archive sweep ran at {} and left instances for later whose removal"
                            + " times from {} on have passed: history cleanup may remove them before the next sweep;"
                            + " check that the job executor runs the sweep timer",
                    state.at(),
                    state.nextDeadline());
        }
    }

    /** The sweep interval plus the sweep min age: how long a finished instance waits for its batch at most. */
    public Duration cadence() {
        return (settings.sweepInterval() != null ? settings.sweepInterval() : Duration.ZERO)
                .plus(settings.sweepMinAge());
    }

    /** How far ahead of {@code now} the urgent lane takes instances by removal time: 2 x interval + min age. */
    Duration lookahead() {
        return (settings.sweepInterval() != null ? settings.sweepInterval().multipliedBy(2) : Duration.ZERO)
                .plus(settings.sweepMinAge());
    }

    /**
     * What a sweep leaves for the next one.
     *
     * @param at when it ran
     * @param upper the upper end of its window ({@code at - minAge})
     * @param takenUpTo the removal time up to which its urgent lane took instances, or {@code null}
     * @param nextDeadline the earliest removal time of an instance it left behind, or {@code null}
     */
    record SweepState(Instant at, Instant upper, Instant takenUpTo, Instant nextDeadline) {

        String format() {
            return "at=" + at + ";upper=" + upper + ";taken=" + orDash(takenUpTo) + ";next=" + orDash(nextDeadline);
        }

        static SweepState parse(String value) {
            Map<String, String> fields = new LinkedHashMap<>();
            for (String field : String.valueOf(value).split(";")) {
                int equals = field.indexOf('=');
                if (equals > 0) {
                    fields.put(field.substring(0, equals), field.substring(equals + 1));
                }
            }
            return new SweepState(
                    instant(STATE_PROPERTY, fields.get("at"), false),
                    instant(STATE_PROPERTY, fields.get("upper"), false),
                    instant(STATE_PROPERTY, fields.get("taken"), true),
                    instant(STATE_PROPERTY, fields.get("next"), true));
        }

        private static String orDash(Instant instant) {
            return instant == null ? "-" : instant.toString();
        }

        private static Instant instant(String property, String value, boolean optional) {
            if (optional && "-".equals(value)) {
                return null;
            }
            return parseInstant(property, value);
        }
    }

    /** The cursor of the sweep, or empty before the first sweep. */
    public Optional<Instant> cursor(CommandContext commandContext) {
        PropertyEntity property = commandContext.getPropertyManager().findPropertyById(CURSOR_PROPERTY);
        return property == null ? Optional.empty() : Optional.of(parseCursor(property.getValue()));
    }

    private static PropertyEntity property(CommandContext commandContext, String name) {
        return commandContext.getPropertyManager().findPropertyById(name);
    }

    private static void storeProperty(
            CommandContext commandContext, PropertyEntity existing, String name, String value) {
        if (existing == null) {
            commandContext.getDbEntityManager().insert(new PropertyEntity(name, value));
        } else {
            existing.setValue(value);
        }
    }

    private static Instant parseCursor(String value) {
        return parseInstant(CURSOR_PROPERTY, value);
    }

    private static Instant parseInstant(String property, String value) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new IllegalStateException(
                    "The engine property " + property + " holds '" + value
                            + "', which is not an ISO 8601 instant; correct it"
                            + (CURSOR_PROPERTY.equals(property)
                                    ? " with HistoryArchive.resetSweepCursor(instant), to the end time up to which"
                                            + " instances were swept (deleting it does not restart the sweep)"
                                    : " with ManagementService.setProperty, or delete it (the next sweep then reports"
                                            + " nothing for the time before it)"),
                    e);
        }
    }

    private static HistoricProcessInstanceQuery finished(CommandContext commandContext) {
        return commandContext
                .getProcessEngineConfiguration()
                .getHistoryService()
                .createHistoricProcessInstanceQuery()
                .finished();
    }

    private static void applyFilters(HistoricProcessInstanceQuery query, Set<String> keys, Set<String> tenants) {
        if (!keys.isEmpty()) {
            query.processDefinitionKeyIn(keys.toArray(String[]::new));
        }
        if (!tenants.isEmpty()) {
            query.tenantIdIn(tenants.toArray(String[]::new));
        }
    }
}
