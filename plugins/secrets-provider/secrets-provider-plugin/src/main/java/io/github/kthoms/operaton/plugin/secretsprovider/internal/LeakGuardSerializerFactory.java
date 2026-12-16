/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import org.operaton.bpm.engine.impl.variable.serializer.TypedValueSerializer;
import org.operaton.bpm.engine.impl.variable.serializer.VariableSerializerFactory;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** Wraps what the engine's fallback factory (the Spin plugin's) returns, so those serializers are checked too. */
final class LeakGuardSerializerFactory implements VariableSerializerFactory {

    private final VariableSerializerFactory delegate;
    private final LeakGuard guard;

    LeakGuardSerializerFactory(VariableSerializerFactory delegate, LeakGuard guard) {
        this.delegate = delegate;
        this.guard = guard;
    }

    @Override
    public TypedValueSerializer<?> getSerializer(String serializerName) {
        return wrap(delegate.getSerializer(serializerName));
    }

    @Override
    public TypedValueSerializer<?> getSerializer(TypedValue value) {
        return wrap(delegate.getSerializer(value));
    }

    private TypedValueSerializer<?> wrap(TypedValueSerializer<?> serializer) {
        if (serializer == null || serializer instanceof LeakGuardSerializer<?>) {
            return serializer;
        }
        return guard.wrap(serializer);
    }
}
