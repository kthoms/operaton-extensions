/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParse;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParser;
import org.operaton.bpm.engine.impl.cfg.BpmnParseFactory;

/** Creates the {@link SlaBpmnParse}. Immutable, safe to share. */
public final class SlaBpmnParseFactory implements BpmnParseFactory {

    private final SlaModelRewriter rewriter;

    /** @param timers resolves the deadlines of the SLAs it validates */
    public SlaBpmnParseFactory(SlaTimers timers) {
        this.rewriter = new SlaModelRewriter(timers);
    }

    @Override
    public BpmnParse createBpmnParse(BpmnParser bpmnParser) {
        return new SlaBpmnParse(bpmnParser, rewriter);
    }
}
