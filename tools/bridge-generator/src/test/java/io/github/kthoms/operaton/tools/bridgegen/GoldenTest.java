/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The generator's whole output for the fixture jar pair, byte for byte. After an intended change, regenerate the
 * golden tree with {@code ./mvnw -f tools/bridge-generator/pom.xml test -Dtest=GoldenTest -Dgolden.update=true} and
 * review the diff.
 */
class GoldenTest {

    private static final Path GOLDEN = Path.of("src/test/resources/golden");

    @Test
    void fixtureJarPairMatchesGoldenTree() throws IOException {
        Path work = TestSupport.workDir("golden");
        TestSupport.Result result = TestSupport.run(work, TestSupport.apiArgs(work));
        assertThat(result.exitCode()).as(result.stderr()).isZero();
        Path actual = work.resolve("gen");

        // deterministic: a second run into another folder is identical
        Path work2 = TestSupport.workDir("golden-2");
        TestSupport.Result again = TestSupport.run(work2, TestSupport.apiArgs(work2));
        assertThat(again.exitCode()).as(again.stderr()).isZero();
        assertThat(files(work2.resolve("gen"))).isEqualTo(files(actual));
        for (String f : files(actual)) {
            byte[] bytes = Files.readAllBytes(actual.resolve(f));
            assertThat(bytes)
                    .as(f)
                    .isEqualTo(Files.readAllBytes(work2.resolve("gen").resolve(f)));
            assertThat(new String(bytes, java.nio.charset.StandardCharsets.UTF_8))
                    .as(f)
                    .doesNotContain("\r");
        }

        if (Boolean.getBoolean("golden.update")) {
            TestSupport.deleteRecursively(GOLDEN);
            for (String f : files(actual)) {
                Path target = GOLDEN.resolve(f);
                Files.createDirectories(target.getParent());
                Files.copy(actual.resolve(f), target);
            }
        }
        assertThat(files(actual)).isEqualTo(files(GOLDEN));
        for (String f : files(actual)) {
            assertThat(Files.readString(actual.resolve(f))).as(f).isEqualTo(Files.readString(GOLDEN.resolve(f)));
            assertThat(Files.readAllBytes(actual.resolve(f))).as(f).isEqualTo(Files.readAllBytes(GOLDEN.resolve(f)));
        }
    }

    private static List<String> files(Path root) {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                    .map(p -> root.relativize(p).toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
