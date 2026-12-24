/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.lang.model.element.Modifier;
import org.objectweb.asm.Opcodes;

/**
 * The bridge generator's command line.
 *
 * <pre>
 * java -jar bridge-generator.jar --foreign &lt;jar&gt;... --foreign-prefix org.cibseven --foreign-label Camunda
 *     --operaton &lt;jar&gt;... --operaton-prefix org.operaton --include &lt;pkg-glob&gt;... [--exclude &lt;pkg-glob&gt;...]
 *     [--callbacks &lt;file&gt;] [--handwritten &lt;file&gt;] --header &lt;file&gt; --core-package &lt;pkg&gt; --out &lt;dir&gt;
 *     [--skeleton-out &lt;dir&gt;]
 * </pre>
 *
 * <p>Exit 0 on success. Exit 1, writing nothing, when any foreign public type is neither generatable nor listed in
 * {@code --handwritten}, when overloads collide after mapping, or on any other error; every offending name is
 * printed.
 */
public final class Main {

    /** The prefix of the header line that marks a generated file. */
    static final String GENERATED_MARKER = "// GENERATED";

    static final String USAGE = "usage: java -jar bridge-generator.jar --foreign <jar>... --foreign-prefix <pkg>"
            + " --foreign-label <Label> --operaton <jar>... --operaton-prefix <pkg> --include <pkg-glob>..."
            + " [--exclude <pkg-glob>...] [--library <jar>...] [--callbacks <file>] [--handwritten <file>]"
            + " [--references <file> [--ignore-references <pkg-glob>...]] --header <file>"
            + " --core-package <pkg> --out <dir> [--skeleton-out <dir>]";

    /** A failure the generator reports by name (exit 1), never a partial output. */
    static final class GeneratorException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        GeneratorException(String message) {
            super(message);
        }

        GeneratorException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** What every writer needs. */
    record Context(ApiModel foreign, ApiModel operaton, NameMap names, String corePackage, ClassLoader foreignLoader) {
        ClassName bridge() {
            return ClassName.get(corePackage, "Bridge");
        }

        ClassName exceptions() {
            return ClassName.get(corePackage, "Exceptions");
        }

        ClassName notImplemented() {
            return ClassName.get(corePackage, "NotImplemented");
        }

        ClassName adapter() {
            return ClassName.get(corePackage, "Adapter");
        }
    }

    private Main() {}

    public static void main(String[] args) {
        System.exit(run(args, System.err));
    }

    /** Runs the generator; returns the exit code. */
    static int run(String[] args, PrintStream err) {
        Options options;
        try {
            options = Options.parse(args);
        } catch (GeneratorException e) {
            err.println("error: " + e.getMessage());
            err.println(USAGE);
            return 1;
        }
        try {
            List<String> errors = new Generation(options, err).run();
            if (!errors.isEmpty()) {
                for (String e : new TreeSet<>(errors)) {
                    err.println("error: " + e);
                }
                err.println(errors.size() + " error(s); nothing written.");
                return 1;
            }
            return 0;
        } catch (GeneratorException | UncheckedIOException e) {
            err.println("error: " + e.getMessage());
            return 1;
        }
    }

    // ---- options ----

    static final class Options {
        final List<Path> foreign = new ArrayList<>();
        final List<Path> operaton = new ArrayList<>();
        final List<Path> library = new ArrayList<>();
        final List<String> includes = new ArrayList<>();
        final List<String> excludes = new ArrayList<>();
        final List<String> ignoredReferences = new ArrayList<>();
        String foreignPrefix;
        String foreignLabel;
        String operatonPrefix;
        Path callbacks;
        Path handwritten;
        Path references;
        Path header;
        String corePackage;
        Path out;
        /** Where skeletons of hand-written types go (default: {@link #out}); they are formatted and edited there. */
        Path skeletonOut;

        static Options parse(String[] args) {
            Map<String, List<String>> values = new LinkedHashMap<>();
            String current = null;
            for (String a : args) {
                if (a.startsWith("--")) {
                    if (!Set.of(
                                    "--foreign",
                                    "--foreign-prefix",
                                    "--foreign-label",
                                    "--operaton",
                                    "--operaton-prefix",
                                    "--include",
                                    "--exclude",
                                    "--library",
                                    "--callbacks",
                                    "--handwritten",
                                    "--references",
                                    "--ignore-references",
                                    "--header",
                                    "--core-package",
                                    "--out",
                                    "--skeleton-out")
                            .contains(a)) {
                        throw new GeneratorException("unknown option " + a);
                    }
                    current = a;
                    values.computeIfAbsent(a, k -> new ArrayList<>());
                } else if (current == null) {
                    throw new GeneratorException("argument " + a + " before any option");
                } else {
                    values.get(current).add(a);
                }
            }
            List<String> missing = new ArrayList<>();
            for (String required : List.of(
                    "--foreign",
                    "--foreign-prefix",
                    "--foreign-label",
                    "--operaton",
                    "--operaton-prefix",
                    "--include",
                    "--header",
                    "--core-package",
                    "--out")) {
                if (values.getOrDefault(required, List.of()).isEmpty()) {
                    missing.add(required);
                }
            }
            if (!missing.isEmpty()) {
                throw new GeneratorException("missing " + String.join(", ", missing));
            }
            Options o = new Options();
            values.get("--foreign").forEach(v -> o.foreign.add(Path.of(v)));
            values.get("--operaton").forEach(v -> o.operaton.add(Path.of(v)));
            values.getOrDefault("--library", List.of()).forEach(v -> o.library.add(Path.of(v)));
            o.includes.addAll(values.get("--include"));
            o.excludes.addAll(values.getOrDefault("--exclude", List.of()));
            o.ignoredReferences.addAll(values.getOrDefault("--ignore-references", List.of()));
            o.foreignPrefix = single(values, "--foreign-prefix");
            o.foreignLabel = single(values, "--foreign-label");
            o.operatonPrefix = single(values, "--operaton-prefix");
            o.corePackage = single(values, "--core-package");
            o.header = Path.of(single(values, "--header"));
            o.out = Path.of(single(values, "--out")).toAbsolutePath().normalize();
            o.skeletonOut = values.containsKey("--skeleton-out")
                    ? Path.of(single(values, "--skeleton-out")).toAbsolutePath().normalize()
                    : o.out;
            if (values.containsKey("--callbacks")) {
                o.callbacks = Path.of(single(values, "--callbacks"));
            }
            if (values.containsKey("--handwritten")) {
                o.handwritten = Path.of(single(values, "--handwritten"));
            }
            if (values.containsKey("--references")) {
                o.references = Path.of(single(values, "--references"));
            }
            return o;
        }

        private static String single(Map<String, List<String>> values, String option) {
            List<String> v = values.get(option);
            if (v.size() != 1) {
                throw new GeneratorException(option + " takes exactly one value, got " + v);
            }
            return v.get(0);
        }
    }

    // ---- the run ----

    private static final class Generation {
        private final Options options;
        private final List<String> errors = new ArrayList<>();
        private final Map<String, String> generated = new TreeMap<>();
        private final Map<String, String> skeletons = new TreeMap<>();
        private final List<RegistrationWriter.Entry> registrations = new ArrayList<>();
        private final Map<String, String> operatonOwners = new TreeMap<>();
        private final PrintStream err;
        private String header;

        Generation(Options options, PrintStream err) {
            this.options = options;
            this.err = err;
        }

        List<String> run() {
            header = read(options.header);
            if (!header.endsWith("\n")) {
                header = header + "\n";
            }
            if (header.lines().noneMatch(l -> l.startsWith(GENERATED_MARKER))) {
                throw new GeneratorException("the header " + options.header + " has no line starting with "
                        + GENERATED_MARKER + " (it marks generated files)");
            }
            NameMap names = new NameMap(options.foreignPrefix, options.foreignLabel, options.operatonPrefix);
            List<Path> foreignAndLibrary = new ArrayList<>(options.foreign);
            foreignAndLibrary.addAll(options.library);
            ApiModel foreign = ApiModel.load(foreignAndLibrary);
            ApiModel operaton = ApiModel.load(options.operaton);
            try (URLClassLoader loader =
                    new URLClassLoader(urls(foreignAndLibrary), ClassLoader.getPlatformClassLoader())) {
                Context ctx = new Context(foreign, operaton, names, options.corePackage, loader);
                plan(ctx);
            } catch (IOException e) {
                throw new UncheckedIOException("cannot close the foreign class loader", e);
            }
            if (errors.isEmpty()) {
                write(names);
            }
            return errors;
        }

        private void plan(Context ctx) {
            ApiModel foreign = ctx.foreign();
            NameMap names = ctx.names();
            List<Pattern> includes = options.includes.stream().map(Main::glob).toList();
            List<Pattern> excludes = options.excludes.stream().map(Main::glob).toList();
            Set<String> callbacks = typeList(options.callbacks, "--callbacks", foreign);
            Set<String> handwritten = typeList(options.handwritten, "--handwritten", foreign);

            // the public foreign types under the includes and not under the excludes
            List<ApiModel.ClassInfo> publicTypes = new ArrayList<>();
            for (ApiModel.ClassInfo c : foreign.classes()) {
                if (!names.isForeign(c.name()) || c.isSynthetic() || c.isLocalOrAnonymous() || isLibrary(foreign, c)) {
                    continue; // a library class is on the bridge class path as released, never generated
                }
                ApiModel.ClassInfo top = topLevel(foreign, c);
                String pkg = top.packageName() + ".";
                if (includes.stream().noneMatch(p -> p.matcher(pkg).matches())
                        || excludes.stream().anyMatch(p -> p.matcher(pkg).matches())) {
                    continue;
                }
                if (isPublicApi(foreign, c)) {
                    publicTypes.add(c);
                }
            }
            List<String> publicNames = new ArrayList<>();
            publicTypes.forEach(c -> publicNames.add(c.binaryName()));
            generated.put("../foreign-public-types.txt", lines(publicNames));

            Set<String> topLevel = new TreeSet<>();
            for (ApiModel.ClassInfo c : publicTypes) {
                if (!c.isMember()) {
                    topLevel.add(c.name());
                }
            }
            for (String callback : callbacks) {
                ApiModel.ClassInfo c = foreign.require(callback);
                if (!c.isInterface()) {
                    errors.add("--callbacks: " + c.binaryName() + " is not an interface");
                } else if (c.isMember()) {
                    errors.add("--callbacks: " + c.binaryName() + " is a nested type; list top-level interfaces");
                } else {
                    topLevel.add(callback);
                }
            }
            for (String h : handwritten) {
                ApiModel.ClassInfo c = foreign.require(h);
                if (c.isMember()) {
                    errors.add("--handwritten: " + c.binaryName() + " is a nested type; list its top-level type");
                } else {
                    topLevel.add(h);
                }
            }

            // which top-level types are generated; the hand-written ones are skeletons
            List<ApiModel.ClassInfo> generatedTop = new ArrayList<>();
            Set<String> generatedNames = new TreeSet<>();
            for (String name : topLevel) {
                ApiModel.ClassInfo c = foreign.require(name);
                try {
                    checkOverloads(ctx, c);
                    if (handwritten.contains(name)) {
                        continue;
                    }
                    List<String> reasons = DeclarationWriter.reasons(c, foreign);
                    if (!reasons.isEmpty()) {
                        errors.add(c.binaryName() + " is neither generatable nor listed in --handwritten: "
                                + String.join("; ", reasons));
                        continue;
                    }
                    generatedTop.add(c);
                    emittedNames(foreign, c, generatedNames);
                } catch (RuntimeException e) {
                    // any per-type failure names its type; the run goes on to report every offender
                    errors.add(c.binaryName() + ": " + describe(e));
                }
            }

            // the skeletons the generated API, the hand-written types and the extensions' references need
            Closure.References references = options.references == null
                    ? Closure.References.empty()
                    : Closure.References.read(
                            options.references,
                            options.ignoredReferences.stream()
                                    .map(g -> g.contains("#") ? Pattern.compile(Pattern.quote(g.strip())) : glob(g))
                                    .toList());
            Closure closure = new Closure(foreign, names, generatedNames, handwritten, options.library, references);
            errors.addAll(closure.errors());

            DeclarationWriter declarations = new DeclarationWriter(ctx, new EnumWriter(ctx), new ExceptionWriter(ctx));
            List<ApiModel.ClassInfo> declaredInterfaces = new ArrayList<>();
            for (ApiModel.ClassInfo c : generatedTop) {
                try {
                    generated.put(path(foreign, c), header + javaFile(foreign, c, declarations.typeSpec(c)));
                    collectInterfaces(foreign, c, declaredInterfaces);
                    planConversions(ctx, c);
                    recordStatics(ctx, c);
                } catch (RuntimeException e) {
                    errors.add(c.binaryName() + ": " + describe(e));
                }
            }
            SkeletonWriter skeletonWriter = new SkeletonWriter(ctx, closure);
            List<String> closureLines = new ArrayList<>();
            for (Map.Entry<String, Closure.Level> e : closure.levels().entrySet()) {
                ApiModel.ClassInfo c = foreign.require(e.getKey());
                if (!handwritten.contains(topLevel(foreign, c).name())) {
                    closureLines.add(c.binaryName() + " " + e.getValue().name().toLowerCase(java.util.Locale.ROOT)
                            + " (" + closure.reason(c.name()) + ")");
                }
                if (c.isMember()) {
                    continue;
                }
                try {
                    TypeSpec spec = skeletonWriter.typeSpec(c);
                    if (handwritten.contains(c.name())) {
                        skeletons.put(path(foreign, c), SkeletonWriter.header(header) + javaFile(foreign, c, spec));
                    } else {
                        generated.put(path(foreign, c), header + javaFile(foreign, c, spec));
                    }
                    skeletonWriter.recordOmitted(c, names);
                    collectFullInterfaces(foreign, closure, c, declaredInterfaces);
                } catch (RuntimeException ex) {
                    errors.add(c.binaryName() + ": " + describe(ex));
                }
            }
            generated.put("../bridge-skeleton-closure.txt", lines(closureLines));
            // every skipped reference stays visible: the runs that cover those packages work from this list
            generated.put(
                    "../bridge-ignored-references.txt",
                    lines(references.ignored().entrySet().stream()
                            .map(e -> e.getKey() + " " + e.getValue())
                            .toList()));
            if (!references.ignored().isEmpty()) {
                err.println("note: --ignore-references skipped "
                        + references.ignored().values().stream()
                                .mapToInt(Integer::intValue)
                                .sum()
                        + " references to " + references.ignored().size()
                        + " types (listed in bridge-ignored-references.txt)");
            }

            FacadeWriter facades = new FacadeWriter(ctx);
            ReverseWriter reverses = new ReverseWriter(ctx);
            for (ApiModel.ClassInfo f : declaredInterfaces) {
                Optional<ApiModel.ClassInfo> o = ctx.operaton().find(names.toOperaton(f.name()));
                boolean callback = callbacks.contains(f.name());
                if (o.isEmpty() || !o.get().isInterface() || !publicAllTheWay(ctx.operaton(), o.get())) {
                    names.record(f.binaryName(), NameMap.NOT_IMPLEMENTED);
                    if (callback) {
                        errors.add("--callbacks: " + f.binaryName() + " has no Operaton counterpart interface "
                                + names.toOperaton(f.name()).replace('/', '.'));
                    }
                    continue;
                }
                try {
                    names.record(f.binaryName(), o.get().binaryName());
                    owner(o.get(), f);
                    TypeSpec facade = facades.typeSpec(f, o.get());
                    ClassName facadeName = FacadeWriter.facadeName(foreign, f);
                    generated.put(
                            path(facadeName),
                            header
                                    + JavaFile.builder(facadeName.packageName(), facade)
                                            .skipJavaLangImports(true)
                                            .indent("    ")
                                            .build());
                    if (callback) {
                        TypeSpec reverse = reverses.typeSpec(f, o.get());
                        ClassName reverseName = ReverseWriter.reverseName(ctx, f);
                        generated.put(
                                path(reverseName),
                                header
                                        + JavaFile.builder(reverseName.packageName(), reverse)
                                                .skipJavaLangImports(true)
                                                .indent("    ")
                                                .build());
                    }
                    registrations.add(
                            new RegistrationWriter.Entry(RegistrationWriter.Kind.FACADE, f, o.get(), callback));
                } catch (RuntimeException e) {
                    errors.add(f.binaryName() + ": " + describe(e));
                }
            }
            checkReverseNames(ctx, callbacks);

            ClassName registrationsName = ClassName.get(ctx.corePackage(), "Registrations");
            generated.put(
                    path(registrationsName),
                    header
                            + JavaFile.builder(ctx.corePackage(), new RegistrationWriter(ctx).typeSpec(registrations))
                                    .skipJavaLangImports(true)
                                    .indent("    ")
                                    .build());
            generated.put("../bridge-name-map.txt", lines(names.lines()));
        }

        /** Registrations for the generated enums and exceptions of a type (and its nested types). */
        private void planConversions(Context ctx, ApiModel.ClassInfo c) {
            ApiModel foreign = ctx.foreign();
            NameMap names = ctx.names();
            DeclarationWriter.Kind kind = DeclarationWriter.kind(c, foreign);
            if (kind == DeclarationWriter.Kind.ENUM || kind == DeclarationWriter.Kind.EXCEPTION) {
                Optional<ApiModel.ClassInfo> o = ctx.operaton().find(names.toOperaton(c.name()));
                String target = NameMap.NOT_IMPLEMENTED;
                if (kind == DeclarationWriter.Kind.ENUM
                        && o.isPresent()
                        && o.get().isEnum()) {
                    registrations.add(new RegistrationWriter.Entry(RegistrationWriter.Kind.ENUM, c, o.get(), false));
                    owner(o.get(), c);
                    target = o.get().binaryName();
                } else if (kind == DeclarationWriter.Kind.EXCEPTION && o.isPresent()) {
                    target = exceptionRegistration(ctx, c, o.get());
                }
                names.record(c.binaryName(), target);
            }
            for (String member : c.memberClasses()) {
                ApiModel.ClassInfo nested = foreign.require(member);
                if (nested.isPublic() || nested.isProtected()) {
                    planConversions(ctx, nested);
                }
            }
        }

        /** Static interface methods of a generated declaration throw NotImplemented: record them in the name map. */
        private void recordStatics(Context ctx, ApiModel.ClassInfo c) {
            if (c.isInterface()) {
                for (ApiModel.MethodInfo m : c.methods()) {
                    if (m.isStatic()
                            && m.isPublic()
                            && !m.isSyntheticOrBridge()
                            && !m.name().startsWith("<")) {
                        ctx.names()
                                .record(
                                        c.binaryName() + "#" + m.readable(),
                                        NameMap.NOT_IMPLEMENTED + " (static method)");
                    }
                }
            }
            for (String member : c.memberClasses()) {
                ApiModel.ClassInfo nested = ctx.foreign().require(member);
                if (nested.isPublic() || nested.isProtected()) {
                    recordStatics(ctx, nested);
                }
            }
        }

        private String exceptionRegistration(Context ctx, ApiModel.ClassInfo f, ApiModel.ClassInfo o) {
            boolean runtime = ctx.foreign().isSubtype(f.name(), "java/lang/RuntimeException")
                    && ctx.operaton().isSubtype(o.name(), "java/lang/RuntimeException");
            if (!runtime) {
                return NameMap.NOT_IMPLEMENTED + " (" + o.binaryName() + ": not a RuntimeException on both sides)";
            }
            if (RegistrationWriter.exceptionFactory(ctx.foreign(), f).isEmpty()
                    || RegistrationWriter.exceptionFactory(ctx.operaton(), o).isEmpty()) {
                return NameMap.NOT_IMPLEMENTED + " (" + o.binaryName()
                        + ": no public (String, Throwable) or (String) constructor on both sides)";
            }
            registrations.add(new RegistrationWriter.Entry(RegistrationWriter.Kind.EXCEPTION, f, o, false));
            owner(o, f);
            return o.binaryName();
        }

        /** Two foreign types mapping to one Operaton type would register it twice. */
        private void owner(ApiModel.ClassInfo operaton, ApiModel.ClassInfo foreign) {
            String previous = operatonOwners.putIfAbsent(operaton.name(), foreign.name());
            if (previous != null && !previous.equals(foreign.name())) {
                errors.add(previous.replace('/', '.') + " and " + foreign.binaryName() + " both map to "
                        + operaton.binaryName());
            }
        }

        private void checkReverseNames(Context ctx, Set<String> callbacks) {
            Map<String, String> byName = new TreeMap<>();
            for (String c : callbacks) {
                ApiModel.ClassInfo info = ctx.foreign().require(c);
                String reverse = ReverseWriter.reverseName(ctx, info).reflectionName();
                String previous = byName.putIfAbsent(reverse, info.binaryName());
                if (previous != null) {
                    errors.add("--callbacks: " + previous + " and " + info.binaryName()
                            + " both need the reverse adapter " + reverse);
                }
            }
        }

        /** Overloads of one type whose erased parameters collide after type mapping. */
        private void checkOverloads(Context ctx, ApiModel.ClassInfo c) {
            Map<String, List<String>> byMapped = new TreeMap<>();
            for (ApiModel.MethodInfo m : c.methods()) {
                if (m.isSyntheticOrBridge() || m.name().startsWith("<") || m.isPrivate()) {
                    continue;
                }
                byMapped.computeIfAbsent(m.name() + ctx.names().mapParameters(m.desc()), k -> new ArrayList<>())
                        .add(c.binaryName() + "#" + m.readable());
            }
            if (c.isInterface()) {
                // inherited members collide too: a facade implements them all in one class
                for (Members.Resolved r : Members.collect(ctx.foreign(), c)) {
                    if (r.declaring() != c) {
                        byMapped.computeIfAbsent(
                                        r.name()
                                                + ctx.names()
                                                        .mapParameters(
                                                                r.method().desc()),
                                        k -> new ArrayList<>())
                                .add(r.declaring().binaryName() + "#"
                                        + r.method().readable());
                    }
                }
            }
            for (List<String> group : byMapped.values()) {
                if (group.size() > 1) {
                    Collections.sort(group);
                    errors.add("overloads collide after mapping to Operaton types"
                            + (c.isInterface() ? " in " + c.binaryName() : "") + ": " + String.join(" and ", group));
                }
            }
            for (String member : c.memberClasses()) {
                checkOverloads(ctx, ctx.foreign().require(member));
            }
        }

        /** The internal names of a generated type and the nested types its declaration emits. */
        private void emittedNames(ApiModel model, ApiModel.ClassInfo c, Set<String> out) {
            out.add(c.name());
            for (String member : c.memberClasses()) {
                ApiModel.ClassInfo nested = model.require(member);
                if (nested.isPublic() || nested.isProtected()) {
                    emittedNames(model, nested, out);
                }
            }
        }

        /** The interfaces of a skeleton a facade can implement: those declared in full, public all the way out. */
        private void collectFullInterfaces(
                ApiModel model, Closure closure, ApiModel.ClassInfo c, List<ApiModel.ClassInfo> out) {
            if (!c.isPublic() || closure.level(c.name()).isEmpty()) {
                return;
            }
            if (c.isInterface() && closure.level(c.name()).get() == Closure.Level.FULL) {
                out.add(c);
            }
            for (String member : c.memberClasses()) {
                collectFullInterfaces(model, closure, model.require(member), out);
            }
        }

        private boolean isLibrary(ApiModel model, ApiModel.ClassInfo c) {
            Optional<Path> origin = model.origin(c.name());
            return origin.isPresent()
                    && options.library.stream()
                            .anyMatch(l -> l.toAbsolutePath()
                                    .normalize()
                                    .equals(origin.get().toAbsolutePath().normalize()));
        }

        /** The interfaces a facade can implement: public all the way out (a facade lives in another package). */
        private void collectInterfaces(ApiModel model, ApiModel.ClassInfo c, List<ApiModel.ClassInfo> out) {
            if (!c.isPublic()) {
                return;
            }
            if (c.isInterface()) {
                out.add(c);
            }
            for (String member : c.memberClasses()) {
                collectInterfaces(model, model.require(member), out);
            }
        }

        private void write(NameMap names) {
            Path out = options.out;
            try {
                Set<Path> written = new LinkedHashSet<>();
                for (Map.Entry<String, String> e : generated.entrySet()) {
                    Path target = out.resolve(e.getKey()).normalize();
                    writeFile(target, e.getValue());
                    written.add(target);
                }
                for (Map.Entry<String, String> e : skeletons.entrySet()) {
                    Path target = options.skeletonOut.resolve(e.getKey()).normalize();
                    if (!Files.exists(target)) {
                        writeFile(target, e.getValue());
                    }
                    written.add(target);
                }
                deleteStale(out, written);
            } catch (IOException e) {
                throw new UncheckedIOException("cannot write the generated sources under " + out, e);
            }
        }

        /** Removes generated files (marked by the header's {@code // GENERATED} line) that this run no longer writes. */
        private void deleteStale(Path out, Set<Path> written) throws IOException {
            String marker = header.lines()
                    .filter(l -> l.startsWith(GENERATED_MARKER))
                    .findFirst()
                    .orElseThrow();
            long headerLines = header.lines().count();
            List<Path> stale = new ArrayList<>();
            try (Stream<Path> walk = Files.walk(out)) {
                for (Path p : walk.filter(f -> f.toString().endsWith(".java"))
                        .sorted()
                        .toList()) {
                    if (written.contains(p.normalize())) {
                        continue;
                    }
                    try (Stream<String> head = Files.lines(p, StandardCharsets.UTF_8)) {
                        if (head.limit(headerLines).anyMatch(marker::equals)) {
                            stale.add(p);
                        }
                    }
                }
            }
            for (Path p : stale) {
                Files.delete(p);
            }
        }

        private static void writeFile(Path target, String content) throws IOException {
            Files.createDirectories(target.getParent());
            Files.writeString(target, content, StandardCharsets.UTF_8);
        }

        private Set<String> typeList(Path file, String option, ApiModel foreign) {
            Set<String> out = new TreeSet<>();
            if (file == null) {
                return out;
            }
            for (String line : read(file).split("\n")) {
                String t = line.strip();
                if (t.isEmpty() || t.startsWith("#")) {
                    continue;
                }
                String internal = t.replace('.', '/');
                if (foreign.find(internal).isEmpty()) {
                    errors.add(option + ": " + t + " is not a class of the --foreign jars (nested types use $)");
                } else {
                    out.add(internal);
                }
            }
            return out;
        }
    }

    // ---- helpers shared by the writers ----

    static ApiModel.ClassInfo topLevel(ApiModel model, ApiModel.ClassInfo c) {
        ApiModel.ClassInfo t = c;
        while (t.isMember()) {
            t = model.require(t.outerName());
        }
        return t;
    }

    /**
     * The message of an expected per-type failure; any other exception (a generator defect) with its class and the
     * frame it came from, so it is reported by type name rather than aborting the run.
     */
    static String describe(RuntimeException e) {
        if (e instanceof GeneratorException
                || e instanceof IllegalStateException
                || e instanceof IllegalArgumentException) {
            return e.getMessage();
        }
        StackTraceElement[] trace = e.getStackTrace();
        return e + (trace.length > 0 ? " at " + trace[0] : "");
    }

    /** Public, and every enclosing type public too. */
    static boolean publicAllTheWay(ApiModel model, ApiModel.ClassInfo c) {
        for (ApiModel.ClassInfo t = c; ; t = model.require(t.outerName())) {
            if (!t.isPublic()) {
                return false;
            }
            if (!t.isMember()) {
                return true;
            }
        }
    }

    /** A public top-level type, or a public/protected member of one, all the way out. */
    static boolean isPublicApi(ApiModel model, ApiModel.ClassInfo c) {
        ApiModel.ClassInfo t = c;
        while (t.isMember()) {
            if (!t.isPublic() && !t.isProtected()) {
                return false;
            }
            t = model.require(t.outerName());
        }
        return t.isPublic();
    }

    /**
     * A package glob as a regex over {@code <package>.}: {@code *} matches within one name segment, {@code **} any
     * number of whole segments (none included), so {@code org.x.**} matches {@code org.x} and every package below it.
     */
    static Pattern glob(String glob) {
        StringBuilder sb = new StringBuilder();
        for (String segment : glob.strip().split("\\.")) {
            if (segment.equals("**")) {
                sb.append("(?:[^.]+\\.)*");
            } else {
                for (String part : segment.split("\\*", -1)) {
                    sb.append(Pattern.quote(part)).append("[^.]*");
                }
                sb.setLength(sb.length() - "[^.]*".length());
                sb.append("\\.");
            }
        }
        return Pattern.compile(sb.toString());
    }

    static Modifier[] fieldModifiers(int access) {
        List<Modifier> m = new ArrayList<>(visibility(access));
        if ((access & Opcodes.ACC_STATIC) != 0) {
            m.add(Modifier.STATIC);
        }
        if ((access & Opcodes.ACC_FINAL) != 0) {
            m.add(Modifier.FINAL);
        }
        if ((access & Opcodes.ACC_TRANSIENT) != 0) {
            m.add(Modifier.TRANSIENT);
        }
        if ((access & Opcodes.ACC_VOLATILE) != 0) {
            m.add(Modifier.VOLATILE);
        }
        return m.toArray(Modifier[]::new);
    }

    static Modifier[] methodModifiers(int access) {
        List<Modifier> m = new ArrayList<>(visibility(access));
        if ((access & Opcodes.ACC_ABSTRACT) != 0) {
            m.add(Modifier.ABSTRACT);
        }
        if ((access & Opcodes.ACC_STATIC) != 0) {
            m.add(Modifier.STATIC);
        }
        if ((access & Opcodes.ACC_FINAL) != 0) {
            m.add(Modifier.FINAL);
        }
        return m.toArray(Modifier[]::new);
    }

    private static List<Modifier> visibility(int access) {
        if ((access & Opcodes.ACC_PUBLIC) != 0) {
            return List.of(Modifier.PUBLIC);
        }
        if ((access & Opcodes.ACC_PROTECTED) != 0) {
            return List.of(Modifier.PROTECTED);
        }
        if ((access & Opcodes.ACC_PRIVATE) != 0) {
            return List.of(Modifier.PRIVATE);
        }
        return List.of();
    }

    /** A parameter name that cannot clash with the generated locals. */
    static String parameterName(String name) {
        return name.equals("bridgeResult") || name.equals("bridgeError") ? name + "Arg" : name;
    }

    /** {@code equals}, {@code hashCode} and {@code toString} of a facade or reverse adapter (the Adapter contract). */
    static List<MethodSpec> adapterObjectMethods(Context ctx, String foreignSimpleName) {
        TypeName anyAdapter = ParameterizedTypeName.get(ctx.adapter(), WildcardTypeName.subtypeOf(Object.class));
        return List.of(
                MethodSpec.methodBuilder("equals")
                        .addAnnotation(Override.class)
                        .addModifiers(Modifier.PUBLIC)
                        .returns(TypeName.BOOLEAN)
                        .addParameter(Object.class, "other")
                        .addStatement(
                                "return other instanceof $T adapter && this.delegate.equals(adapter.unwrap())",
                                anyAdapter)
                        .build(),
                MethodSpec.methodBuilder("hashCode")
                        .addAnnotation(Override.class)
                        .addModifiers(Modifier.PUBLIC)
                        .returns(TypeName.INT)
                        .addStatement("return this.delegate.hashCode()")
                        .build(),
                MethodSpec.methodBuilder("toString")
                        .addAnnotation(Override.class)
                        .addModifiers(Modifier.PUBLIC)
                        .returns(String.class)
                        .addStatement("return $S + this.delegate + $S", foreignSimpleName + "[", "]")
                        .build());
    }

    /**
     * Whether every checked exception the called method declares is covered by what the calling method declares.
     * Only JDK checked exceptions can cross (the bridge translates runtime exceptions only).
     */
    static boolean checkedExceptionsCovered(
            ApiModel thrownModel,
            List<TypeName> thrown,
            ApiModel declaredModel,
            List<TypeName> declared,
            Map<String, List<TypeName>> thrownBounds,
            Map<String, List<TypeName>> declaredBounds) {
        for (TypeName t : thrown) {
            String internal = Members.internalName((ClassName) Members.erasure(t, thrownBounds));
            if (!thrownModel.isChecked(internal)) {
                continue;
            }
            boolean covered = false;
            for (TypeName d : declared) {
                String declaredInternal = Members.internalName((ClassName) Members.erasure(d, declaredBounds));
                if (declaredInternal.startsWith("java/")
                        && internal.startsWith("java/")
                        && thrownModel.isSubtype(internal, declaredInternal)) {
                    covered = true;
                    break;
                }
            }
            if (!covered) {
                return false;
            }
        }
        return true;
    }

    // ---- files ----

    private static String javaFile(ApiModel model, ApiModel.ClassInfo c, TypeSpec spec) {
        return JavaFile.builder(model.className(c.name()).packageName(), spec)
                .skipJavaLangImports(true)
                .indent("    ")
                .build()
                .toString();
    }

    private static String path(ApiModel model, ApiModel.ClassInfo c) {
        return path(model.className(c.name()));
    }

    private static String path(ClassName name) {
        return name.packageName().replace('.', '/') + "/" + name.simpleNames().get(0) + ".java";
    }

    private static String lines(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String l : lines) {
            sb.append(l).append('\n');
        }
        return sb.toString();
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
    }

    private static URL[] urls(List<Path> paths) {
        URL[] urls = new URL[paths.size()];
        for (int i = 0; i < paths.size(); i++) {
            try {
                urls[i] = paths.get(i).toUri().toURL();
            } catch (MalformedURLException e) {
                throw new GeneratorException("not a valid path: " + paths.get(i), e);
            }
        }
        return urls;
    }
}
