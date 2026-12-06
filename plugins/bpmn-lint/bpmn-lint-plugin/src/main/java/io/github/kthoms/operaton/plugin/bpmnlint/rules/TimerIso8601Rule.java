/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.rules;

import static io.github.kthoms.operaton.plugin.bpmnlint.rules.Attributes.isExpression;
import static io.github.kthoms.operaton.plugin.bpmnlint.rules.Attributes.isSet;

import io.github.kthoms.operaton.plugin.bpmnlint.LintContext;
import io.github.kthoms.operaton.plugin.bpmnlint.LintRule;
import io.github.kthoms.operaton.plugin.bpmnlint.Severity;
import java.util.Optional;
import java.util.function.Function;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.bpm.model.bpmn.instance.Expression;
import org.operaton.bpm.model.bpmn.instance.TimerEventDefinition;
import org.operaton.bpm.model.xml.instance.ModelElementInstance;

/**
 * Timer definitions (timeDate, timeDuration, timeCycle) are valid ISO 8601 (cycles also as cron expression); an
 * expression (${...}) is skipped because it is only known at runtime. An invalid timer otherwise fails when the
 * process definition is deployed, or worse, when the job is created at runtime.
 */
public final class TimerIso8601Rule implements LintRule {

    public static final String ID = "timer-iso8601";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String description() {
        return "Timer date, duration and cycle definitions are valid ISO 8601 (cycle: or cron).";
    }

    @Override
    public Severity defaultSeverity() {
        return Severity.ERROR;
    }

    @Override
    public void check(BpmnModelInstance model, LintContext context) {
        for (TimerEventDefinition timer : model.getModelElementsByType(TimerEventDefinition.class)) {
            check(context, timer, "timeDate", timer.getTimeDate(), Iso8601::dateTime);
            check(context, timer, "timeDuration", timer.getTimeDuration(), Iso8601::duration);
            check(context, timer, "timeCycle", timer.getTimeCycle(), Iso8601::cycle);
        }
    }

    private static void check(
            LintContext context,
            TimerEventDefinition timer,
            String kind,
            Expression expression,
            Function<String, Optional<String>> validator) {
        if (expression == null) {
            return;
        }
        // the timer definition usually has no id of its own: report the event that owns it
        ModelElementInstance owner = timer.getParentElement() != null ? timer.getParentElement() : timer;
        String text = expression.getTextContent() == null
                ? null
                : expression.getTextContent().trim();
        if (!isSet(text)) {
            context.report(owner, "Timer " + kind + " is empty.");
        } else if (!isExpression(text)) {
            validator.apply(text).ifPresent(problem -> context.report(owner, "Timer " + kind + ": " + problem + "."));
        }
    }
}
