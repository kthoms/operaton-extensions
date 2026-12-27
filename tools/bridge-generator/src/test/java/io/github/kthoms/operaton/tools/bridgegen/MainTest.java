/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class MainTest {

    private static List<String> badArgs(Path work, String pkg) {
        List<String> args = TestSupport.apiArgs(work);
        args.set(args.indexOf("fixture.foreign.api.**"), pkg);
        return args;
    }

    @Test
    void unlistedConcreteClassFailsWithItsName() {
        Path work = TestSupport.workDir("main-concrete");
        TestSupport.Result result = TestSupport.run(work, badArgs(work, "fixture.foreign.bad.concrete.**"));
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr())
                .contains("fixture.foreign.bad.concrete.Helper")
                .contains("--handwritten")
                .doesNotContain("fixture.foreign.bad.concrete.Fine");
        // nothing is written on failure
        assertThat(Files.exists(work.resolve("gen"))).isFalse();
    }

    @Test
    void collidingOverloadsFailWithBothNames() {
        Path work = TestSupport.workDir("main-overload");
        TestSupport.Result result = TestSupport.run(work, badArgs(work, "fixture.foreign.bad.overload.**"));
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr())
                .contains("fixture.foreign.bad.overload.Clash#handle(fixture.foreign.bad.overload.CamundaThing)")
                .contains("fixture.foreign.bad.overload.Clash#handle(fixture.foreign.bad.overload.OperatonThing)")
                // an inherited overload collides with a declared one
                .contains(
                        "in fixture.foreign.bad.overload.InheritedClash:"
                                + " fixture.foreign.bad.overload.ClashBase#accept(fixture.foreign.bad.overload.CamundaThing)"
                                + " and fixture.foreign.bad.overload.InheritedClash#accept(fixture.foreign.bad.overload.OperatonThing)");
        assertThat(Files.exists(work.resolve("gen"))).isFalse();
    }

    @Test
    void duplicateClassesAcrossForeignJarsFailWithTheJars() throws Exception {
        Path work = TestSupport.workDir("main-duplicate");
        List<String> args = TestSupport.apiArgs(work);
        Path copy = Files.copy(work.resolve("foreign.jar"), work.resolve("foreign-copy.jar"));
        args.add(args.indexOf("--foreign") + 2, copy.toString());
        TestSupport.Result result = TestSupport.run(work, args);
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr())
                .contains("classes present in more than one jar")
                .contains("fixture.foreign.api.TaskService (foreign.jar, foreign-copy.jar)");
        assertThat(Files.exists(work.resolve("gen"))).isFalse();
    }

    @Test
    void unexpectedPerTypeFailureIsNamedWithItsCause() {
        assertThat(Main.describe(new IllegalArgumentException("not a foreign name")))
                .isEqualTo("not a foreign name");
        assertThat(Main.describe(new NullPointerException("boom")))
                .startsWith("java.lang.NullPointerException: boom at ");
    }

    @Test
    void referencedMemberMissingFromTheForeignJarsFails() {
        Path work = TestSupport.workDir("main-missing-reference");
        List<String> args = TestSupport.apiArgs(work);
        TestSupport.write(
                work.resolve("references.txt"),
                TestSupport.REFERENCES
                        + "fixture.foreign.api.TaskService#nope()V\nfixture.foreign.api.impl.Gone\n"
                        + "fixture.foreign.ignored.Absent#FIELD x:I\n");
        // an ignored package's references are skipped (here: one that would fail too)
        args.addAll(List.of("--ignore-references", "fixture.foreign.ignored.**"));
        TestSupport.Result result = TestSupport.run(work, args);
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr())
                .contains(
                        "referenced member fixture.foreign.api.TaskService#nope()V does not exist in the foreign jars")
                .contains("fixture.foreign.api.impl.Gone (needed: referenced by the extensions) is not in the --foreign"
                        + " or --library jars")
                .doesNotContain("fixture.foreign.ignored");
        assertThat(Files.exists(work.resolve("gen"))).isFalse();
    }

    @Test
    void ignoredReferencesAreListedPerOwnerWithTheirCount() throws Exception {
        Path work = TestSupport.workDir("main-ignored-references");
        List<String> args = TestSupport.apiArgs(work);
        TestSupport.write(
                work.resolve("references.txt"),
                TestSupport.REFERENCES
                        + "fixture.foreign.ignored.Absent\n"
                        + "fixture.foreign.ignored.Absent#FIELD x:I\n"
                        + "fixture.foreign.ignored.Absent#run()V override\n"
                        + "fixture.foreign.ignored.deep.Other#call()V\n");
        args.addAll(List.of("--ignore-references", "fixture.foreign.ignored.**"));
        TestSupport.Result result = TestSupport.run(work, args);
        assertThat(result.exitCode()).as(result.stderr()).isZero();
        assertThat(Files.readString(work.resolve("gen/bridge-ignored-references.txt")))
                .isEqualTo("fixture.foreign.ignored.Absent 3\nfixture.foreign.ignored.deep.Other 1\n");
        assertThat(result.stderr())
                .contains("note: --ignore-references skipped 4 references to 2 types"
                        + " (listed in bridge-ignored-references.txt)");
    }

    @Test
    void ignoreReferencesAlsoTakesOneClassAndKeepsItsPackageNeighbours() throws Exception {
        Path work = TestSupport.workDir("main-ignored-class");
        List<String> args = TestSupport.apiArgs(work);
        // the members of one class that its jar no longer has are skipped by its binary name; the other types of
        // the package are still checked (a package glob would skip them all)
        TestSupport.write(
                work.resolve("references.txt"),
                TestSupport.REFERENCES
                        + "fixture.foreign.ignored.Absent\n"
                        + "fixture.foreign.ignored.Absent#run()V override\n");
        args.addAll(List.of("--ignore-references", "fixture.foreign.ignored.Absent"));
        TestSupport.Result result = TestSupport.run(work, args);
        assertThat(result.exitCode()).as(result.stderr()).isZero();
        assertThat(Files.readString(work.resolve("gen/bridge-ignored-references.txt")))
                .isEqualTo("fixture.foreign.ignored.Absent 2\n");

        Path neighbour = TestSupport.workDir("main-ignored-class-neighbour");
        List<String> neighbourArgs = TestSupport.apiArgs(neighbour);
        TestSupport.write(
                neighbour.resolve("references.txt"),
                TestSupport.REFERENCES + "fixture.foreign.ignored.Absent\nfixture.foreign.ignored.Other#x()V\n");
        neighbourArgs.addAll(List.of("--ignore-references", "fixture.foreign.ignored.Absent"));
        TestSupport.Result failing = TestSupport.run(neighbour, neighbourArgs);
        assertThat(failing.exitCode()).isEqualTo(1);
        assertThat(failing.stderr()).contains("fixture.foreign.ignored.Other").doesNotContain("ignored.Absent");
    }

    @Test
    void ignoreReferencesOnAClassAlsoTakesItsInnerClasses() throws Exception {
        Path work = TestSupport.workDir("main-ignored-inner-class");
        List<String> args = TestSupport.apiArgs(work);
        TestSupport.write(
                work.resolve("references.txt"),
                TestSupport.REFERENCES
                        + "fixture.foreign.ignored.Absent$Inner\n"
                        + "fixture.foreign.ignored.Absent$Inner#run()V\n");
        args.addAll(List.of("--ignore-references", "fixture.foreign.ignored.Absent"));
        TestSupport.Result result = TestSupport.run(work, args);
        assertThat(result.exitCode()).as(result.stderr()).isZero();
        assertThat(Files.readString(work.resolve("gen/bridge-ignored-references.txt")))
                .as("the inner class is skipped by the glob of its outer class")
                .isEqualTo("fixture.foreign.ignored.Absent$Inner 2\n");
    }

    @Test
    void ignoreReferencesOnAClassAlsoTakesADoublyNestedInnerClass() throws Exception {
        Path work = TestSupport.workDir("main-ignored-nested-inner-class");
        List<String> args = TestSupport.apiArgs(work);
        TestSupport.write(
                work.resolve("references.txt"),
                TestSupport.REFERENCES
                        + "fixture.foreign.ignored.Absent$Inner$Innermost\n"
                        + "fixture.foreign.ignored.Absent$Inner$Innermost#run()V\n");
        args.addAll(List.of("--ignore-references", "fixture.foreign.ignored.Absent"));
        TestSupport.Result result = TestSupport.run(work, args);
        assertThat(result.exitCode()).as(result.stderr()).isZero();
        assertThat(Files.readString(work.resolve("gen/bridge-ignored-references.txt")))
                .as("a class nested two levels below the ignored class is skipped too")
                .isEqualTo("fixture.foreign.ignored.Absent$Inner$Innermost 2\n");
    }

    @Test
    void ignoreReferencesOnAClassDoesNotTakeASiblingWithTheSamePrefix() throws Exception {
        Path work = TestSupport.workDir("main-ignored-inner-class-prefix-collision");
        List<String> args = TestSupport.apiArgs(work);
        TestSupport.write(
                work.resolve("references.txt"),
                TestSupport.REFERENCES + "fixture.foreign.ignored.AbsentOther$Inner#run()V\n");
        args.addAll(List.of("--ignore-references", "fixture.foreign.ignored.Absent"));
        TestSupport.Result failing = TestSupport.run(work, args);
        assertThat(failing.exitCode()).isEqualTo(1);
        assertThat(failing.stderr())
                .as("AbsentOther$Inner is not an inner class of Absent: its own glob does not cover it")
                .contains("fixture.foreign.ignored.AbsentOther$Inner");
    }

    @Test
    void ignoreReferencesTakesOneMemberAndKeepsTheTypeAndItsOtherMembers() throws Exception {
        Path work = TestSupport.workDir("main-ignored-member");
        List<String> args = TestSupport.apiArgs(work);
        // one member the foreign jar lacks is skipped, the type TaskService stays referenced (and generated)
        TestSupport.write(
                work.resolve("references.txt"), TestSupport.REFERENCES + "fixture.foreign.api.TaskService#nope()V\n");
        args.addAll(List.of("--ignore-references", "fixture.foreign.api.TaskService#nope()V"));
        TestSupport.Result result = TestSupport.run(work, args);
        assertThat(result.exitCode()).as(result.stderr()).isZero();
        assertThat(Files.readString(work.resolve("gen/bridge-ignored-references.txt")))
                .isEqualTo("fixture.foreign.api.TaskService 1\n");
        assertThat(result.outDir().resolve("fixture/foreign/api/TaskService.java"))
                .exists();

        // another missing member of the same type still fails
        Path other = TestSupport.workDir("main-ignored-member-other");
        List<String> otherArgs = TestSupport.apiArgs(other);
        TestSupport.write(
                other.resolve("references.txt"),
                TestSupport.REFERENCES
                        + "fixture.foreign.api.TaskService#nope()V\nfixture.foreign.api.TaskService#nope2()V\n");
        otherArgs.addAll(List.of("--ignore-references", "fixture.foreign.api.TaskService#nope()V"));
        TestSupport.Result failing = TestSupport.run(other, otherArgs);
        assertThat(failing.exitCode()).isEqualTo(1);
        assertThat(failing.stderr()).contains("TaskService#nope2()V").doesNotContain("#nope()V");
    }

    @Test
    void skeletonOutReceivesTheSkeletonsAndKeepsEditedOnes() throws Exception {
        Path work = TestSupport.workDir("main-skeleton-out");
        List<String> args = TestSupport.apiArgs(work);
        Path skeletons = work.resolve("hand/src");
        args.addAll(List.of("--skeleton-out", skeletons.toString()));
        TestSupport.Result first = TestSupport.run(work, args);
        assertThat(first.exitCode()).as(first.stderr()).isZero();
        Path bpmnError = Path.of("fixture/foreign/api/BpmnError.java");
        Path taskService = Path.of("fixture/foreign/api/TaskService.java");
        // skeletons go to --skeleton-out only, generated files to --out only
        assertThat(skeletons.resolve(bpmnError)).exists();
        assertThat(Files.readString(skeletons.resolve(bpmnError)))
                .contains("// HAND-WRITTEN (skeleton generated by tools/bridge-generator)");
        assertThat(first.outDir().resolve(bpmnError)).doesNotExist();
        assertThat(first.outDir().resolve(taskService)).exists();
        assertThat(skeletons.resolve(taskService)).doesNotExist();

        // an edited (formatted) skeleton survives a second run
        TestSupport.write(skeletons.resolve(bpmnError), "// edited by hand\n");
        TestSupport.Result second = TestSupport.run(work, args);
        assertThat(second.exitCode()).as(second.stderr()).isZero();
        assertThat(Files.readString(skeletons.resolve(bpmnError))).isEqualTo("// edited by hand\n");
        assertThat(first.outDir().resolve(bpmnError)).doesNotExist();
    }

    @Test
    void usageErrorsNameTheOption() {
        Path work = TestSupport.workDir("main-usage");
        TestSupport.Result result = TestSupport.run(work, List.of("--foreign", "x.jar", "--bogus"));
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("--bogus");
    }
}
