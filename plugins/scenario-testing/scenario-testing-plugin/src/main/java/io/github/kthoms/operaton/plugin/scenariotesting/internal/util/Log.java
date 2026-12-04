/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal.util;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;

public abstract class Log {

    private static final String LOGGER = "io.github.kthoms.operaton.plugin.scenariotesting";
    private static final ScenarioLog scenarioLog = new Slf4jLog();

    /** Indentation state of one scenario run; a scenario runs on a single thread, so it is thread-local. */
    private static final class State {
        String space = "";
        String prefix = "|";
    }

    private static final ThreadLocal<State> STATE = ThreadLocal.withInitial(State::new);

    private static String message(
            Action action,
            String activityType,
            String activityName,
            String activityId,
            String processDefinitionKey,
            String processInstanceId) {
        String message;
        if (activityName != null && !activityName.equals("")) {
            message = String.format(
                    ScenarioLoggable.instanceFormat.replace("LABEL", "'%s' "),
                    STATE.get().prefix,
                    Strings.rightpad(action.toString(), 9),
                    Strings.rightpad(activityType, 18),
                    Strings.trimAll(activityName),
                    activityId,
                    processDefinitionKey,
                    processInstanceId);
        } else {
            message = String.format(
                    ScenarioLoggable.instanceFormat.replace("LABEL", ""),
                    STATE.get().prefix,
                    Strings.rightpad(action.toString(), 9),
                    Strings.rightpad(activityType, 18),
                    activityId,
                    processDefinitionKey,
                    processInstanceId);
        }
        return message;
    }

    public enum Action implements ScenarioLoggable {
        StartingAt {
            private void init() {
                STATE.get().space = "";
                STATE.get().prefix = "|";
            }

            public void log(
                    String activityType,
                    String activityName,
                    String activityId,
                    String processDefinitionKey,
                    String processInstanceId,
                    String actionId,
                    Date time) {
                init();
                scenarioLog.info(String.format(
                        "%s Starting scenario at %s",
                        "*", dateFormat.format(Time.get().toInstant())));
            }
        },

        FastForward {
            public void log(
                    String activityType,
                    String activityName,
                    String activityId,
                    String processDefinitionKey,
                    String processInstanceId,
                    String actionId,
                    Date time) {
                scenarioLog.info(String.format(
                        "%s Fast-forwarding scenario to %s",
                        STATE.get().prefix, dateFormat.format(Time.get().toInstant())));
                STATE.get().prefix = STATE.get().space + "|--";
                STATE.get().space = STATE.get().space + "  ";
            }
        },

        FinishingAt {
            private void init() {
                STATE.get().space = "";
                STATE.get().prefix = "|";
            }

            public void log(
                    String activityType,
                    String activityName,
                    String activityId,
                    String processDefinitionKey,
                    String processInstanceId,
                    String actionId,
                    Date time) {
                scenarioLog.info(String.format(
                        "%s Finishing scenario at %s",
                        STATE.get().space + "*", dateFormat.format(Time.get().toInstant())));
                init();
            }
        },

        ActingOn {
            public void log(
                    String activityType,
                    String activityName,
                    String activityId,
                    String processDefinitionKey,
                    String processInstanceId,
                    String actionId,
                    Date time) {
                String message;
                if (activityName != null) {
                    message = String.format(
                            ScenarioLoggable.instanceFormat.replace("LABEL", "'%s' "),
                            STATE.get().space + "*",
                            Strings.rightpad(toString(), 9),
                            Strings.rightpad(activityType, 18),
                            Strings.trimAll(activityName),
                            activityId,
                            processDefinitionKey,
                            processInstanceId);
                } else {
                    message = String.format(
                            ScenarioLoggable.instanceFormat.replace("LABEL", ""),
                            STATE.get().space + "*",
                            Strings.rightpad(toString(), 9),
                            Strings.rightpad(activityType, 18),
                            activityId,
                            processDefinitionKey,
                            processInstanceId);
                }
                scenarioLog.info(message);
                STATE.get().prefix = STATE.get().space + "|";
            }

            @Override
            public String toString() {
                return "Acting on";
            }
        },

        Deferring_Action {
            public void log(
                    String activityType,
                    String activityName,
                    String activityId,
                    String processDefinitionKey,
                    String processInstanceId,
                    String actionId,
                    Date time) {
                if (scenarioLog.isDebugEnabled()) {
                    String message = String.format(
                            "%s %s %s '%s' until %s (%s @ %s # %s : %s)",
                            STATE.get().prefix,
                            Strings.rightpad("Deferring", 9),
                            Strings.rightpad("action on", 18),
                            Strings.trimAll(activityName),
                            dateFormat.format(time.toInstant()),
                            activityId,
                            processDefinitionKey,
                            processInstanceId,
                            actionId);
                    scenarioLog.debug(message);
                    STATE.get().prefix = STATE.get().space + "|";
                }
            }
        },

        Executing_Action {
            public void log(
                    String activityType,
                    String activityName,
                    String activityId,
                    String processDefinitionKey,
                    String processInstanceId,
                    String actionId,
                    Date time) {
                String message = String.format(
                        "%s %s %s '%s' (%s @ %s # %s : %s)",
                        STATE.get().prefix,
                        Strings.rightpad("Executing", 9),
                        Strings.rightpad("deferred action on", 18),
                        Strings.trimAll(activityName),
                        activityId,
                        processDefinitionKey,
                        processInstanceId,
                        actionId);
                scenarioLog.info(message);
                STATE.get().prefix = STATE.get().space + "|";
            }
        },

        Executing_Job {
            public void log(
                    String activityType,
                    String activityName,
                    String activityId,
                    String processDefinitionKey,
                    String processInstanceId,
                    String actionId,
                    Date time) {
                if (scenarioLog.isDebugEnabled()) {
                    String message = String.format(
                            "%s %s %s (%s @ %s # %s)",
                            STATE.get().prefix,
                            Strings.rightpad(toString(), 9),
                            Strings.rightpad(activityType, 18),
                            Strings.trimAll(activityName),
                            processDefinitionKey,
                            processInstanceId);
                    scenarioLog.debug(message);
                    STATE.get().prefix = STATE.get().space + "|";
                }
            }
        },

        Started {
            public void log(
                    String activityType,
                    String activityName,
                    String activityId,
                    String processDefinitionKey,
                    String processInstanceId,
                    String actionId,
                    Date time) {
                if (scenarioLog.isDebugEnabled()) {
                    scenarioLog.debug(message(
                            this, activityType, activityName, activityId, processDefinitionKey, processInstanceId));
                    STATE.get().prefix = STATE.get().space + "|";
                }
            }
        },

        Finished {
            public void log(
                    String activityType,
                    String activityName,
                    String activityId,
                    String processDefinitionKey,
                    String processInstanceId,
                    String actionId,
                    Date time) {
                scenarioLog.info(
                        message(this, activityType, activityName, activityId, processDefinitionKey, processInstanceId));
                STATE.get().prefix = STATE.get().space + "|";
            }
        },

        Canceled {
            public void log(
                    String activityType,
                    String activityName,
                    String activityId,
                    String processDefinitionKey,
                    String processInstanceId,
                    String actionId,
                    Date time) {
                scenarioLog.info(
                        message(this, activityType, activityName, activityId, processDefinitionKey, processInstanceId));
                STATE.get().prefix = STATE.get().space + "|";
            }
        },

        Completed {
            public void log(
                    String activityType,
                    String activityName,
                    String activityId,
                    String processDefinitionKey,
                    String processInstanceId,
                    String actionId,
                    Date time) {
                scenarioLog.info(
                        message(this, activityType, activityName, activityId, processDefinitionKey, processInstanceId));
                STATE.get().prefix = STATE.get().space + "|";
            }
        },
    }

    private interface ScenarioLog {

        boolean isDebugEnabled();

        void debug(String message);

        void info(String message);
    }

    private interface ScenarioLoggable {

        String instanceFormat = "%s %s %s LABEL(%s @ %s # %s)";
        DateTimeFormatter dateFormat =
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

        void log(
                String activityType,
                String activityName,
                String activityId,
                String processDefinitionKey,
                String processInstanceId,
                String actionId,
                Date time);
    }

    private static class Slf4jLog implements ScenarioLog {

        org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(LOGGER);

        @Override
        public boolean isDebugEnabled() {
            return log.isDebugEnabled();
        }

        @Override
        public void debug(String message) {
            log.debug(message);
        }

        @Override
        public void info(String message) {
            log.info(message);
        }
    }
}
