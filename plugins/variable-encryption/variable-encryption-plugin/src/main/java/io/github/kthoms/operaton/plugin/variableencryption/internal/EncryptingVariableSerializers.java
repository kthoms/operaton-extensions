/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.variableencryption.internal;

import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.impl.variable.serializer.DefaultVariableSerializers;
import org.operaton.bpm.engine.impl.variable.serializer.NullValueSerializer;
import org.operaton.bpm.engine.impl.variable.serializer.TypedValueSerializer;
import org.operaton.bpm.engine.impl.variable.serializer.VariableSerializerFactory;
import org.operaton.bpm.engine.impl.variable.serializer.VariableSerializers;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * The engine's serializer registry with one rule: a serializer added to it is wrapped by an
 * {@link EncryptingSerializer} (the null serializer and already wrapped serializers excepted). Installed
 * during {@code postInit}, so serializers that plugins register after this one (in {@code postInit}
 * or later) are wrapped at the moment they are added, and the registry produced by
 * {@link #join(VariableSerializers)} (process application serializers) keeps the rule. Not API.
 */
final class EncryptingVariableSerializers extends DefaultVariableSerializers {

    private final VariableEncryptor encryptor;

    EncryptingVariableSerializers(VariableEncryptor encryptor) {
        this.encryptor = encryptor;
    }

    VariableEncryptor encryptor() {
        return encryptor;
    }

    private TypedValueSerializer<?> wrapped(TypedValueSerializer<?> serializer) {
        if (serializer instanceof EncryptingSerializer<?> || serializer instanceof NullValueSerializer) {
            return serializer;
        }
        return encryptor.wrap(serializer);
    }

    @Override
    public DefaultVariableSerializers addSerializer(TypedValueSerializer<?> serializer) {
        return addSerializer(serializer, getSerializers().size());
    }

    @Override
    public DefaultVariableSerializers addSerializer(TypedValueSerializer<?> serializer, int index) {
        return super.addSerializer(wrapped(serializer), index);
    }

    @Override
    public void setSerializerList(List<TypedValueSerializer<?>> serializerList) {
        List<TypedValueSerializer<?>> wrappedList = new ArrayList<>();
        for (TypedValueSerializer<?> serializer : serializerList) {
            wrappedList.add(wrapped(serializer));
        }
        super.setSerializerList(wrappedList);
    }

    @Override
    @SuppressWarnings("rawtypes")
    public TypedValueSerializer findSerializerForValue(TypedValue value, VariableSerializerFactory fallBack) {
        VariableSerializerFactory guarded = fallBack;
        if (fallBack != null && !(fallBack instanceof EncryptingSerializerFactory)) {
            guarded = new EncryptingSerializerFactory(fallBack, encryptor);
        }
        return super.findSerializerForValue(value, guarded);
    }

    @Override
    public VariableSerializers join(VariableSerializers other) {
        EncryptingVariableSerializers joined = new EncryptingVariableSerializers(encryptor);
        for (TypedValueSerializer<?> serializer : super.join(other).getSerializers()) {
            joined.addSerializer(serializer);
        }
        return joined;
    }
}
