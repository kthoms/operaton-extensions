/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import org.operaton.bpm.engine.impl.core.variable.mapping.InputParameter;
import org.operaton.bpm.engine.impl.core.variable.mapping.value.ParameterValueProvider;
import org.operaton.bpm.engine.impl.core.variable.scope.AbstractVariableScope;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.impl.value.PrimitiveTypeValueImpl;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * An input parameter whose expression calls {@code secret(...)}. Its evaluation is the only place where the function
 * resolves, and only for the literal names of its expressions ({@link SecretCalls#literalName}): each exact
 * expression is wrapped in a {@link SecretValueProvider}, which enables its one name for its one evaluation. It sets the local variable as a transient value
 * (the engine neither stores it nor writes history for it) and, unlike the engine's {@link InputParameter}, does not
 * log the mapped value. A text value is wrapped so that its {@code toString()} does not show it. A value the
 * expression already returns as a typed value is set as it is: when it is not transient and holds a secret, the leak
 * check refuses it.
 */
final class SecretInputParameter extends InputParameter {

    SecretInputParameter(String name, ParameterValueProvider valueProvider) {
        super(name, valueProvider);
    }

    @Override
    protected void execute(AbstractVariableScope innerScope, AbstractVariableScope outerScope) {
        // the exact secret() expressions inside the provider enable the function each for itself
        Object value = valueProvider.getValue(outerScope);
        innerScope.setVariableLocal(name, transientValue(value));
    }

    static TypedValue transientValue(Object value) {
        if (value instanceof TypedValue typed) {
            return typed;
        }
        if (value instanceof String text) {
            return new RedactedStringValue(text);
        }
        return Variables.untypedValue(value, true);
    }

    /** A transient string value whose {@code toString()} hides the text. */
    static final class RedactedStringValue extends PrimitiveTypeValueImpl.StringValueImpl {

        private static final long serialVersionUID = 1L;

        RedactedStringValue(String value) {
            super(value, true);
        }

        @Override
        public String toString() {
            return "StringValue[*** (secret), transient]";
        }
    }
}
