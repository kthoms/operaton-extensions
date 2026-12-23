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
    void usageErrorsNameTheOption() {
        Path work = TestSupport.workDir("main-usage");
        TestSupport.Result result = TestSupport.run(work, List.of("--foreign", "x.jar", "--bogus"));
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("--bogus");
    }
}
