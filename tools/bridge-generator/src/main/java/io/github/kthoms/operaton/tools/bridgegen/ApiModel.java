/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeVariableName;
import com.palantir.javapoet.WildcardTypeName;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.signature.SignatureReader;
import org.objectweb.asm.signature.SignatureVisitor;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InnerClassNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.ParameterNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * The classes of a set of jars (or class folders), read with ASM, plus the JDK classes they refer to (read lazily
 * from the running JDK). Converts class-file descriptors and generic signatures into JavaPoet type names.
 */
final class ApiModel {

    /** A field of a class. {@code constantValue} is the class file's {@code ConstantValue}, or {@code null}. */
    record FieldInfo(int access, String name, String desc, String signature, Object constantValue) {
        boolean isStatic() {
            return (access & Opcodes.ACC_STATIC) != 0;
        }

        boolean isSynthetic() {
            return (access & Opcodes.ACC_SYNTHETIC) != 0;
        }

        boolean isEnumConstant() {
            return (access & Opcodes.ACC_ENUM) != 0;
        }

        boolean isConstant() {
            return isStatic() && (access & Opcodes.ACC_FINAL) != 0 && constantValue != null;
        }
    }

    /** A method or constructor. {@code annotationDefault} is {@link #NO_DEFAULT} when the element has none. */
    record MethodInfo(
            String owner,
            int access,
            String name,
            String desc,
            String signature,
            List<String> exceptions,
            List<String> parameterNames,
            Object annotationDefault,
            boolean superCallOnly) {

        boolean isStatic() {
            return (access & Opcodes.ACC_STATIC) != 0;
        }

        boolean isAbstract() {
            return (access & Opcodes.ACC_ABSTRACT) != 0;
        }

        boolean isPrivate() {
            return (access & Opcodes.ACC_PRIVATE) != 0;
        }

        boolean isPublic() {
            return (access & Opcodes.ACC_PUBLIC) != 0;
        }

        boolean isProtected() {
            return (access & Opcodes.ACC_PROTECTED) != 0;
        }

        boolean isSyntheticOrBridge() {
            return (access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) != 0;
        }

        boolean isConstructor() {
            return name.equals("<init>");
        }

        boolean isVarargs() {
            return (access & Opcodes.ACC_VARARGS) != 0;
        }

        /** {@code name(paramDescriptors)}, the identity of a method within a class (return type excluded). */
        String key() {
            return name + desc.substring(0, desc.indexOf(')') + 1);
        }

        /** {@code name(java.lang.String,int)}, for messages and the name map. */
        String readable() {
            StringBuilder sb = new StringBuilder(name).append('(');
            Type[] args = Type.getArgumentTypes(desc);
            for (int i = 0; i < args.length; i++) {
                sb.append(i == 0 ? "" : ",").append(args[i].getClassName());
            }
            return sb.append(')').toString();
        }
    }

    /** Marker for "no annotation default". */
    static final Object NO_DEFAULT = new Object() {
        @Override
        public String toString() {
            return "NO_DEFAULT";
        }
    };

    /** A class as read from its class file. */
    static final class ClassInfo {
        private final ClassNode node;
        private final List<FieldInfo> fields;
        private final List<MethodInfo> methods;
        private final String outerName;
        private final String simpleName;
        private final int innerAccess;
        private final List<String> memberClasses;

        ClassInfo(ClassNode node) {
            this.node = node;
            List<FieldInfo> fs = new ArrayList<>();
            for (FieldNode f : node.fields) {
                fs.add(new FieldInfo(f.access, f.name, f.desc, f.signature, f.value));
            }
            this.fields = Collections.unmodifiableList(fs);
            List<MethodInfo> ms = new ArrayList<>();
            for (MethodNode m : node.methods) {
                ms.add(new MethodInfo(
                        node.name,
                        m.access,
                        m.name,
                        m.desc,
                        m.signature,
                        m.exceptions == null ? List.of() : List.copyOf(m.exceptions),
                        parameterNames(m),
                        m.annotationDefault == null ? NO_DEFAULT : m.annotationDefault,
                        m.name.equals("<init>") && isSuperCallOnly(m, node.superName)));
            }
            this.methods = Collections.unmodifiableList(ms);
            String outer = null;
            String simple = null;
            int inner = node.access;
            List<String> members = new ArrayList<>();
            for (InnerClassNode ic : node.innerClasses) {
                if (ic.name.equals(node.name)) {
                    outer = ic.outerName;
                    simple = ic.innerName;
                    inner = ic.access;
                } else if (node.name.equals(ic.outerName) && ic.innerName != null) {
                    members.add(ic.name);
                }
            }
            this.outerName = outer;
            this.simpleName = simple == null ? node.name.substring(node.name.lastIndexOf('/') + 1) : simple;
            this.innerAccess = inner;
            Collections.sort(members);
            this.memberClasses = Collections.unmodifiableList(members);
        }

        String name() {
            return node.name;
        }

        /** {@code a.b.Outer$Inner}. */
        String binaryName() {
            return node.name.replace('/', '.');
        }

        String packageName() {
            int i = node.name.lastIndexOf('/');
            return i < 0 ? "" : node.name.substring(0, i).replace('/', '.');
        }

        String simpleName() {
            return simpleName;
        }

        /** The declaring class of a member class, or {@code null} for a top-level (or local/anonymous) class. */
        String outerName() {
            return outerName;
        }

        boolean isMember() {
            return outerName != null;
        }

        boolean isLocalOrAnonymous() {
            return outerName == null && node.innerClasses.stream().anyMatch(ic -> ic.name.equals(node.name));
        }

        /** Access flags, including {@code static}, {@code private} and {@code protected} of a member class. */
        int access() {
            return innerAccess;
        }

        String superName() {
            return node.superName;
        }

        List<String> interfaces() {
            return node.interfaces;
        }

        String signature() {
            return node.signature;
        }

        List<FieldInfo> fields() {
            return fields;
        }

        List<MethodInfo> methods() {
            return methods;
        }

        List<String> memberClasses() {
            return memberClasses;
        }

        List<AnnotationNode> visibleAnnotations() {
            return node.visibleAnnotations == null ? List.of() : node.visibleAnnotations;
        }

        boolean isPublic() {
            return (innerAccess & Opcodes.ACC_PUBLIC) != 0;
        }

        boolean isProtected() {
            return (innerAccess & Opcodes.ACC_PROTECTED) != 0;
        }

        boolean isStatic() {
            return (innerAccess & Opcodes.ACC_STATIC) != 0;
        }

        boolean isInterface() {
            return (node.access & Opcodes.ACC_INTERFACE) != 0 && !isAnnotation();
        }

        boolean isAnnotation() {
            return (node.access & Opcodes.ACC_ANNOTATION) != 0;
        }

        boolean isEnum() {
            return (node.access & Opcodes.ACC_ENUM) != 0;
        }

        boolean isAbstract() {
            return (node.access & Opcodes.ACC_ABSTRACT) != 0;
        }

        boolean isFinal() {
            return (node.access & Opcodes.ACC_FINAL) != 0;
        }

        boolean isSynthetic() {
            return (node.access & Opcodes.ACC_SYNTHETIC) != 0;
        }

        /** The single method of this name, or an exception naming the overloads. */
        MethodInfo method(String name) {
            List<MethodInfo> found =
                    methods.stream().filter(m -> m.name().equals(name)).toList();
            if (found.size() != 1) {
                throw new IllegalArgumentException(
                        binaryName() + " has " + found.size() + " methods named " + name + ", expected one");
            }
            return found.get(0);
        }

        @Override
        public String toString() {
            return binaryName();
        }
    }

    /** A parsed class signature. {@code superclass} is {@code null} for interfaces and {@code java.lang.Object}. */
    record ClassSignature(List<TypeVariableName> typeVariables, TypeName superclass, List<TypeName> interfaces) {}

    /** A parsed method signature, with the class-file parameter names. */
    record MethodSignature(
            List<TypeVariableName> typeVariables,
            List<TypeName> parameters,
            TypeName returnType,
            List<TypeName> exceptions,
            List<String> parameterNames) {}

    private final Map<String, ClassInfo> classes;
    private final Map<String, Optional<ClassInfo>> jdk = new ConcurrentHashMap<>();

    /** Internal name -> the jar or folder it was read from. */
    private final Map<String, Path> origins;

    private ApiModel(Map<String, ClassInfo> classes, Map<String, Path> origins) {
        this.classes = classes;
        this.origins = origins;
    }

    /** The jar or class folder a class of the model was read from, empty for JDK classes and unknown names. */
    Optional<Path> origin(String internalName) {
        return Optional.ofNullable(origins.get(internalName));
    }

    /**
     * Reads every class of the given jars and class folders.
     *
     * @throws Main.GeneratorException naming every class present in more than one source, and the sources
     */
    static ApiModel load(List<Path> sources) {
        Map<String, ClassInfo> classes = new TreeMap<>();
        Map<String, List<String>> origins = new TreeMap<>();
        Map<String, Path> firstOrigin = new TreeMap<>();
        for (Path source : sources) {
            Consumer<byte[]> add = bytes -> {
                ClassNode node = new ClassNode();
                new ClassReader(bytes).accept(node, ClassReader.SKIP_FRAMES);
                classes.putIfAbsent(node.name, new ClassInfo(node));
                origins.computeIfAbsent(node.name, k -> new ArrayList<>())
                        .add(source.getFileName().toString());
                firstOrigin.putIfAbsent(node.name, source);
            };
            if (Files.isDirectory(source)) {
                try (Stream<Path> walk = Files.walk(source)) {
                    for (Path p : walk.filter(f -> f.toString().endsWith(".class"))
                            .sorted()
                            .toList()) {
                        String rel = source.relativize(p).toString().replace('\\', '/');
                        if (include(rel)) {
                            add.accept(Files.readAllBytes(p));
                        }
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException("cannot read " + source, e);
                }
            } else if (Files.isRegularFile(source)) {
                try (ZipFile zip = new ZipFile(source.toFile())) {
                    List<? extends ZipEntry> entries = Collections.list(zip.entries());
                    entries.sort((a, b) -> a.getName().compareTo(b.getName()));
                    for (ZipEntry e : entries) {
                        if (!e.isDirectory() && e.getName().endsWith(".class") && include(e.getName())) {
                            try (InputStream in = zip.getInputStream(e)) {
                                add.accept(in.readAllBytes());
                            }
                        }
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException("cannot read " + source, e);
                }
            } else {
                throw new UncheckedIOException(new IOException("no such jar or class folder: " + source));
            }
        }
        List<String> duplicates = new ArrayList<>();
        origins.forEach((name, in) -> {
            if (in.size() > 1) {
                duplicates.add(name.replace('/', '.') + " (" + String.join(", ", in) + ")");
            }
        });
        if (!duplicates.isEmpty()) {
            throw new Main.GeneratorException("classes present in more than one jar (which one wins is undefined): "
                    + String.join("; ", duplicates));
        }
        return new ApiModel(classes, firstOrigin);
    }

    private static boolean include(String path) {
        return !path.startsWith("META-INF/")
                && !path.endsWith("module-info.class")
                && !path.endsWith("package-info.class");
    }

    /** Every class of the jars (not the JDK), sorted by name. */
    Collection<ClassInfo> classes() {
        return classes.values();
    }

    /** A class of the jars, or a class of the running JDK (any JDK module: java.*, javax.*, org.xml.sax.*, ...). */
    Optional<ClassInfo> find(String internalName) {
        ClassInfo c = classes.get(internalName);
        if (c != null) {
            return Optional.of(c);
        }
        return jdk.computeIfAbsent(internalName, ApiModel::readJdkClass);
    }

    ClassInfo require(String internalName) {
        return find(internalName)
                .orElseThrow(() -> new IllegalArgumentException("class not found: " + internalName.replace('/', '.')));
    }

    private static Optional<ClassInfo> readJdkClass(String internalName) {
        // the platform class loader sees the JDK's modules only, never the generator's own class path
        try (InputStream in = ClassLoader.getPlatformClassLoader().getResourceAsStream(internalName + ".class")) {
            if (in == null) {
                return Optional.empty();
            }
            ClassNode node = new ClassNode();
            new ClassReader(in.readAllBytes()).accept(node, ClassReader.SKIP_FRAMES | ClassReader.SKIP_CODE);
            return Optional.of(new ClassInfo(node));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read JDK class " + internalName, e);
        }
    }

    /**
     * Whether {@code type} is {@code ancestor} or extends/implements it, as far as the hierarchy can be read.
     *
     * @throws IllegalStateException if a class in between cannot be found
     */
    boolean isSubtype(String type, String ancestor) {
        if (type.equals(ancestor)) {
            return true;
        }
        ClassInfo c = find(type)
                .orElseThrow(() -> new IllegalStateException(
                        "cannot resolve the hierarchy of " + type.replace('/', '.') + ": class not found"));
        if (c.superName() != null && isSubtype(c.superName(), ancestor)) {
            return true;
        }
        for (String i : c.interfaces()) {
            if (isSubtype(i, ancestor)) {
                return true;
            }
        }
        return false;
    }

    /** Whether the class is a checked exception (a {@code Throwable} that is neither {@code RuntimeException} nor {@code Error}). */
    boolean isChecked(String exception) {
        return !isSubtype(exception, "java/lang/RuntimeException") && !isSubtype(exception, "java/lang/Error");
    }

    // ---- type names ----

    /** The JavaPoet name of a class, nested classes as nested names. */
    ClassName className(String internalName) {
        ClassInfo c = classes.get(internalName);
        if (c != null && c.outerName() != null) {
            return className(c.outerName()).nestedClass(c.simpleName());
        }
        int slash = internalName.lastIndexOf('/');
        String pkg = slash < 0 ? "" : internalName.substring(0, slash).replace('/', '.');
        String simple = internalName.substring(slash + 1);
        List<String> parts = new ArrayList<>();
        int start = 0;
        for (int i = 1; i < simple.length() - 1; i++) {
            if (simple.charAt(i) == '$' && !Character.isDigit(simple.charAt(i + 1))) {
                parts.add(simple.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(simple.substring(start));
        return ClassName.get(pkg, parts.get(0), parts.subList(1, parts.size()).toArray(String[]::new));
    }

    TypeName typeName(Type type) {
        return switch (type.getSort()) {
            case Type.VOID -> TypeName.VOID;
            case Type.BOOLEAN -> TypeName.BOOLEAN;
            case Type.BYTE -> TypeName.BYTE;
            case Type.CHAR -> TypeName.CHAR;
            case Type.SHORT -> TypeName.SHORT;
            case Type.INT -> TypeName.INT;
            case Type.LONG -> TypeName.LONG;
            case Type.FLOAT -> TypeName.FLOAT;
            case Type.DOUBLE -> TypeName.DOUBLE;
            case Type.ARRAY -> {
                TypeName t = typeName(type.getElementType());
                for (int i = 0; i < type.getDimensions(); i++) {
                    t = ArrayTypeName.of(t);
                }
                yield t;
            }
            case Type.OBJECT -> className(type.getInternalName());
            default -> throw new IllegalArgumentException("unexpected type " + type);
        };
    }

    TypeName fieldType(FieldInfo field) {
        if (field.signature() == null) {
            return typeName(Type.getType(field.desc()));
        }
        TypeName[] holder = new TypeName[1];
        new SignatureReader(field.signature()).acceptType(new TypeCollector(t -> holder[0] = t));
        return holder[0];
    }

    ClassSignature classSignature(ClassInfo c) {
        if (c.signature() == null) {
            TypeName superclass = c.superName() == null || c.superName().equals("java/lang/Object") || c.isInterface()
                    ? null
                    : className(c.superName());
            List<TypeName> interfaces = new ArrayList<>();
            for (String i : c.interfaces()) {
                interfaces.add(className(i));
            }
            return new ClassSignature(List.of(), superclass, interfaces);
        }
        SignatureParser p = new SignatureParser();
        new SignatureReader(c.signature()).accept(p);
        TypeName superclass = p.superclass;
        if (c.isInterface() || c.isAnnotation() || ClassName.OBJECT.equals(superclass)) {
            superclass = null;
        }
        return new ClassSignature(p.typeVariables(), superclass, p.interfaces);
    }

    /**
     * The signature of a method of class {@code owner}. For a constructor of a non-static member class the outer
     * instance parameter is left out.
     */
    MethodSignature methodSignature(ClassInfo owner, MethodInfo m) {
        Type[] descArgs = Type.getArgumentTypes(m.desc());
        boolean innerCtor =
                m.isConstructor() && owner.isMember() && !owner.isStatic() && !owner.isInterface() && !owner.isEnum();
        List<String> names = new ArrayList<>(m.parameterNames());
        List<TypeName> params = new ArrayList<>();
        List<TypeVariableName> typeVars;
        TypeName returnType;
        List<TypeName> exceptions = new ArrayList<>();
        if (m.signature() == null) {
            for (Type t : descArgs) {
                params.add(typeName(t));
            }
            if (innerCtor && !params.isEmpty()) {
                params.remove(0);
            }
            typeVars = List.of();
            returnType = typeName(Type.getReturnType(m.desc()));
        } else {
            SignatureParser p = new SignatureParser();
            new SignatureReader(m.signature()).accept(p);
            params.addAll(p.parameters);
            if (innerCtor && params.size() == descArgs.length) {
                params.remove(0);
            }
            typeVars = p.typeVariables();
            returnType = p.returnType;
            exceptions.addAll(p.exceptions);
        }
        if (exceptions.isEmpty()) {
            for (String e : m.exceptions()) {
                exceptions.add(className(e));
            }
        }
        while (names.size() > params.size()) {
            names.remove(0); // the outer instance's name of an inner-class constructor
        }
        List<String> finalNames = new ArrayList<>();
        for (int i = 0; i < params.size(); i++) {
            String n = i < names.size() ? names.get(i) : null;
            finalNames.add(n == null || n.isEmpty() ? "arg" + i : n);
        }
        return new MethodSignature(typeVars, params, returnType, exceptions, finalNames);
    }

    // ---- class-file analysis ----

    private static List<String> parameterNames(MethodNode m) {
        int count = Type.getArgumentTypes(m.desc).length;
        List<String> names = new ArrayList<>();
        if (m.parameters != null && m.parameters.size() == count) {
            for (ParameterNode p : m.parameters) {
                names.add(p.name);
            }
            return names;
        }
        if (m.localVariables != null && !m.localVariables.isEmpty()) {
            int slot = (m.access & Opcodes.ACC_STATIC) != 0 ? 0 : 1;
            Map<Integer, String> bySlot = new LinkedHashMap<>();
            for (LocalVariableNode lv : m.localVariables) {
                bySlot.putIfAbsent(lv.index, lv.name);
            }
            for (Type t : Type.getArgumentTypes(m.desc)) {
                names.add(bySlot.get(slot));
                slot += t.getSize();
            }
            return names;
        }
        for (int i = 0; i < count; i++) {
            names.add(null);
        }
        return names;
    }

    /** Whether a constructor only passes its arguments, in order, to the superclass constructor of the same descriptor. */
    private static boolean isSuperCallOnly(MethodNode m, String superName) {
        List<AbstractInsnNode> insns = new ArrayList<>();
        for (AbstractInsnNode n : m.instructions) {
            if (n.getOpcode() >= 0) {
                insns.add(n);
            }
        }
        Type[] args = Type.getArgumentTypes(m.desc);
        if (insns.size() != args.length + 3) {
            return false;
        }
        if (!(insns.get(0) instanceof VarInsnNode first) || first.getOpcode() != Opcodes.ALOAD || first.var != 0) {
            return false;
        }
        int slot = 1;
        for (int i = 0; i < args.length; i++) {
            if (!(insns.get(i + 1) instanceof VarInsnNode load)
                    || load.getOpcode() != args[i].getOpcode(Opcodes.ILOAD)
                    || load.var != slot) {
                return false;
            }
            slot += args[i].getSize();
        }
        return insns.get(args.length + 1) instanceof MethodInsnNode call
                && call.getOpcode() == Opcodes.INVOKESPECIAL
                && call.owner.equals(superName)
                && call.name.equals("<init>")
                && call.desc.equals(m.desc)
                && insns.get(args.length + 2).getOpcode() == Opcodes.RETURN;
    }

    // ---- signature parsing ----

    private static TypeName primitive(char descriptor) {
        return switch (descriptor) {
            case 'V' -> TypeName.VOID;
            case 'Z' -> TypeName.BOOLEAN;
            case 'B' -> TypeName.BYTE;
            case 'C' -> TypeName.CHAR;
            case 'S' -> TypeName.SHORT;
            case 'I' -> TypeName.INT;
            case 'J' -> TypeName.LONG;
            case 'F' -> TypeName.FLOAT;
            case 'D' -> TypeName.DOUBLE;
            default -> throw new IllegalArgumentException("unexpected base type " + descriptor);
        };
    }

    /** Builds one type of a signature and hands it to the sink at its end. */
    private final class TypeCollector extends SignatureVisitor {
        private final Consumer<TypeName> sink;
        private ClassName raw;
        private ParameterizedTypeName enclosing;
        private String innerName;
        private final List<TypeName> args = new ArrayList<>();

        TypeCollector(Consumer<TypeName> sink) {
            super(Opcodes.ASM9);
            this.sink = sink;
        }

        @Override
        public void visitBaseType(char descriptor) {
            sink.accept(primitive(descriptor));
        }

        @Override
        public void visitTypeVariable(String name) {
            sink.accept(TypeVariableName.get(name));
        }

        @Override
        public SignatureVisitor visitArrayType() {
            return new TypeCollector(t -> sink.accept(ArrayTypeName.of(t)));
        }

        @Override
        public void visitClassType(String name) {
            raw = className(name);
            enclosing = null;
            innerName = null;
            args.clear();
        }

        @Override
        public void visitInnerClassType(String name) {
            TypeName current = current();
            if (current instanceof ClassName c) {
                raw = c.nestedClass(name);
            } else {
                enclosing = (ParameterizedTypeName) current;
                innerName = name;
            }
            args.clear();
        }

        @Override
        public void visitTypeArgument() {
            args.add(WildcardTypeName.subtypeOf(Object.class));
        }

        @Override
        public SignatureVisitor visitTypeArgument(char wildcard) {
            return new TypeCollector(t -> args.add(
                    switch (wildcard) {
                        case SignatureVisitor.EXTENDS -> WildcardTypeName.subtypeOf(t);
                        case SignatureVisitor.SUPER -> WildcardTypeName.supertypeOf(t);
                        default -> t;
                    }));
        }

        @Override
        public void visitEnd() {
            sink.accept(current());
        }

        private TypeName current() {
            if (enclosing != null) {
                return enclosing.nestedClass(innerName, List.copyOf(args));
            }
            return args.isEmpty() ? raw : ParameterizedTypeName.get(raw, args.toArray(TypeName[]::new));
        }
    }

    /** Parses a class or method signature. */
    private final class SignatureParser extends SignatureVisitor {
        private final Map<String, List<TypeName>> bounds = new LinkedHashMap<>();
        private TypeName superclass;
        private final List<TypeName> interfaces = new ArrayList<>();
        private final List<TypeName> parameters = new ArrayList<>();
        private TypeName returnType;
        private final List<TypeName> exceptions = new ArrayList<>();
        private String currentTypeVariable;

        SignatureParser() {
            super(Opcodes.ASM9);
        }

        @Override
        public void visitFormalTypeParameter(String name) {
            currentTypeVariable = name;
            bounds.put(name, new ArrayList<>());
        }

        @Override
        public SignatureVisitor visitClassBound() {
            List<TypeName> target = bounds.get(currentTypeVariable);
            return new TypeCollector(target::add);
        }

        @Override
        public SignatureVisitor visitInterfaceBound() {
            List<TypeName> target = bounds.get(currentTypeVariable);
            return new TypeCollector(target::add);
        }

        @Override
        public SignatureVisitor visitSuperclass() {
            return new TypeCollector(t -> superclass = t);
        }

        @Override
        public SignatureVisitor visitInterface() {
            return new TypeCollector(interfaces::add);
        }

        @Override
        public SignatureVisitor visitParameterType() {
            return new TypeCollector(parameters::add);
        }

        @Override
        public SignatureVisitor visitReturnType() {
            return new TypeCollector(t -> returnType = t);
        }

        @Override
        public SignatureVisitor visitExceptionType() {
            return new TypeCollector(exceptions::add);
        }

        List<TypeVariableName> typeVariables() {
            List<TypeVariableName> out = new ArrayList<>();
            for (Map.Entry<String, List<TypeName>> e : bounds.entrySet()) {
                List<TypeName> b = new ArrayList<>(e.getValue());
                if (b.size() == 1 && b.get(0).equals(ClassName.OBJECT)) {
                    b.clear(); // <T> is <T extends Object>; <T extends Object & I> keeps Object, its erasure
                }
                out.add(TypeVariableName.get(e.getKey(), b.toArray(TypeName[]::new)));
            }
            return out;
        }
    }
}
