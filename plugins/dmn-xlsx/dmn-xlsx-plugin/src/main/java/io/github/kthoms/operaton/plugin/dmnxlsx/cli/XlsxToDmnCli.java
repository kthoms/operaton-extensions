/*
 * Modifications Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported from https://github.com/camunda-community-hub/camunda-dmn-xlsx (Apache-2.0)
 */

package io.github.kthoms.operaton.plugin.dmnxlsx.cli;

import io.github.kthoms.operaton.plugin.dmnxlsx.converter.ConversionOptions;
import io.github.kthoms.operaton.plugin.dmnxlsx.converter.Layout;
import io.github.kthoms.operaton.plugin.dmnxlsx.converter.XlsxConverter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import org.operaton.bpm.model.dmn.Dmn;
import org.operaton.bpm.model.dmn.DmnModelInstance;

/**
 * Converts a workbook to a {@code .dmn} file outside an engine.
 *
 * <pre>
 * java -cp ... io.github.kthoms.operaton.plugin.dmnxlsx.cli.XlsxToDmnCli [options] in.xlsx out.dmn
 *   --layout simple|advanced   default simple
 *   --inputs A,B --outputs C   fixed columns (layout static; not combinable with another --layout)
 *   --sheet NAME               worksheet, default the first
 *   --decision-id ID           decision id, default derived from the sheet name
 *   --history-time-to-live P   default P180D, empty for none
 * </pre>
 *
 * The exit status is 0 on success and 1 on any error; the error goes to standard error.
 */
public final class XlsxToDmnCli {

    private XlsxToDmnCli() {}

    public static void main(String[] args) {
        System.exit(run(args, System.err));
    }

    /** Runs the conversion; returns the exit status. */
    public static int run(String[] args, PrintStream err) {
        try {
            convert(args);
            return 0;
        } catch (RuntimeException | IOException e) {
            err.println("dmn-xlsx: " + e.getMessage());
            return 1;
        }
    }

    private static void convert(String[] args) throws IOException {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "usage: [--layout simple|advanced] [--inputs A,B --outputs C] [--sheet NAME] [--decision-id ID]"
                            + " [--history-time-to-live P180D] in.xlsx out.dmn");
        }
        Path in = Path.of(args[args.length - 2]);
        Path out = Path.of(args[args.length - 1]);
        ConversionOptions options = ConversionOptions.defaults();
        Layout explicitLayout = null;
        Set<String> inputs = null;
        Set<String> outputs = null;
        for (int i = 0; i < args.length - 2; i += 2) {
            if (i + 1 >= args.length - 2) {
                throw new IllegalArgumentException("option " + args[i] + " needs a value");
            }
            String value = args[i + 1];
            switch (args[i]) {
                case "--layout" -> explicitLayout = layout(value);
                case "--inputs" -> inputs = columns(value);
                case "--outputs" -> outputs = columns(value);
                case "--sheet" -> options = options.withSheet(value);
                case "--decision-id" -> options = options.withDecisionId(value);
                case "--history-time-to-live" -> options = options.withHistoryTimeToLive(value);
                default -> throw new IllegalArgumentException("unknown option " + args[i]);
            }
        }
        if (inputs != null || outputs != null) {
            if (explicitLayout != null && explicitLayout != Layout.STATIC) {
                throw new IllegalArgumentException("--inputs/--outputs require layout static, not --layout "
                        + explicitLayout.name().toLowerCase(Locale.ROOT));
            }
            options = options.withColumns(inputs == null ? Set.of() : inputs, outputs == null ? Set.of() : outputs);
        } else if (explicitLayout != null) {
            options = options.withLayout(explicitLayout);
        }
        DmnModelInstance model;
        try (InputStream stream = Files.newInputStream(in)) {
            model = new XlsxConverter(options).convert(stream);
        }
        try (OutputStream stream = Files.newOutputStream(out)) {
            Dmn.writeModelToStream(stream, model);
        }
    }

    private static Layout layout(String value) {
        try {
            return Layout.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("--layout must be simple or advanced, not '" + value + "'", e);
        }
    }

    private static Set<String> columns(String value) {
        return new LinkedHashSet<>(Arrays.asList(value.split(",")));
    }
}
