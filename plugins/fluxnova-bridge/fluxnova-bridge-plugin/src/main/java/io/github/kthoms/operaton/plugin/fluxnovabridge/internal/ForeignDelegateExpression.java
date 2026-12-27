/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import java.util.List;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.BaseDelegateExecution;
import org.operaton.bpm.engine.delegate.VariableScope;
import org.operaton.bpm.engine.impl.bpmn.parser.FieldDeclaration;
import org.operaton.bpm.engine.impl.el.Expression;

/**
 * The {@code fluxnova:delegateExpression} of a rebuilt delegate-expression behaviour or listener: evaluates the
 * expression once per call, injects the element's fields into the result (as Fluxnova 7 expressions when the result is
 * a Fluxnova 7 object, the way {@code ClassDelegateUtil} does), and returns a Fluxnova 7 callback of the element's kind
 * as the Operaton callback it stands for. The Operaton behaviour or listener around it is built with no field
 * declarations of its own, so it applies none a second time, and dispatches the result by Operaton's own rules
 * ({@code ActivityBehavior}/{@code JavaDelegate}, {@code ExecutionListener}/{@code JavaDelegate}, {@code TaskListener},
 * with Operaton's messages for anything else).
 */
final class ForeignDelegateExpression implements Expression {

    private final Expression expression;
    private final List<FieldDeclaration> fieldDeclarations;
    private final ForeignCallbacks.Kind kind;

    ForeignDelegateExpression(
            Expression expression, List<FieldDeclaration> fieldDeclarations, ForeignCallbacks.Kind kind) {
        this.expression = Objects.requireNonNull(expression, "expression");
        this.fieldDeclarations = List.copyOf(Objects.requireNonNull(fieldDeclarations, "fieldDeclarations"));
        this.kind = Objects.requireNonNull(kind, "kind");
    }

    @Override
    public Object getValue(VariableScope variableScope) {
        return resolve(expression.getValue(variableScope));
    }

    @Override
    public Object getValue(VariableScope variableScope, BaseDelegateExecution contextExecution) {
        return resolve(expression.getValue(variableScope, contextExecution));
    }

    private Object resolve(Object value) {
        ForeignCallbacks.applyFields(fieldDeclarations, value);
        return ForeignCallbacks.toOperaton(value, kind);
    }

    @Override
    public void setValue(Object value, VariableScope variableScope) {
        expression.setValue(value, variableScope);
    }

    @Override
    public void setValue(Object value, VariableScope variableScope, BaseDelegateExecution contextExecution) {
        expression.setValue(value, variableScope, contextExecution);
    }

    @Override
    public String getExpressionText() {
        return expression.getExpressionText();
    }

    @Override
    public boolean isLiteralText() {
        return expression.isLiteralText();
    }

    /** The wrapped expression's text form, so Operaton's error messages read as without the bridge. */
    @Override
    public String toString() {
        return expression.toString();
    }
}
