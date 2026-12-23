/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.TypeVariableName;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import javax.lang.model.element.Modifier;

/**
 * Emits {@code <core-package>.reverse.<Name>Reverse} for a callback interface listed in {@code --callbacks}: the
 * Operaton interface implemented over a foreign object (a foreign {@code JavaDelegate}, listener, plugin, ...).
 * Arguments go to the foreign side with {@code Bridge.toForeign}, results come back with {@code Bridge.toOperaton}.
 * A foreign runtime exception is translated with {@code Exceptions.toOperaton}; a checked exception passes through
 * unchanged, so a method declaring {@code throws Exception} keeps propagating what the foreign code throws.
 */
final class ReverseWriter {

    private final Main.Context ctx;

    ReverseWriter(Main.Context ctx) {
        this.ctx = ctx;
    }

    static ClassName reverseName(Main.Context ctx, ApiModel.ClassInfo foreign) {
        ClassName f = ctx.foreign().className(foreign.name());
        return ClassName.get(ctx.corePackage() + ".reverse", String.join("", f.simpleNames()) + "Reverse");
    }

    TypeSpec typeSpec(ApiModel.ClassInfo foreign, ApiModel.ClassInfo operaton) {
        ApiModel fm = ctx.foreign();
        ApiModel om = ctx.operaton();
        NameMap names = ctx.names();
        ClassName foreignRaw = fm.className(foreign.name());
        ClassName operatonRaw = om.className(operaton.name());
        List<TypeVariableName> typeVars = om.classSignature(operaton).typeVariables();
        TypeName operatonType = typeVars.isEmpty()
                ? operatonRaw
                : ParameterizedTypeName.get(operatonRaw, typeVars.toArray(TypeName[]::new));

        TypeSpec.Builder b = TypeSpec.classBuilder(reverseName(ctx, foreign))
                .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
                .addAnnotation(AnnotationSpec.builder(SuppressWarnings.class)
                        .addMember("value", "{$S, $S}", "unchecked", "rawtypes")
                        .build())
                .addTypeVariables(typeVars)
                .addSuperinterface(operatonType)
                .addSuperinterface(ParameterizedTypeName.get(ctx.adapter(), foreignRaw))
                .addField(FieldSpec.builder(foreignRaw, "delegate", Modifier.PRIVATE, Modifier.FINAL)
                        .build())
                .addMethod(MethodSpec.constructorBuilder()
                        .addModifiers(Modifier.PUBLIC)
                        .addParameter(foreignRaw, "delegate")
                        .addStatement("this.delegate = $T.requireNonNull(delegate, $S)", Objects.class, "delegate")
                        .build())
                .addMethod(MethodSpec.methodBuilder("unwrap")
                        .addAnnotation(Override.class)
                        .addModifiers(Modifier.PUBLIC)
                        .returns(foreignRaw)
                        .addStatement("return this.delegate")
                        .build());

        List<Members.Resolved> foreignMethods = Members.collect(fm, foreign);
        List<ApiModel.MethodInfo> foreignInfos =
                foreignMethods.stream().map(Members.Resolved::method).toList();
        for (Members.Resolved or : Members.collect(om, operaton)) {
            String operatonMember = operaton.binaryName() + "#" + or.method().readable();
            Optional<ApiModel.MethodInfo> match = names.matchReverse(or.method(), foreignInfos);
            Optional<MethodSpec> spec = Optional.empty();
            String target = NameMap.NOT_IMPLEMENTED;
            if (match.isPresent()) {
                Members.Resolved fr = foreignMethods.stream()
                        .filter(r -> r.method() == match.get())
                        .findFirst()
                        .orElseThrow();
                spec = delegating(or, fr);
                String foreignMember = foreign.binaryName() + "#" + fr.method().readable();
                target = spec.isPresent()
                        ? foreignMember
                        : NameMap.NOT_IMPLEMENTED + " (" + foreignMember + ": types cannot be converted)";
            }
            if (spec.isPresent()) {
                b.addMethod(spec.get());
            } else if (or.method().isAbstract()) {
                b.addMethod(signature(or)
                        .addStatement(DeclarationWriter.notImplemented(ctx, foreignRaw, or.name()))
                        .build());
            } else {
                continue; // an Operaton default method without foreign counterpart keeps its body
            }
            names.record("reverse " + operatonMember, target);
        }
        b.addMethods(Main.adapterObjectMethods(ctx, foreignRaw.simpleName()));
        return b.build();
    }

    private MethodSpec.Builder signature(Members.Resolved or) {
        MethodSpec.Builder m = MethodSpec.methodBuilder(or.name())
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .addTypeVariables(or.typeVariables())
                .returns(or.returnType())
                .addExceptions(or.exceptions());
        for (int i = 0; i < or.parameters().size(); i++) {
            m.addParameter(ParameterSpec.builder(
                            or.parameters().get(i),
                            Main.parameterName(or.parameterNames().get(i)))
                    .build());
        }
        if (or.method().isVarargs()) {
            m.varargs(true);
        }
        return m;
    }

    private Optional<MethodSpec> delegating(Members.Resolved or, Members.Resolved fr) {
        NameMap names = ctx.names();
        List<CodeBlock> args = new ArrayList<>();
        for (int i = 0; i < or.parameters().size(); i++) {
            Optional<CodeBlock> arg = Members.convert(
                    CodeBlock.of("$N", Main.parameterName(or.parameterNames().get(i))),
                    or,
                    or.parameters().get(i),
                    fr,
                    fr.parameters().get(i),
                    names,
                    ctx.bridge(),
                    "toForeign");
            if (arg.isEmpty()) {
                return Optional.empty();
            }
            args.add(arg.get());
        }
        if (!Main.checkedExceptionsCovered(
                ctx.foreign(), fr.exceptions(), ctx.operaton(), or.exceptions(), fr.bounds(), or.bounds())) {
            return Optional.empty();
        }
        CodeBlock call = CodeBlock.of("this.delegate.$L($L)", fr.name(), CodeBlock.join(args, ", "));
        CodeBlock.Builder body = CodeBlock.builder().beginControlFlow("try");
        TypeName ret = or.returnType();
        if (ret.equals(TypeName.VOID)) {
            body.addStatement(call);
        } else {
            CodeBlock result = CodeBlock.of("bridgeResult");
            Optional<CodeBlock> converted =
                    Members.convert(result, fr, fr.returnType(), or, ret, names, ctx.bridge(), "toOperaton");
            if (converted.isEmpty()) {
                return Optional.empty();
            }
            if (converted.get() == result) {
                // a generic declared type is cast through its erasure: the delegate may be raw, or its type
                // arguments may differ in form (Class vs Class<?>) while the erasures are equal
                boolean cast = !ret.isPrimitive() && !(ret instanceof ClassName);
                if (cast) {
                    body.addStatement("return ($T) ($T) $L", ret, or.erasure(ret), call);
                } else {
                    body.addStatement("return $L", call);
                }
            } else {
                body.addStatement("$T bridgeResult = $L", Object.class, call);
                TypeName erasure = or.erasure(ret);
                if (Members.needsCast(ret, erasure)) {
                    body.addStatement("return ($T) $L", ret, converted.get());
                } else {
                    body.addStatement("return $L", converted.get());
                }
            }
        }
        body.nextControlFlow("catch ($T bridgeError)", RuntimeException.class)
                .addStatement("throw ($T) $T.toOperaton(bridgeError)", RuntimeException.class, ctx.exceptions())
                .endControlFlow();
        return Optional.of(signature(or).addCode(body.build()).build());
    }
}
