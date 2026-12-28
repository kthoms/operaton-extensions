/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import javax.lang.model.element.Modifier;

/**
 * Emits {@code <core-package>.Registrations}: {@code registerAll()} registers every generated facade (with its
 * reverse adapter for a callback interface), every generated enum (converted by {@code name()}) and every generated
 * exception (in {@code Exceptions}), sorted by foreign name, then calls the hand-written
 * {@code <core-package>.HandwrittenRegistrations.registerAll()}.
 */
final class RegistrationWriter {

    enum Kind {
        FACADE,
        ENUM,
        EXCEPTION
    }

    /** One registration; {@code reverse} only for {@link Kind#FACADE} of a callback interface. */
    record Entry(Kind kind, ApiModel.ClassInfo foreign, ApiModel.ClassInfo operaton, boolean reverse) {}

    private final Main.Context ctx;

    RegistrationWriter(Main.Context ctx) {
        this.ctx = ctx;
    }

    /**
     * How an exception of the given class is built from {@code (message, cause)}: its public
     * {@code (String, Throwable)} constructor, else its public {@code (String)} constructor plus {@code initCause}.
     */
    static Optional<CodeBlock> exceptionFactory(ApiModel model, ApiModel.ClassInfo c) {
        ClassName name = model.className(c.name());
        boolean withCause = false;
        boolean messageOnly = false;
        for (ApiModel.MethodInfo m : c.methods()) {
            if (m.isConstructor() && m.isPublic()) {
                withCause |= m.desc().equals("(Ljava/lang/String;Ljava/lang/Throwable;)V");
                messageOnly |= m.desc().equals("(Ljava/lang/String;)V");
            }
        }
        if (withCause) {
            return Optional.of(CodeBlock.of("(source, message, cause) -> new $T(message, cause)", name));
        }
        if (messageOnly) {
            return Optional.of(CodeBlock.of(
                    "(source, message, cause) -> {\n$>$T translated = new $T(message);\ntranslated.initCause(cause);\n"
                            + "return translated;\n$<}",
                    name,
                    name));
        }
        return Optional.empty();
    }

    TypeSpec typeSpec(List<Entry> entries) {
        List<Entry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparing(e -> e.foreign().name()));
        MethodSpec.Builder registerAll = MethodSpec.methodBuilder("registerAll")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .addJavadoc("Registers every generated mapping, then the hand-written ones.\n");
        for (Entry e : sorted) {
            ClassName f = ctx.foreign().className(e.foreign().name());
            ClassName o = ctx.operaton().className(e.operaton().name());
            switch (e.kind()) {
                case FACADE -> {
                    CodeBlock toOperaton = e.reverse()
                            ? CodeBlock.of("f -> new $T(($T) f)", ReverseWriter.reverseName(ctx, e.foreign()), f)
                            : CodeBlock.of(
                                    "f -> {\n$>throw new $T($S + f.getClass().getName() + $S);\n$<}",
                                    IllegalStateException.class,
                                    "no bridge mapping from a foreign implementation of " + f.reflectionName() + " (",
                                    ") to " + o.reflectionName() + ": not a callback interface");
                    registerAll.addStatement(
                            "$T.register($T.class, $T.class, o -> new $T(($T) o), $L)",
                            ctx.bridge(),
                            f,
                            o,
                            FacadeWriter.facadeName(ctx.foreign(), e.foreign()),
                            o,
                            toOperaton);
                }
                case ENUM ->
                    registerAll.addStatement(
                            "$T.register($T.class, $T.class, o -> $T.valueOf((($T) o).name()), f -> $T.valueOf((($T) f).name()))",
                            ctx.bridge(),
                            f,
                            o,
                            f,
                            o,
                            o,
                            f);
                case EXCEPTION ->
                    registerAll.addStatement(
                            "$T.register($T.class, $T.class, $L, $L)",
                            ctx.exceptions(),
                            f,
                            o,
                            exceptionFactory(ctx.foreign(), e.foreign()).orElseThrow(),
                            exceptionFactory(ctx.operaton(), e.operaton()).orElseThrow());
            }
        }
        registerAll.addStatement("$T.registerAll()", ClassName.get(ctx.corePackage(), "HandwrittenRegistrations"));
        return TypeSpec.classBuilder("Registrations")
                .addJavadoc("The generated bridge mappings, loaded by {@code Bridge} on its first conversion.\n")
                .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
                .addAnnotation(AnnotationSpec.builder(SuppressWarnings.class)
                        .addMember("value", "{$S, $S}", "unchecked", "rawtypes")
                        .build())
                .addMethod(MethodSpec.constructorBuilder()
                        .addModifiers(Modifier.PRIVATE)
                        .build())
                .addMethod(registerAll.build())
                .build();
    }
}
