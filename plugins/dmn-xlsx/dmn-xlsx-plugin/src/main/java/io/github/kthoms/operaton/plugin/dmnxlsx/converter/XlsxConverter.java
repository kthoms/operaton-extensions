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

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.operaton.bpm.model.dmn.Dmn;
import org.operaton.bpm.model.dmn.DmnModelInstance;
import org.operaton.bpm.model.dmn.instance.Decision;
import org.operaton.bpm.model.dmn.instance.DecisionTable;
import org.operaton.bpm.model.dmn.instance.Definitions;
import org.operaton.bpm.model.dmn.instance.Description;
import org.operaton.bpm.model.dmn.instance.DmnElement;
import org.operaton.bpm.model.dmn.instance.Input;
import org.operaton.bpm.model.dmn.instance.InputEntry;
import org.operaton.bpm.model.dmn.instance.InputExpression;
import org.operaton.bpm.model.dmn.instance.Output;
import org.operaton.bpm.model.dmn.instance.OutputEntry;
import org.operaton.bpm.model.dmn.instance.Rule;
import org.operaton.bpm.model.dmn.instance.Text;

/**
 * Converts one worksheet of an {@code .xlsx} workbook into a DMN decision table. Instances are
 * immutable and thread-safe; every call reads its own workbook.
 *
 * <pre>{@code
 * DmnModelInstance dmn = new XlsxConverter().convert(inputStream);
 * Dmn.writeModelToStream(outputStream, dmn);
 * }</pre>
 */
public class XlsxConverter {

    private final ConversionOptions options;

    public XlsxConverter() {
        this(ConversionOptions.defaults());
    }

    public XlsxConverter(ConversionOptions options) {
        if (options == null) {
            throw new IllegalArgumentException("options must not be null");
        }
        this.options = options;
    }

    /** The decision table of the configured worksheet; the stream is read but not closed. */
    public DmnModelInstance convert(InputStream xlsx) {
        try (Workbook workbook = new XSSFWorkbook(xlsx)) {
            Sheet sheet = selectSheet(workbook);
            TableLayout layout = TableLayout.detect(Grid.read(sheet), options, sheet.getSheetName());
            return new Builder(sheet.getSheetName(), layout).build();
        } catch (IOException | RuntimeException e) {
            if (e instanceof XlsxConversionException conversion) {
                throw conversion;
            }
            throw new XlsxConversionException("cannot read the workbook as .xlsx: " + e.getMessage(), e);
        }
    }

    private Sheet selectSheet(Workbook workbook) {
        if (workbook.getNumberOfSheets() == 0) {
            throw new XlsxConversionException("the workbook has no worksheet");
        }
        if (options.sheet() == null) {
            return workbook.getSheetAt(0);
        }
        Sheet sheet = workbook.getSheet(options.sheet());
        if (sheet == null) {
            List<String> names = new ArrayList<>();
            workbook.forEach(s -> names.add(s.getSheetName()));
            throw new XlsxConversionException(
                    "the workbook has no worksheet '" + options.sheet() + "', it has " + names);
        }
        return sheet;
    }

    private final class Builder {
        private final String sheetName;
        private final TableLayout layout;
        private final DmnModelInstance model = Dmn.createEmptyModel();

        Builder(String sheetName, TableLayout layout) {
            this.sheetName = sheetName;
            this.layout = layout;
        }

        DmnModelInstance build() {
            Definitions definitions = element(Definitions.class, "definitions");
            definitions.setName("definitions");
            definitions.setNamespace("http://operaton.org/schema/1.0/dmn");
            model.setDefinitions(definitions);

            Decision decision = element(Decision.class, decisionId());
            decision.setName(sheetName);
            if (!options.historyTimeToLive().isBlank()) {
                decision.setOperatonHistoryTimeToLiveString(options.historyTimeToLive());
            }
            definitions.addChildElement(decision);

            DecisionTable table = element(DecisionTable.class, "decisionTable");
            decision.addChildElement(table);
            if (layout.hitPolicy != null) {
                table.setHitPolicy(layout.hitPolicy);
            }
            if (layout.aggregation != null) {
                table.setAggregation(layout.aggregation);
            }

            List<Input> inputs = new ArrayList<>();
            for (TableLayout.Column column : layout.inputs) {
                Input input = element(Input.class, "Input" + column.letter());
                InputExpression expression = element(InputExpression.class, "InputExpression" + column.letter());
                expression.setText(text(column.text()));
                if (column.typeRef() != null) {
                    expression.setTypeRef(column.typeRef());
                }
                if (column.expressionLanguage() != null) {
                    expression.setExpressionLanguage(column.expressionLanguage());
                }
                input.setInputExpression(expression);
                if (column.label() != null) {
                    input.setLabel(column.label());
                }
                table.addChildElement(input);
                inputs.add(input);
            }
            List<Output> outputs = new ArrayList<>();
            for (TableLayout.Column column : layout.outputs) {
                Output output = element(Output.class, "Output" + column.letter());
                output.setName(column.text());
                if (column.label() != null) {
                    output.setLabel(column.label());
                }
                if (column.typeRef() != null) {
                    output.setTypeRef(column.typeRef());
                }
                table.addChildElement(output);
                outputs.add(output);
            }
            for (Grid.Line line : layout.ruleRows) {
                table.addChildElement(rule(line));
            }
            return model;
        }

        private Rule rule(Grid.Line line) {
            Rule rule = element(Rule.class, "excelRow" + line.row());
            for (TableLayout.Column column : layout.inputs) {
                InputEntry entry = element(InputEntry.class, column.letter() + line.row());
                entry.setText(text(FeelEntries.input(line.at(column.index()))));
                rule.addChildElement(entry);
            }
            for (TableLayout.Column column : layout.outputs) {
                OutputEntry entry = element(OutputEntry.class, column.letter() + line.row());
                entry.setText(text(FeelEntries.output(line.at(column.index()))));
                rule.addChildElement(entry);
            }
            if (layout.annotationColumn >= 0) {
                Grid.Value annotation = line.at(layout.annotationColumn);
                if (annotation != null) {
                    Description description = model.newInstance(Description.class);
                    description.setTextContent(annotation.text());
                    rule.setDescription(description);
                }
            }
            return rule;
        }

        private String decisionId() {
            if (options.decisionId() != null) {
                return options.decisionId();
            }
            String id = sheetName.strip().replaceAll("[^A-Za-z0-9_.-]", "_");
            if (id.isEmpty() || !Character.isLetter(id.charAt(0)) && id.charAt(0) != '_') {
                id = "_" + id;
            }
            return id;
        }

        private <E extends DmnElement> E element(Class<E> type, String id) {
            E element = model.newInstance(type);
            element.setId(id);
            return element;
        }

        private Text text(String content) {
            Text text = model.newInstance(Text.class);
            text.setTextContent(content);
            return text;
        }
    }
}
