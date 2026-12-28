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
 * Emits {@code <foreign package>.bridge.<Name>Facade}: the foreign interface implemented over its Operaton
 * counterpart. Arguments and results are converted with {@code Bridge}; every call is wrapped in
 * {@code try { ... } catch (RuntimeException e) { throw Exceptions.toForeign(e); }}. A method whose result is the
 * delegate itself (fluent queries) returns the facade itself. A method with no Operaton counterpart, or with types
 * that cannot be converted, throws {@code NotImplemented}; a default method is overridden only when Operaton has the
 * matching method.
 */
final class FacadeWriter {

    private final Main.Context ctx;

    FacadeWriter(Main.Context ctx) {
        this.ctx = ctx;
    }

    static ClassName facadeName(ApiModel model, ApiModel.ClassInfo foreign) {
        ClassName f = model.className(foreign.name());
        return ClassName.get(f.packageName() + ".bridge", String.join("", f.simpleNames()) + "Facade");
    }

    TypeSpec typeSpec(ApiModel.ClassInfo foreign, ApiModel.ClassInfo operaton) {
        ApiModel fm = ctx.foreign();
        ApiModel om = ctx.operaton();
        NameMap names = ctx.names();
        ClassName foreignRaw = fm.className(foreign.name());
        ClassName operatonRaw = om.className(operaton.name());
        List<TypeVariableName> typeVars = fm.classSignature(foreign).typeVariables();
        TypeName foreignType = typeVars.isEmpty()
                ? foreignRaw
                : ParameterizedTypeName.get(foreignRaw, typeVars.toArray(TypeName[]::new));

        TypeSpec.Builder b = TypeSpec.classBuilder(facadeName(fm, foreign))
                .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
                .addAnnotation(AnnotationSpec.builder(SuppressWarnings.class)
                        .addMember("value", "{$S, $S}", "unchecked", "rawtypes")
                        .build())
                .addTypeVariables(typeVars)
                .addSuperinterface(foreignType)
                .addSuperinterface(ParameterizedTypeName.get(ctx.adapter(), operatonRaw))
                .addField(FieldSpec.builder(operatonRaw, "delegate", Modifier.PRIVATE, Modifier.FINAL)
                        .build())
                .addMethod(MethodSpec.constructorBuilder()
                        .addModifiers(Modifier.PUBLIC)
                        .addParameter(operatonRaw, "delegate")
                        .addStatement("this.delegate = $T.requireNonNull(delegate, $S)", Objects.class, "delegate")
                        .build())
                .addMethod(MethodSpec.methodBuilder("unwrap")
                        .addAnnotation(Override.class)
                        .addModifiers(Modifier.PUBLIC)
                        .returns(operatonRaw)
                        .addStatement("return this.delegate")
                        .build());

        List<Members.Resolved> operatonMethods = Members.collect(om, operaton);
        List<ApiModel.MethodInfo> operatonInfos =
                operatonMethods.stream().map(Members.Resolved::method).toList();
        for (Members.Resolved fr : Members.collect(fm, foreign)) {
            String foreignMember = foreign.binaryName() + "#" + fr.method().readable();
            Optional<ApiModel.MethodInfo> match = names.match(fr.method(), operatonInfos);
            if (match.isEmpty()) {
                if (fr.method().isAbstract()) {
                    b.addMethod(notImplemented(fr));
                    names.record(foreignMember, NameMap.NOT_IMPLEMENTED);
                }
                if (!fr.method().isAbstract()) {
                    // not overridden: the generated declaration's default body throws NotImplemented
                    names.record(foreignMember, NameMap.NOT_IMPLEMENTED + " (default method, no Operaton counterpart)");
                }
                continue;
            }
            Members.Resolved or = operatonMethods.stream()
                    .filter(r -> r.method() == match.get())
                    .findFirst()
                    .orElseThrow();
            String operatonMember = operaton.binaryName() + "#" + or.method().readable();
            Optional<MethodSpec> spec = delegating(fr, or, foreign);
            if (spec.isPresent()) {
                b.addMethod(spec.get());
                names.record(foreignMember, operatonMember);
            } else if (fr.method().isAbstract()) {
                b.addMethod(notImplemented(fr));
                names.record(
                        foreignMember,
                        NameMap.NOT_IMPLEMENTED + " (" + operatonMember + ": types cannot be converted)");
            } else {
                // not overridden: the generated declaration's default body throws NotImplemented
                names.record(
                        foreignMember,
                        NameMap.NOT_IMPLEMENTED + " (default method; " + operatonMember
                                + ": types cannot be converted)");
            }
        }

        b.addMethods(Main.adapterObjectMethods(ctx, foreignRaw.simpleName()));
        return b.build();
    }

    private MethodSpec.Builder signature(Members.Resolved fr) {
        MethodSpec.Builder m = MethodSpec.methodBuilder(fr.name())
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .addTypeVariables(fr.typeVariables())
                .returns(fr.returnType())
                .addExceptions(fr.exceptions());
        for (int i = 0; i < fr.parameters().size(); i++) {
            m.addParameter(ParameterSpec.builder(
                            fr.parameters().get(i),
                            Main.parameterName(fr.parameterNames().get(i)))
                    .build());
        }
        if (fr.method().isVarargs()) {
            m.varargs(true);
        }
        return m;
    }

    private MethodSpec notImplemented(Members.Resolved fr) {
        return signature(fr)
                .addStatement(DeclarationWriter.notImplemented(
                        ctx, ctx.foreign().className(fr.declaring().name()), fr.name()))
                .build();
    }

    /** The delegating implementation, or empty when an argument, the result or a checked exception cannot cross. */
    private Optional<MethodSpec> delegating(Members.Resolved fr, Members.Resolved or, ApiModel.ClassInfo foreign) {
        NameMap names = ctx.names();
        List<CodeBlock> args = new ArrayList<>();
        for (int i = 0; i < fr.parameters().size(); i++) {
            Optional<CodeBlock> arg = Members.convert(
                    CodeBlock.of("$N", Main.parameterName(fr.parameterNames().get(i))),
                    fr,
                    fr.parameters().get(i),
                    or,
                    or.parameters().get(i),
                    names,
                    ctx.bridge(),
                    "toOperaton");
            if (arg.isEmpty()) {
                return Optional.empty();
            }
            args.add(arg.get());
        }
        if (!Main.checkedExceptionsCovered(
                ctx.operaton(), or.exceptions(), ctx.foreign(), fr.exceptions(), or.bounds(), fr.bounds())) {
            return Optional.empty();
        }
        CodeBlock call = CodeBlock.of("this.delegate.$L($L)", or.name(), CodeBlock.join(args, ", "));
        CodeBlock.Builder body = CodeBlock.builder().beginControlFlow("try");
        TypeName ret = fr.returnType();
        if (ret.equals(TypeName.VOID)) {
            body.addStatement(call);
        } else {
            TypeName retErasure = fr.erasure(ret);
            CodeBlock result = CodeBlock.of("bridgeResult");
            Optional<CodeBlock> converted =
                    Members.convert(result, or, or.returnType(), fr, ret, names, ctx.bridge(), "toForeign");
            if (converted.isEmpty()) {
                return Optional.empty();
            }
            if (converted.get() == result) {
                // passed through: a generic declared type needs a cast, as the delegate may be raw
                // a generic declared type is cast through its erasure: the delegate may be raw, or its type
                // arguments may differ in form (Class vs Class<?>) while the erasures are equal
                boolean cast = !ret.isPrimitive() && !(ret instanceof ClassName);
                if (cast) {
                    body.addStatement("return ($T) ($T) $L", ret, fr.erasure(ret), call);
                } else {
                    body.addStatement("return $L", call);
                }
            } else {
                boolean fluent = retErasure instanceof ClassName rc
                        && names.isForeign(Members.internalName(rc))
                        && ctx.foreign().isSubtype(foreign.name(), Members.internalName(rc));
                body.addStatement("$T bridgeResult = $L", Object.class, call);
                CodeBlock value = fluent
                        ? CodeBlock.of("bridgeResult == this.delegate ? this : $L", converted.get())
                        : converted.get();
                if (Members.needsCast(ret, retErasure) || fluent) {
                    body.addStatement("return ($T) ($L)", ret, value);
                } else {
                    body.addStatement("return $L", value);
                }
            }
        }
        body.nextControlFlow("catch ($T bridgeError)", RuntimeException.class)
                .addStatement("throw $T.toForeign(bridgeError)", ctx.exceptions())
                .endControlFlow();
        return Optional.of(signature(fr).addCode(body.build()).build());
    }
}
