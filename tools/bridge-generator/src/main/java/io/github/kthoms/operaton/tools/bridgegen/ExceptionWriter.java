/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import java.util.List;

/**
 * Emits a foreign exception class whose only members are constructors passing their arguments to {@code super}
 * (plus {@code serialVersionUID}): same superclass chain, same constructors. Anything more (a field, an accessor
 * such as {@code BpmnError#getErrorCode}) makes it hand-written. {@code RegistrationWriter} registers it in
 * {@code Exceptions} when Operaton has the counterpart.
 */
final class ExceptionWriter {

    private final Main.Context ctx;

    ExceptionWriter(Main.Context ctx) {
        this.ctx = ctx;
    }

    static void reasons(ApiModel.ClassInfo c, ApiModel model, List<String> r) {
        for (ApiModel.MethodInfo m : c.methods()) {
            if (m.isSyntheticOrBridge()) {
                continue;
            }
            if (!m.isConstructor()) {
                r.add(c.binaryName() + " has the member " + m.readable()
                        + " (an exception with members beyond its constructors is hand-written)");
            } else if (!m.superCallOnly()) {
                r.add(c.binaryName() + " has the constructor " + m.readable()
                        + " that does more than pass its arguments to super");
            }
        }
        for (ApiModel.FieldInfo f : c.fields()) {
            if (!f.isSynthetic() && !(f.name().equals("serialVersionUID") && f.isConstant())) {
                r.add(c.binaryName() + " has the field " + f.name());
            }
        }
        if (!c.memberClasses().isEmpty()) {
            r.add(c.binaryName() + " has nested types " + c.memberClasses());
        }
    }

    TypeSpec typeSpec(ApiModel.ClassInfo c) {
        ApiModel model = ctx.foreign();
        ApiModel.ClassSignature cs = model.classSignature(c);
        TypeSpec.Builder b = TypeSpec.classBuilder(c.simpleName())
                .addModifiers(DeclarationWriter.typeModifiers(c))
                .superclass(cs.superclass() != null ? cs.superclass() : model.className(c.superName()))
                .addSuperinterfaces(cs.interfaces());
        for (ApiModel.FieldInfo f : c.fields()) {
            if (f.name().equals("serialVersionUID") && f.isConstant()) {
                b.addField(FieldSpec.builder(model.fieldType(f), f.name())
                        .addModifiers(Main.fieldModifiers(f.access()))
                        .initializer(DeclarationWriter.constant(f.constantValue(), f.desc()))
                        .build());
            }
        }
        for (ApiModel.MethodInfo m : DeclarationWriter.sorted(c.methods())) {
            if (!m.isConstructor() || m.isSyntheticOrBridge()) {
                continue;
            }
            ApiModel.MethodSignature sig = model.methodSignature(c, m);
            MethodSpec.Builder ctor = MethodSpec.constructorBuilder()
                    .addModifiers(Main.methodModifiers(m.access()))
                    .addExceptions(sig.exceptions());
            DeclarationWriter.parameters(ctor, sig, m);
            ctor.addStatement("super($L)", String.join(", ", sig.parameterNames()));
            b.addMethod(ctor.build());
        }
        return b.build();
    }
}
