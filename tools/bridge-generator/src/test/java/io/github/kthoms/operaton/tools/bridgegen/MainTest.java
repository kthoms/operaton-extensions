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
                .contains("fixture.foreign.bad.overload.Clash#handle(fixture.foreign.bad.overload.OperatonThing)");
        assertThat(Files.exists(work.resolve("gen"))).isFalse();
    }

    @Test
    void usageErrorsNameTheOption() {
        Path work = TestSupport.workDir("main-usage");
        TestSupport.Result result = TestSupport.run(work, List.of("--foreign", "x.jar", "--bogus"));
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.stderr()).contains("--bogus");
    }
}
