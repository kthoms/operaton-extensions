/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.dmnxlsx.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.dmnxlsx.Workbooks;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.model.dmn.Dmn;
import org.operaton.bpm.model.dmn.DmnModelInstance;
import org.operaton.bpm.model.dmn.instance.DecisionTable;

class XlsxToDmnCliTest {

    @TempDir
    Path dir;

    private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    private final PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

    private String errors() {
        return errBytes.toString(StandardCharsets.UTF_8);
    }

    @Test
    void convertsAWorkbookToADmnFile() throws IOException {
        Path in = dir.resolve("discount.xlsx");
        Path out = dir.resolve("discount.dmn");
        Files.write(in, Workbooks.discountTable());

        int status = XlsxToDmnCli.run(new String[] {in.toString(), out.toString()}, err);

        assertThat(status).isZero();
        assertThat(errors()).isEmpty();
        DmnModelInstance model = Dmn.readModelFromFile(out.toFile());
        DecisionTable table =
                model.getModelElementsByType(DecisionTable.class).iterator().next();
        assertThat(table.getRules()).hasSize(6);
    }

    @Test
    void appliesOptions() throws IOException {
        Path in = dir.resolve("w.xlsx");
        Path out = dir.resolve("w.dmn");
        Files.write(in, Workbooks.sheet("s", new Object[] {"a", "skip", "b"}, new Object[] {"x", "y", "z"}));

        int status = XlsxToDmnCli.run(
                new String[] {
                    "--inputs", "A", "--outputs", "C", "--history-time-to-live", "", in.toString(), out.toString()
                },
                err);

        assertThat(status).isZero();
        DecisionTable table = Dmn.readModelFromFile(out.toFile())
                .getModelElementsByType(DecisionTable.class)
                .iterator()
                .next();
        assertThat(table.getInputs()).hasSize(1);
        assertThat(table.getOutputs()).hasSize(1);
    }

    @Test
    void anExplicitNonStaticLayoutWithColumnsIsRejected() throws IOException {
        Path in = dir.resolve("w.xlsx");
        Files.write(in, Workbooks.sheet("s", new Object[] {"a", "b"}, new Object[] {"x", "y"}));

        int status = XlsxToDmnCli.run(
                new String[] {
                    "--layout",
                    "advanced",
                    "--inputs",
                    "A",
                    "--outputs",
                    "B",
                    in.toString(),
                    dir.resolve("o.dmn").toString()
                },
                err);

        assertThat(status).isEqualTo(1);
        assertThat(errors()).contains("dmn-xlsx: --inputs/--outputs require layout static, not --layout advanced");
        assertThat(dir.resolve("o.dmn")).doesNotExist();
    }

    @Test
    void anExplicitStaticLayoutWithColumnsConverts() throws IOException {
        Path in = dir.resolve("w.xlsx");
        Path out = dir.resolve("w.dmn");
        Files.write(in, Workbooks.sheet("s", new Object[] {"a", "b"}, new Object[] {"x", "y"}));

        int status = XlsxToDmnCli.run(
                new String[] {"--layout", "static", "--inputs", "A", "--outputs", "B", in.toString(), out.toString()},
                err);

        assertThat(status).isZero();
        assertThat(errors()).isEmpty();
    }

    @Test
    void reportsErrorsOnStandardErrorWithStatusOne() throws IOException {
        Path in = dir.resolve("bad.xlsx");
        Files.writeString(in, "not excel");

        int status = XlsxToDmnCli.run(
                new String[] {in.toString(), dir.resolve("o.dmn").toString()}, err);

        assertThat(status).isEqualTo(1);
        assertThat(errors()).contains("dmn-xlsx: cannot read the workbook as .xlsx");
        assertThat(dir.resolve("o.dmn")).doesNotExist();
    }

    @Test
    void reportsUsageAndUnknownOptions() {
        assertThat(XlsxToDmnCli.run(new String[] {"only.xlsx"}, err)).isEqualTo(1);
        assertThat(errors()).contains("usage:");

        assertThat(XlsxToDmnCli.run(new String[] {"--bogus", "1", "a.xlsx", "b.dmn"}, err))
                .isEqualTo(1);
        assertThat(errors()).contains("unknown option --bogus");
    }
}
