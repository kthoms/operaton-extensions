/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.operaton.bpm.engine.impl.core.variable.mapping.InputParameter;
import org.operaton.bpm.engine.impl.core.variable.mapping.IoMapping;
import org.operaton.bpm.engine.impl.core.variable.mapping.value.ListValueProvider;
import org.operaton.bpm.engine.impl.core.variable.mapping.value.MapValueProvider;
import org.operaton.bpm.engine.impl.core.variable.mapping.value.ParameterValueProvider;
import org.operaton.bpm.engine.impl.el.ElValueProvider;
import org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity;
import org.operaton.bpm.engine.impl.pvm.process.ActivityImpl;
import org.operaton.bpm.engine.impl.pvm.process.ScopeImpl;
import org.operaton.bpm.engine.impl.util.xml.Element;

/**
 * BPMN parse listener that turns every input parameter whose expression calls {@code secret(...)} into a
 * {@link SecretInputParameter}: the parameter's local variable becomes transient (never stored, no history) and the
 * engine's debug log of the mapped value is skipped, and its evaluation enables {@code secret(...)} for the literal
 * names of its exact <code>${secret('name')}</code> expressions ({@link SecretCalls}). It runs when the whole process
 * is parsed ({@code parseProcess}) and walks every activity, nested ones included; lists and maps of expressions are
 * searched too. Input parameters of connectors ({@code operaton:connector}) are not rewritten, so a call there is
 * refused. Thread-safe (stateless).
 */
public final class SecretInputParameters implements BpmnParseListener {

    @Override
    public void parseProcess(Element processElement, ProcessDefinitionEntity processDefinition) {
        rewrite(processDefinition);
    }

    private static void rewrite(ScopeImpl scope) {
        for (ActivityImpl activity : scope.getActivities()) {
            IoMapping mapping = activity.getIoMapping();
            if (mapping != null && !mapping.getInputParameters().isEmpty()) {
                List<InputParameter> rewritten = new ArrayList<>();
                for (InputParameter parameter : mapping.getInputParameters()) {
                    rewritten.add(
                            !(parameter instanceof SecretInputParameter) && callsSecret(parameter.getValueProvider())
                                    ? new SecretInputParameter(
                                            parameter.getName(), marked(parameter.getValueProvider()))
                                    : parameter);
                }
                mapping.setInputParameters(rewritten);
            }
            rewrite(activity);
        }
    }

    /**
     * The provider with every exact <code>${secret('name')}</code> expression wrapped in a {@link SecretValueProvider},
     * inside lists and map values too. Other expressions stay as they are and run without the marker.
     *
     * @param provider the provider of an input parameter
     * @return the wrapped provider
     */
    static ParameterValueProvider marked(ParameterValueProvider provider) {
        if (provider instanceof ElValueProvider el) {
            String name = SecretCalls.literalName(el.getExpression().getExpressionText());
            return name == null ? provider : new SecretValueProvider(provider, name);
        }
        if (provider instanceof ListValueProvider list) {
            List<ParameterValueProvider> wrapped = new ArrayList<>();
            list.getProviderList().forEach(p -> wrapped.add(marked(p)));
            return new ListValueProvider(wrapped);
        }
        if (provider instanceof MapValueProvider map) {
            TreeMap<ParameterValueProvider, ParameterValueProvider> wrapped = new TreeMap<>(map.getProviderMap());
            wrapped.replaceAll((key, value) -> marked(value));
            return new MapValueProvider(wrapped);
        }
        return provider;
    }

    /**
     * Whether a value provider evaluates an expression that calls {@code secret(...)}.
     *
     * @param provider the provider of an input parameter
     * @return {@code true} when one of its expressions calls the function
     */
    static boolean callsSecret(ParameterValueProvider provider) {
        if (provider instanceof ElValueProvider el) {
            return SecretCalls.callsSecret(el.getExpression().getExpressionText());
        }
        if (provider instanceof ListValueProvider list) {
            return list.getProviderList().stream().anyMatch(SecretInputParameters::callsSecret);
        }
        if (provider instanceof MapValueProvider map) {
            for (Map.Entry<ParameterValueProvider, ParameterValueProvider> entry :
                    map.getProviderMap().entrySet()) {
                if (callsSecret(entry.getKey()) || callsSecret(entry.getValue())) {
                    return true;
                }
            }
        }
        return false;
    }
}
