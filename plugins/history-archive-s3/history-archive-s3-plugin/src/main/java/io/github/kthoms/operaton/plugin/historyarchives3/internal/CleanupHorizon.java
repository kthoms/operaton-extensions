/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import java.time.Duration;
import java.util.Comparator;
import java.util.Optional;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.repository.ProcessDefinition;

/**
 * What the sweep needs to know about the engine's history cleanup besides the removal times on the
 * instance rows: whether cleanup is removal-time based, and, for a sweep that comes late, how soon an
 * instance that finished after the previous sweep can have been removed.
 *
 * <p>The removal time of every instance of a process instance tree is the one of its root (the root's
 * end, or start with the strategy {@code start}, plus the root definition's time to live), so the
 * bound is taken over <em>all</em> deployed process definitions, whatever the sweep's filters: any of
 * them can be the root of a swept instance. Stateless.
 */
public final class CleanupHorizon {

    /**
     * A time to live and where it comes from.
     *
     * @param days the time to live in days, as the engine counts it
     * @param source the process definition that has it
     */
    public record Ttl(int days, String source) {

        /** The time to live as a duration. */
        public Duration duration() {
            return Duration.ofDays(days);
        }

        /** The ISO 8601 form the engine accepts, e.g. {@code P30D}. */
        public String iso() {
            return "P" + days + "D";
        }
    }

    private CleanupHorizon() {}

    /**
     * Whether the engine cleans history by end time and definition time to live ({@code endTimeBased})
     * instead of by the removal time on each row.
     *
     * @param configuration the engine configuration
     * @return {@code true} for {@code endTimeBased}
     */
    public static boolean isEndTimeBased(ProcessEngineConfigurationImpl configuration) {
        return ProcessEngineConfiguration.HISTORY_CLEANUP_STRATEGY_END_TIME_BASED.equals(
                configuration.getHistoryCleanupStrategy());
    }

    /** The message for a sweep with the {@code endTimeBased} cleanup strategy. */
    public static String endTimeBasedRefusal() {
        return "The archive sweep needs the engine's removal-time based history cleanup (historyCleanupStrategy"
                + " 'removalTimeBased', the default): with 'endTimeBased' cleanup the history rows carry no removal"
                + " time, so the sweep cannot tell which instances cleanup removes first nor report the ones it"
                + " removed before the sweep took them. Use the default strategy, or archive with"
                + " HistoryArchive.archive(ArchiveRequest)/archiveNow and no sweep";
    }

    /**
     * The smallest history time to live of all deployed process definitions that is longer than
     * {@code longerThan}. Lists every deployed definition: called at engine start and by a sweep that
     * comes late, not by every sweep.
     *
     * @param commandContext the running command
     * @param longerThan only definitions whose time to live exceeds it count
     * @return the smallest such time to live, or empty if there is none
     */
    public static Optional<Ttl> smallestRootTtlLongerThan(CommandContext commandContext, Duration longerThan) {
        return HistoryReads.unrestricted(
                commandContext,
                () ->
                        commandContext
                                .getProcessEngineConfiguration()
                                .getRepositoryService()
                                .createProcessDefinitionQuery()
                                .list()
                                .stream()
                                .filter(definition -> definition.getHistoryTimeToLive() != null
                                        && Duration.ofDays(definition.getHistoryTimeToLive())
                                                        .compareTo(longerThan)
                                                > 0)
                                .min(Comparator.comparingInt(ProcessDefinition::getHistoryTimeToLive))
                                .map(definition -> new Ttl(definition.getHistoryTimeToLive(), describe(definition))));
    }

    private static String describe(ProcessDefinition definition) {
        return "process definition '" + definition.getKey() + "' version " + definition.getVersion()
                + (definition.getTenantId() != null ? " of tenant '" + definition.getTenantId() + "'" : "")
                + " (" + definition.getId() + ")";
    }
}
