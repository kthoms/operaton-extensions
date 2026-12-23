/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.lang.model.element.Modifier;

/**
 * Emits a foreign enum: its constants in declaration order, each with the values its instance fields hold in the
 * released foreign class. The values are read by loading the foreign enum in an isolated class loader (the foreign
 * jars over the platform class loader) and reflecting on the constants, so a constructor that computes a field is
 * mirrored by the field's resulting value. A generated enum has only constants, compile-time constants and instance
 * fields of a primitive or {@code String} type; one with further members goes to {@code --handwritten}.
 */
final class EnumWriter {

    private static final Set<String> FIELD_TYPES = Set.of("Z", "B", "C", "S", "I", "J", "F", "D", "Ljava/lang/String;");

    private final Main.Context ctx;

    EnumWriter(Main.Context ctx) {
        this.ctx = ctx;
    }

    static void reasons(ApiModel.ClassInfo c, ApiModel model, List<String> r) {
        String values = "()[L" + c.name() + ";";
        String valueOf = "(Ljava/lang/String;)L" + c.name() + ";";
        for (ApiModel.MethodInfo m : c.methods()) {
            boolean implicit = (m.name().equals("values") && m.desc().equals(values))
                    || (m.name().equals("valueOf") && m.desc().equals(valueOf))
                    || m.name().equals("<clinit>")
                    || m.isConstructor()
                    || m.isSyntheticOrBridge();
            if (!implicit) {
                r.add(c.binaryName() + " has the member " + m.readable() + " (an enum with members beyond constants "
                        + "and fields is hand-written)");
            }
        }
        for (ApiModel.FieldInfo f : c.fields()) {
            if (f.isEnumConstant() || f.isSynthetic() || f.isConstant()) {
                continue;
            }
            if (f.isStatic()) {
                r.add(c.binaryName() + "." + f.name() + " is a static field that is not a compile-time constant");
            } else if (!FIELD_TYPES.contains(f.desc())) {
                r.add(c.binaryName() + "." + f.name() + " has the type " + f.desc()
                        + " (only primitive and String enum fields are copied)");
            }
        }
        if (!c.memberClasses().isEmpty()) {
            r.add(c.binaryName() + " has nested types " + c.memberClasses());
        }
        for (ApiModel.ClassInfo other : model.classes()) {
            if (c.name().equals(other.superName())) {
                r.add(c.binaryName() + " has a constant with a body (" + other.binaryName() + ")");
            }
        }
    }

    TypeSpec typeSpec(ApiModel.ClassInfo c) {
        ApiModel model = ctx.foreign();
        Class<?> loaded = load(c);
        TypeSpec.Builder b = TypeSpec.enumBuilder(c.simpleName())
                .addModifiers(DeclarationWriter.typeModifiers(c))
                .addSuperinterfaces(model.classSignature(c).interfaces());
        List<ApiModel.FieldInfo> instanceFields = new ArrayList<>();
        for (ApiModel.FieldInfo f : c.fields()) {
            if (!f.isStatic() && !f.isSynthetic()) {
                instanceFields.add(f);
            }
        }
        for (ApiModel.FieldInfo f : c.fields()) {
            if (!f.isEnumConstant()) {
                continue;
            }
            Object constant = read(loaded, f.name(), null);
            if (instanceFields.isEmpty()) {
                b.addEnumConstant(f.name());
                continue;
            }
            List<CodeBlock> args = new ArrayList<>();
            for (ApiModel.FieldInfo field : instanceFields) {
                args.add(DeclarationWriter.reflectedValue(read(loaded, field.name(), constant), field.desc()));
            }
            b.addEnumConstant(
                    f.name(),
                    TypeSpec.anonymousClassBuilder("$L", CodeBlock.join(args, ", "))
                            .build());
        }
        DeclarationWriter.addConstants(b, c, model);
        if (!instanceFields.isEmpty()) {
            MethodSpec.Builder ctor = MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE);
            for (ApiModel.FieldInfo field : instanceFields) {
                b.addField(FieldSpec.builder(model.fieldType(field), field.name())
                        .addModifiers(Main.fieldModifiers(field.access()))
                        .build());
                ctor.addParameter(model.fieldType(field), field.name());
                ctor.addStatement("this.$N = $N", field.name(), field.name());
            }
            b.addMethod(ctor.build());
        }
        return b.build();
    }

    private Class<?> load(ApiModel.ClassInfo c) {
        try {
            return Class.forName(c.binaryName(), true, ctx.foreignLoader());
        } catch (ClassNotFoundException | LinkageError e) {
            throw new Main.GeneratorException(
                    "cannot load the foreign enum " + c.binaryName()
                            + " to read its field values (is every jar it needs given with --foreign?): " + e,
                    e);
        }
    }

    private static Object read(Class<?> type, String field, Object target) {
        try {
            Field f = type.getDeclaredField(field);
            f.setAccessible(true);
            return f.get(target);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new Main.GeneratorException(
                    "cannot read " + type.getName() + "." + field + " from the loaded foreign enum: " + e, e);
        }
    }
}
