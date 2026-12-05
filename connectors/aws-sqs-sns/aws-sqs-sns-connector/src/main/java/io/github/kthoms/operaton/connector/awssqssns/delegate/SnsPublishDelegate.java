/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.delegate;

import io.github.kthoms.operaton.connector.awssqssns.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awssqssns.outbound.SendOutcome;
import io.github.kthoms.operaton.connector.awssqssns.outbound.SnsPublishAction;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * Publishes a message to an SNS topic ({@code sns-publish}); use as {@code operaton:delegateExpression="${snsPublish}"}
 * or {@code operaton:class}. Parameters and results: see {@link AbstractOutboundDelegate} and {@link
 * SnsPublishAction}.
 */
public class SnsPublishDelegate extends AbstractOutboundDelegate {

    private static final List<String> PARAMETERS = parameters();

    /** Finds the connections through the engine that runs the task. */
    public SnsPublishDelegate() {
        super(PARAMETERS, "sns", null);
    }

    public SnsPublishDelegate(AwsConnectionRegistry registry) {
        super(PARAMETERS, "sns", Objects.requireNonNull(registry, "registry"));
    }

    private static List<String> parameters() {
        List<String> names = new ArrayList<>(SnsPublishAction.PARAMETERS);
        names.add("resultPrefix");
        return List.copyOf(names);
    }

    @Override
    SendOutcome send(AwsConnectionRegistry registry, Map<String, Object> parameters, DelegateExecution execution) {
        return SnsPublishAction.execute(registry, parameters, execution, false);
    }
}
