/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import org.operaton.bpm.engine.impl.variable.serializer.TypedValueSerializer;
import org.operaton.bpm.engine.impl.variable.serializer.ValueFields;
import org.operaton.bpm.engine.variable.impl.value.UntypedValueImpl;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Wraps one of the engine's serializers: same name and type, so selection, stored serializer names and reading are
 * unchanged; writing goes through {@link LeakGuard#write}. Thread-safe (immutable). Not API.
 */
final class LeakGuardSerializer<T extends TypedValue> implements TypedValueSerializer<T> {

    private final TypedValueSerializer<T> delegate;
    private final LeakGuard guard;

    LeakGuardSerializer(TypedValueSerializer<T> delegate, LeakGuard guard) {
        this.delegate = delegate;
        this.guard = guard;
    }

    @Override
    public String getName() {
        return delegate.getName();
    }

    @Override
    public ValueType getType() {
        return delegate.getType();
    }

    @Override
    public boolean canHandle(TypedValue value) {
        return delegate.canHandle(value);
    }

    @Override
    public T convertToTypedValue(UntypedValueImpl untypedValue) {
        return delegate.convertToTypedValue(untypedValue);
    }

    @Override
    public String getSerializationDataformat() {
        return delegate.getSerializationDataformat();
    }

    @Override
    public boolean isMutableValue(T typedValue) {
        return delegate.isMutableValue(typedValue);
    }

    @Override
    public void writeValue(T value, ValueFields valueFields) {
        guard.write(delegate, value, valueFields);
    }

    @Override
    public T readValue(ValueFields valueFields, boolean deserializeValue, boolean isTransient) {
        return delegate.readValue(valueFields, deserializeValue, isTransient);
    }
}
