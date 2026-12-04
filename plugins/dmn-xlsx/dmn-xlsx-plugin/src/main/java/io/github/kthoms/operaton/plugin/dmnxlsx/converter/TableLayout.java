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

package io.github.kthoms.operaton.plugin.dmnxlsx.converter;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.operaton.bpm.model.dmn.BuiltinAggregator;
import org.operaton.bpm.model.dmn.HitPolicy;

/**
 * Where the inputs, outputs, hit policy, rules and annotations of a decision table are in the
 * sheet. Detection follows the strategies of camunda-dmn-xlsx (simple, static, advanced).
 */
final class TableLayout {

    /** A header of an input or output column; {@code null} fields are not set on the DMN element. */
    record Column(int index, String letter, String label, String expressionLanguage, String text, String typeRef) {}

    final List<Column> inputs = new ArrayList<>();
    final List<Column> outputs = new ArrayList<>();
    HitPolicy hitPolicy;
    BuiltinAggregator aggregation;
    /** Column index of the rule annotation, or -1. */
    int annotationColumn = -1;
    /** Rule rows in sheet order. */
    List<Grid.Line> ruleRows = List.of();

    static TableLayout detect(Grid grid, ConversionOptions options, String sheetName) {
        if (grid.lines().isEmpty()) {
            throw new XlsxConversionException("sheet '" + sheetName + "' is empty");
        }
        return switch (options.layout()) {
            case SIMPLE -> simple(grid, sheetName);
            case STATIC -> fixed(grid, options, sheetName);
            case ADVANCED -> advanced(grid, sheetName);
        };
    }

    private static TableLayout simple(Grid grid, String sheetName) {
        Grid.Line header = grid.lines().get(0);
        if (header.values().size() < 2) {
            throw new XlsxConversionException("sheet '" + sheetName + "': the header row " + header.row()
                    + " needs at least one input and one output column, found "
                    + header.values().size());
        }
        TableLayout layout = new TableLayout();
        List<Grid.Value> cells = header.values();
        for (Grid.Value cell : cells.subList(0, cells.size() - 1)) {
            layout.inputs.add(plainHeader(cell));
        }
        layout.outputs.add(plainHeader(cells.get(cells.size() - 1)));
        layout.ruleRows = grid.lines().subList(1, grid.lines().size());
        Set<Integer> headerColumns = new LinkedHashSet<>();
        for (Grid.Value cell : cells) {
            headerColumns.add(cell.columnIndex());
        }
        for (Grid.Line line : layout.ruleRows) {
            for (Grid.Value value : line.values()) {
                if (!headerColumns.contains(value.columnIndex())) {
                    throw new XlsxConversionException("sheet '" + sheetName + "': cell " + value.coordinate()
                            + " has no header in row " + header.row());
                }
            }
        }
        return layout;
    }

    private static TableLayout fixed(Grid grid, ConversionOptions options, String sheetName) {
        Grid.Line header = grid.lines().get(0);
        TableLayout layout = new TableLayout();
        Set<String> seen = new LinkedHashSet<>();
        for (Grid.Value cell : header.values()) {
            if (options.inputColumns().contains(cell.column())) {
                layout.inputs.add(plainHeader(cell));
                seen.add(cell.column());
            } else if (options.outputColumns().contains(cell.column())) {
                layout.outputs.add(plainHeader(cell));
                seen.add(cell.column());
            }
        }
        for (String column : concat(options.inputColumns(), options.outputColumns())) {
            if (!seen.contains(column)) {
                throw new XlsxConversionException("sheet '" + sheetName + "': column " + column
                        + " is configured as input or output but has no header in row " + header.row());
            }
        }
        layout.ruleRows = grid.lines().subList(1, grid.lines().size());
        return layout;
    }

    private static TableLayout advanced(Grid grid, String sheetName) {
        int first = grid.lines().get(0).row();
        Grid.Line markers = grid.lines().get(0);
        Grid.Line labels = lineAt(grid, first + 1);
        Grid.Line languages = lineAt(grid, first + 2);
        Grid.Line expressions = lineAt(grid, first + 3);
        Grid.Line types = lineAt(grid, first + 4);
        TableLayout layout = new TableLayout();
        int lastIo = -1;
        for (Grid.Value marker : markers.values()) {
            boolean input = "input".equalsIgnoreCase(marker.text());
            boolean output = "output".equalsIgnoreCase(marker.text());
            if (!input && !output) {
                if (marker.columnIndex() > 0) {
                    throw new XlsxConversionException("sheet '" + sheetName + "': cell " + marker.coordinate()
                            + " holds '" + marker.text() + "', row " + first
                            + " marks a column with Input or Output");
                }
                continue;
            }
            if (marker.columnIndex() == 0) {
                throw new XlsxConversionException("sheet '" + sheetName + "': column A holds the hit policy and the"
                        + " rule numbers, cell " + marker.coordinate() + " cannot mark it " + marker.text());
            }
            Grid.Value expression = expressions.at(marker.columnIndex());
            if (expression == null) {
                throw new XlsxConversionException("sheet '" + sheetName + "': column " + marker.column() + " is marked "
                        + marker.text() + " but row " + (first + 3) + " has no "
                        + (input ? "input expression" : "output name"));
            }
            Column column = new Column(
                    marker.columnIndex(),
                    marker.column(),
                    textAt(labels, marker),
                    textAt(languages, marker),
                    expression.text(),
                    textAt(types, marker));
            (input ? layout.inputs : layout.outputs).add(column);
            lastIo = Math.max(lastIo, marker.columnIndex());
        }
        if (layout.outputs.isEmpty()) {
            throw new XlsxConversionException("sheet '" + sheetName
                    + "': a decision table needs at least one column marked Output in row " + first);
        }
        layout.annotationColumn = firstColumnAfter(grid, first + 5, lastIo);
        Grid.Value hitPolicyCell = types.at(0);
        if (hitPolicyCell != null) {
            layout.parseHitPolicy(hitPolicyCell, sheetName);
        }
        List<Grid.Line> rules = new ArrayList<>();
        for (Grid.Line line : grid.lines()) {
            if (line.row() >= first + 5) {
                rules.add(line);
            }
        }
        layout.ruleRows = rules;
        Set<Integer> known = new LinkedHashSet<>();
        known.add(0);
        for (Column column : concat(layout.inputs, layout.outputs)) {
            known.add(column.index());
        }
        known.add(layout.annotationColumn);
        for (Grid.Line line : rules) {
            for (Grid.Value value : line.values()) {
                if (!known.contains(value.columnIndex())) {
                    throw new XlsxConversionException("sheet '" + sheetName + "': cell " + value.coordinate()
                            + " is in a column that is not marked Input or Output in row " + first
                            + " and is not the annotation column");
                }
            }
        }
        return layout;
    }

    private static List<Column> concat(List<Column> a, List<Column> b) {
        List<Column> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }

    private void parseHitPolicy(Grid.Value cell, String sheetName) {
        String text = cell.text().toUpperCase(Locale.ROOT).replace('-', ' ').trim();
        String[] words = text.split("\\s+");
        try {
            hitPolicy = HitPolicy.valueOf(words[0]);
            if (words.length == 2 && hitPolicy == HitPolicy.COLLECT) {
                aggregation = BuiltinAggregator.valueOf(words[1]);
            } else if (words.length > 1) {
                throw new IllegalArgumentException(text);
            }
        } catch (IllegalArgumentException e) {
            if (words.length == 2 && "RULE".equals(words[0]) && "ORDER".equals(words[1])) {
                hitPolicy = HitPolicy.RULE_ORDER;
                return;
            }
            if (words.length == 2 && "OUTPUT".equals(words[0]) && "ORDER".equals(words[1])) {
                hitPolicy = HitPolicy.OUTPUT_ORDER;
                return;
            }
            throw new XlsxConversionException(
                    "sheet '" + sheetName + "': cell " + cell.coordinate()
                            + " holds '" + cell.text() + "', which is not a hit policy (UNIQUE, FIRST, PRIORITY, ANY, "
                            + "COLLECT [SUM|MIN|MAX|COUNT], RULE ORDER, OUTPUT ORDER)",
                    e);
        }
    }

    private static int firstColumnAfter(Grid grid, int fromRow, int column) {
        int result = Integer.MAX_VALUE;
        for (Grid.Line line : grid.lines()) {
            if (line.row() < fromRow) {
                continue;
            }
            for (Grid.Value value : line.values()) {
                if (value.columnIndex() > column) {
                    result = Math.min(result, value.columnIndex());
                }
            }
        }
        return result == Integer.MAX_VALUE ? -1 : result;
    }

    private static Grid.Line lineAt(Grid grid, int row) {
        for (Grid.Line line : grid.lines()) {
            if (line.row() == row) {
                return line;
            }
        }
        return new Grid.Line(row, List.of());
    }

    private static String textAt(Grid.Line line, Grid.Value marker) {
        Grid.Value value = line.at(marker.columnIndex());
        return value == null ? null : value.text();
    }

    private static Column plainHeader(Grid.Value cell) {
        return new Column(cell.columnIndex(), cell.column(), null, null, cell.text(), null);
    }

    private static Set<String> concat(Set<String> a, Set<String> b) {
        Set<String> all = new LinkedHashSet<>(a);
        all.addAll(b);
        return all;
    }
}
