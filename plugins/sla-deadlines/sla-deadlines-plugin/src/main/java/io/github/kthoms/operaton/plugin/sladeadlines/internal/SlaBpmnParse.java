/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParse;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParser;

/**
 * The engine's BPMN parse, which first lets the {@link SlaModelRewriter} turn the {@code sla.*} properties into
 * timeout task listeners. Parse listeners cannot do that: they run after the engine read the task listeners of a
 * task, and the timer declarations of a timeout listener are created by the parse itself.
 */
final class SlaBpmnParse extends BpmnParse {

    private final SlaModelRewriter rewriter;

    SlaBpmnParse(BpmnParser parser, SlaModelRewriter rewriter) {
        super(parser);
        this.rewriter = rewriter;
    }

    @Override
    protected void parseRootElement() {
        rewriter.rewrite(getRootElement());
        super.parseRootElement();
    }
}
