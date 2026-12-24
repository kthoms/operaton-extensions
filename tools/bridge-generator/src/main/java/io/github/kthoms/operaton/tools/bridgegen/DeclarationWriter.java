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
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import javax.lang.model.element.Modifier;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;

/**
 * Emits the foreign declaration of an interface or annotation (and dispatches enums and exception classes, also when
 * nested): same package, name, type parameters with bounds, supertypes, members and nested types. Compile-time
 * constants keep their {@code ConstantValue}; default and static interface methods throw {@code NotImplemented};
 * annotation types keep their {@code java.lang.annotation} meta-annotations and element defaults.
 */
final class DeclarationWriter {

    /** How a foreign type is generated. */
    enum Kind {
        INTERFACE,
        ANNOTATION,
        ENUM,
        EXCEPTION,
        CLASS
    }

    private final Main.Context ctx;
    private final EnumWriter enums;
    private final ExceptionWriter exceptions;

    DeclarationWriter(Main.Context ctx, EnumWriter enums, ExceptionWriter exceptions) {
        this.ctx = ctx;
        this.enums = enums;
        this.exceptions = exceptions;
    }

    static Kind kind(ApiModel.ClassInfo c, ApiModel model) {
        if (c.isAnnotation()) {
            return Kind.ANNOTATION;
        }
        if (c.isInterface()) {
            return Kind.INTERFACE;
        }
        if (c.isEnum()) {
            return Kind.ENUM;
        }
        if (model.isSubtype(c.name(), "java/lang/Throwable")) {
            return Kind.EXCEPTION;
        }
        return Kind.CLASS;
    }

    /** Why the type (with its nested types) cannot be generated; empty when it can. */
    static List<String> reasons(ApiModel.ClassInfo c, ApiModel model) {
        List<String> r = new ArrayList<>();
        switch (kind(c, model)) {
            case INTERFACE, ANNOTATION -> {
                for (ApiModel.FieldInfo f : c.fields()) {
                    if (!f.isSynthetic() && !f.isConstant()) {
                        r.add(c.binaryName() + "." + f.name() + " is not a compile-time constant");
                    }
                }
                for (String member : c.memberClasses()) {
                    r.addAll(reasons(model.require(member), model));
                }
            }
            case ENUM -> EnumWriter.reasons(c, model, r);
            case EXCEPTION -> ExceptionWriter.reasons(c, model, r);
            case CLASS -> r.add(c.binaryName() + " is a class (not an interface, annotation, enum or exception class)");
        }
        return r;
    }

    TypeSpec typeSpec(ApiModel.ClassInfo c) {
        return switch (kind(c, ctx.foreign())) {
            case INTERFACE -> interfaceSpec(c);
            case ANNOTATION -> annotationSpec(c);
            case ENUM -> enums.typeSpec(c);
            case EXCEPTION -> exceptions.typeSpec(c);
            case CLASS -> throw new IllegalStateException("not generatable: " + c.binaryName());
        };
    }

    private TypeSpec interfaceSpec(ApiModel.ClassInfo c) {
        ApiModel model = ctx.foreign();
        ApiModel.ClassSignature cs = model.classSignature(c);
        TypeSpec.Builder b = TypeSpec.interfaceBuilder(c.simpleName())
                .addModifiers(typeModifiers(c))
                .addTypeVariables(cs.typeVariables())
                .addSuperinterfaces(cs.interfaces());
        addConstants(b, c, model);
        for (ApiModel.MethodInfo m : sorted(c.methods())) {
            if (m.isPrivate() || m.isSyntheticOrBridge() || m.name().startsWith("<")) {
                continue;
            }
            b.addMethod(interfaceMethod(c, m, ctx));
        }
        addNested(b, c);
        return b.build();
    }

    private TypeSpec annotationSpec(ApiModel.ClassInfo c) {
        ApiModel model = ctx.foreign();
        TypeSpec.Builder b = TypeSpec.annotationBuilder(c.simpleName()).addModifiers(typeModifiers(c));
        b.addAnnotations(metaAnnotations(c, model));
        addConstants(b, c, model);
        for (ApiModel.MethodInfo m : sorted(c.methods())) {
            if (m.isSyntheticOrBridge() || m.name().startsWith("<")) {
                continue;
            }
            MethodSpec.Builder e = MethodSpec.methodBuilder(m.name())
                    .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                    .returns(model.methodSignature(c, m).returnType());
            if (m.annotationDefault() != ApiModel.NO_DEFAULT) {
                e.defaultValue(annotationValue(m.annotationDefault(), Type.getReturnType(m.desc()), model));
            }
            b.addMethod(e.build());
        }
        addNested(b, c);
        return b.build();
    }

    private void addNested(TypeSpec.Builder b, ApiModel.ClassInfo c) {
        for (String member : c.memberClasses()) {
            ApiModel.ClassInfo nested = ctx.foreign().require(member);
            if (nested.isPublic() || nested.isProtected()) {
                b.addType(typeSpec(nested));
            }
        }
    }

    // ---- shared helpers (also used by the other writers) ----

    static List<ApiModel.MethodInfo> sorted(List<ApiModel.MethodInfo> methods) {
        List<ApiModel.MethodInfo> out = new ArrayList<>(methods);
        out.sort(Comparator.comparing(ApiModel.MethodInfo::name).thenComparing(ApiModel.MethodInfo::desc));
        return out;
    }

    /** The modifiers of a (possibly nested) type declaration. */
    static Modifier[] typeModifiers(ApiModel.ClassInfo c) {
        List<Modifier> m = new ArrayList<>();
        if (c.isPublic()) {
            m.add(Modifier.PUBLIC);
        } else if (c.isProtected()) {
            m.add(Modifier.PROTECTED);
        }
        if (c.isMember() && (c.isStatic() || c.isInterface() || c.isAnnotation() || c.isEnum())) {
            m.add(Modifier.STATIC);
        }
        if (!c.isInterface() && !c.isAnnotation() && !c.isEnum()) {
            if (c.isAbstract()) {
                m.add(Modifier.ABSTRACT);
            } else if (c.isFinal()) {
                m.add(Modifier.FINAL);
            }
        }
        return m.toArray(Modifier[]::new);
    }

    /** The compile-time constants of a type, as {@code static final} fields with their values, sorted by name. */
    static void addConstants(TypeSpec.Builder b, ApiModel.ClassInfo c, ApiModel model) {
        List<ApiModel.FieldInfo> fields = new ArrayList<>(c.fields());
        fields.sort(Comparator.comparing(ApiModel.FieldInfo::name));
        for (ApiModel.FieldInfo f : fields) {
            if (f.isConstant() && !f.isSynthetic()) {
                b.addField(FieldSpec.builder(model.fieldType(f), f.name())
                        .addModifiers(Main.fieldModifiers(f.access()))
                        .initializer(constant(f.constantValue(), f.desc()))
                        .build());
            }
        }
    }

    /** An interface method: abstract stays abstract; a default or static method throws {@code NotImplemented}. */
    static MethodSpec interfaceMethod(ApiModel.ClassInfo owner, ApiModel.MethodInfo m, Main.Context ctx) {
        ApiModel.MethodSignature sig = ctx.foreign().methodSignature(owner, m);
        MethodSpec.Builder b = MethodSpec.methodBuilder(m.name())
                .addModifiers(Modifier.PUBLIC)
                .addTypeVariables(sig.typeVariables())
                .returns(sig.returnType())
                .addExceptions(sig.exceptions());
        parameters(b, sig, m);
        if (m.isAbstract()) {
            b.addModifiers(Modifier.ABSTRACT);
        } else {
            b.addModifiers(m.isStatic() ? Modifier.STATIC : Modifier.DEFAULT);
            b.addStatement(notImplemented(ctx, ctx.foreign().className(owner.name()), m.name()));
        }
        return b.build();
    }

    static void parameters(MethodSpec.Builder b, ApiModel.MethodSignature sig, ApiModel.MethodInfo m) {
        for (int i = 0; i < sig.parameters().size(); i++) {
            b.addParameter(ParameterSpec.builder(
                            sig.parameters().get(i), sig.parameterNames().get(i))
                    .build());
        }
        if (m.isVarargs()) {
            b.varargs(true);
        }
    }

    static CodeBlock notImplemented(Main.Context ctx, ClassName owner, String member) {
        return CodeBlock.of("throw $T.of($T.class, $S)", ctx.notImplemented(), owner, member);
    }

    /** The {@code java.lang.annotation} meta-annotations of an annotation type (retention, target, ...). */
    static List<AnnotationSpec> metaAnnotations(ApiModel.ClassInfo c, ApiModel model) {
        List<AnnotationSpec> out = new ArrayList<>();
        for (AnnotationNode a : c.visibleAnnotations()) {
            String type = Type.getType(a.desc).getInternalName();
            if (!type.startsWith("java/lang/annotation/")) {
                continue;
            }
            out.add(annotation(a, model));
        }
        return out;
    }

    private static AnnotationSpec annotation(AnnotationNode a, ApiModel model) {
        AnnotationSpec.Builder b =
                AnnotationSpec.builder(model.className(Type.getType(a.desc).getInternalName()));
        if (a.values != null) {
            for (int i = 0; i < a.values.size(); i += 2) {
                b.addMember((String) a.values.get(i), annotationValue(a.values.get(i + 1), null, model));
            }
        }
        return b.build();
    }

    /**
     * An annotation element value as source: a literal, a class literal, an enum constant, a nested annotation or an
     * array of those. {@code type} is the element's type when known (for array element literals).
     */
    static CodeBlock annotationValue(Object value, Type type, ApiModel model) {
        if (value instanceof List<?> list) {
            Type element = type != null && type.getSort() == Type.ARRAY ? type.getElementType() : null;
            List<CodeBlock> parts = new ArrayList<>();
            for (Object v : list) {
                parts.add(annotationValue(v, element, model));
            }
            return CodeBlock.of("{$L}", CodeBlock.join(parts, ", "));
        }
        if (value instanceof String[] enumValue) {
            return CodeBlock.of(
                    "$T.$L", model.className(Type.getType(enumValue[0]).getInternalName()), enumValue[1]);
        }
        if (value instanceof Type t) {
            return CodeBlock.of("$T.class", model.typeName(t));
        }
        if (value instanceof AnnotationNode a) {
            return CodeBlock.of("$L", annotation(a, model));
        }
        if (value instanceof String s) {
            return CodeBlock.of("$S", s);
        }
        if (value instanceof Boolean z) {
            return CodeBlock.of("$L", z);
        }
        if (value instanceof Character ch) {
            return charLiteral(ch);
        }
        if (value instanceof Byte n) {
            return CodeBlock.of("(byte) $L", n);
        }
        if (value instanceof Short n) {
            return CodeBlock.of("(short) $L", n);
        }
        if (value instanceof Integer n) {
            return CodeBlock.of("$L", n);
        }
        if (value instanceof Long n) {
            return CodeBlock.of("$LL", n);
        }
        if (value instanceof Float n) {
            return floatLiteral(n);
        }
        if (value instanceof Double n) {
            return doubleLiteral(n);
        }
        throw new IllegalArgumentException("unsupported annotation value " + value + " (" + value.getClass() + ")");
    }

    /** A constant field's value as source, typed by the field descriptor (the class file stores ints for Z, B, C, S). */
    static CodeBlock constant(Object value, String desc) {
        return switch (desc) {
            case "Z" -> CodeBlock.of("$L", ((Integer) value) != 0);
            case "B" -> CodeBlock.of("(byte) $L", value);
            case "S" -> CodeBlock.of("(short) $L", value);
            case "C" -> charLiteral((char) ((Integer) value).intValue());
            case "I" -> CodeBlock.of("$L", value);
            case "J" -> CodeBlock.of("$LL", value);
            case "F" -> floatLiteral((Float) value);
            case "D" -> doubleLiteral((Double) value);
            case "Ljava/lang/String;" -> CodeBlock.of("$S", value);
            default -> throw new IllegalArgumentException("unsupported constant type " + desc);
        };
    }

    private static CodeBlock charLiteral(char c) {
        if (c >= 0x20 && c < 0x7f && c != '\'' && c != '\\') {
            return CodeBlock.of("'$L'", String.valueOf(c));
        }
        return CodeBlock.of("'\\u$L'", String.format("%04x", (int) c));
    }

    private static CodeBlock floatLiteral(float f) {
        if (Float.isNaN(f)) {
            return CodeBlock.of("$T.NaN", Float.class);
        }
        if (Float.isInfinite(f)) {
            return CodeBlock.of("$T.$L", Float.class, f > 0 ? "POSITIVE_INFINITY" : "NEGATIVE_INFINITY");
        }
        return CodeBlock.of("$Lf", Float.toString(f));
    }

    private static CodeBlock doubleLiteral(double d) {
        if (Double.isNaN(d)) {
            return CodeBlock.of("$T.NaN", Double.class);
        }
        if (Double.isInfinite(d)) {
            return CodeBlock.of("$T.$L", Double.class, d > 0 ? "POSITIVE_INFINITY" : "NEGATIVE_INFINITY");
        }
        return CodeBlock.of("$Ld", Double.toString(d));
    }

    /** A literal for a value read by reflection from a field of the given descriptor (EnumWriter). */
    static CodeBlock reflectedValue(Object value, String desc) {
        if (value == null) {
            return CodeBlock.of("null");
        }
        return switch (desc) {
            case "Z" -> CodeBlock.of("$L", value);
            case "C" -> charLiteral((Character) value);
            case "B" -> CodeBlock.of("(byte) $L", value);
            case "S" -> CodeBlock.of("(short) $L", value);
            case "I" -> CodeBlock.of("$L", value);
            case "J" -> CodeBlock.of("$LL", value);
            case "F" -> floatLiteral((Float) value);
            case "D" -> doubleLiteral((Double) value);
            case "Ljava/lang/String;" -> CodeBlock.of("$S", value);
            default -> throw new IllegalArgumentException("unsupported field type " + desc);
        };
    }

    static TypeName typeOf(String desc, ApiModel model) {
        return model.typeName(Type.getType(desc));
    }
}
