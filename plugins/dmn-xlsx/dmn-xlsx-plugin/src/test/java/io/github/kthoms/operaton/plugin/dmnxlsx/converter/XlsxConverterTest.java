/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.dmnxlsx.converter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.dmnxlsx.Workbooks;
import java.io.ByteArrayInputStream;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.model.dmn.BuiltinAggregator;
import org.operaton.bpm.model.dmn.Dmn;
import org.operaton.bpm.model.dmn.DmnModelInstance;
import org.operaton.bpm.model.dmn.HitPolicy;
import org.operaton.bpm.model.dmn.instance.Decision;
import org.operaton.bpm.model.dmn.instance.DecisionTable;
import org.operaton.bpm.model.dmn.instance.Input;
import org.operaton.bpm.model.dmn.instance.Output;
import org.operaton.bpm.model.dmn.instance.Rule;

class XlsxConverterTest {

    private static DmnModelInstance convert(byte[] xlsx, ConversionOptions options) {
        return new XlsxConverter(options).convert(new ByteArrayInputStream(xlsx));
    }

    private static DecisionTable table(DmnModelInstance model) {
        List<DecisionTable> tables =
                model.getModelElementsByType(DecisionTable.class).stream().toList();
        assertThat(tables).hasSize(1);
        return tables.get(0);
    }

    private static List<String> inputEntries(Rule rule) {
        return rule.getInputEntries().stream().map(e -> e.getTextContent()).collect(Collectors.toList());
    }

    private static List<String> outputEntries(Rule rule) {
        return rule.getOutputEntries().stream().map(e -> e.getTextContent()).collect(Collectors.toList());
    }

    // simple layout

    @Test
    void simpleLayoutUsesTheLastColumnAsOutput() {
        DmnModelInstance model = convert(Workbooks.discountTable(), ConversionOptions.defaults());
        DecisionTable table = table(model);

        assertThat(table.getInputs().stream().map(i -> i.getInputExpression().getTextContent()))
                .containsExactly("tier", "amount");
        assertThat(table.getOutputs().stream().map(Output::getName)).containsExactly("discount");
        assertThat(table.getHitPolicy()).isEqualTo(HitPolicy.UNIQUE);

        List<Rule> rules = List.copyOf(table.getRules());
        assertThat(rules).hasSize(6);
        assertThat(inputEntries(rules.get(0))).containsExactly("\"gold\"", ">=1000");
        assertThat(outputEntries(rules.get(0))).containsExactly("0.15");
        assertThat(inputEntries(rules.get(3))).containsExactly("\"silver\"", "<1000");
        assertThat(outputEntries(rules.get(3))).containsExactly("0.05");
        assertThat(outputEntries(rules.get(5))).containsExactly("0");
        assertThat(rules.get(0).getDescription()).isNull();
    }

    @Test
    void decisionIsNamedAfterTheSheetAndCarriesTheHistoryTimeToLive() {
        DmnModelInstance model = convert(Workbooks.discountTable(), ConversionOptions.defaults());
        Decision decision =
                model.getModelElementsByType(Decision.class).iterator().next();

        assertThat(decision.getId()).isEqualTo("discount");
        assertThat(decision.getName()).isEqualTo("discount");
        assertThat(decision.getOperatonHistoryTimeToLiveString()).isEqualTo("P180D");
    }

    @Test
    void decisionIdIsDerivedFromTheSheetNameOrGiven() {
        byte[] xlsx = Workbooks.sheet("Order discount 2026", new Object[] {"a", "b"}, new Object[] {"x", "y"});

        Decision derived = convert(xlsx, ConversionOptions.defaults())
                .getModelElementsByType(Decision.class)
                .iterator()
                .next();
        Decision given = convert(xlsx, ConversionOptions.defaults().withDecisionId("order-discount"))
                .getModelElementsByType(Decision.class)
                .iterator()
                .next();

        assertThat(derived.getId()).isEqualTo("Order_discount_2026");
        assertThat(derived.getName()).isEqualTo("Order discount 2026");
        assertThat(given.getId()).isEqualTo("order-discount");
    }

    @Test
    void emptyHistoryTimeToLiveIsNotWritten() {
        DmnModelInstance model =
                convert(Workbooks.discountTable(), ConversionOptions.defaults().withHistoryTimeToLive(""));

        assertThat(model.getModelElementsByType(Decision.class)
                        .iterator()
                        .next()
                        .getOperatonHistoryTimeToLiveString())
                .isNull();
    }

    @Test
    void writtenModelIsDmn13() {
        DmnModelInstance model = convert(Workbooks.discountTable(), ConversionOptions.defaults());
        String xml = Dmn.convertToString(model);

        assertThat(xml).contains("https://www.omg.org/spec/DMN/20191111/MODEL/");
        assertThat(Dmn.readModelFromStream(
                        new ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8))))
                .isNotNull();
    }

    @Test
    void cellValuesBecomeFeelEntries() {
        byte[] xlsx = Workbooks.sheet(
                "values",
                new Object[] {"text", "number", "flag", "when", "result"},
                new Object[] {"a \"quoted\" \\ text", 15, true, LocalDateTime.of(2026, 3, 1, 8, 30), "ok"},
                new Object[] {">=10", 2.5, false, "[1..5]", "=amount * 2"},
                new Object[] {"-", 1000000, null, "(1..5]", 0.25},
                new Object[] {null, "<0", true, "=\"x\"", null});

        List<Rule> rules =
                List.copyOf(table(convert(xlsx, ConversionOptions.defaults())).getRules());

        assertThat(inputEntries(rules.get(0)))
                .containsExactly(
                        "\"a \\\"quoted\\\" \\\\ text\"", "15", "true", "date and time(\"2026-03-01T08:30:00\")");
        assertThat(outputEntries(rules.get(0))).containsExactly("\"ok\"");
        assertThat(inputEntries(rules.get(1))).containsExactly(">=10", "2.5", "false", "[1..5]");
        assertThat(outputEntries(rules.get(1))).containsExactly("amount * 2");
        assertThat(inputEntries(rules.get(2))).containsExactly("-", "1000000", "-", "(1..5]");
        assertThat(outputEntries(rules.get(2))).containsExactly("0.25");
        assertThat(inputEntries(rules.get(3))).containsExactly("-", "<0", "true", "\"x\"");
        assertThat(outputEntries(rules.get(3))).containsExactly("");
    }

    @Test
    void formulaCellsUseTheirCachedResult() {
        byte[] xlsx = Workbooks.sheet(
                "formulas", new Object[] {"x", "y"}, new Object[] {"FORMULA:2*21", "FORMULA:\"a\"&\"b\""});

        Rule rule = table(convert(xlsx, ConversionOptions.defaults()))
                .getRules()
                .iterator()
                .next();

        assertThat(inputEntries(rule)).containsExactly("42");
        assertThat(outputEntries(rule)).containsExactly("\"ab\"");
    }

    @Test
    void rejectsAFormulaWithoutAStoredResult() {
        byte[] numeric =
                Workbooks.sheetWithoutCachedResults("f", new Object[] {"x", "y"}, new Object[] {"FORMULA:2*21", "a"});
        byte[] text = Workbooks.sheetWithoutCachedResults(
                "f", new Object[] {"x", "y"}, new Object[] {"a", "FORMULA:\"a\"&\"b\""});

        assertThatThrownBy(() -> convert(numeric, ConversionOptions.defaults()))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessage("sheet 'f', cell A2 holds the formula '2*21' without a stored result;"
                        + " save the workbook in Excel or enter the value");
        assertThatThrownBy(() -> convert(text, ConversionOptions.defaults()))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessage("sheet 'f', cell B2 holds the formula '\"a\"&\"b\"' without a stored result;"
                        + " save the workbook in Excel or enter the value");
    }

    @Test
    void rejectsATimeOnlyCell() {
        byte[] xlsx = Workbooks.sheetWithTimeCell("t", 0.3541666666666667);

        assertThatThrownBy(() -> convert(xlsx, ConversionOptions.defaults()))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessageContaining("sheet 't', cell A2 holds a time without a date")
                .hasMessageContaining("time-only cells are not supported");
    }

    @Test
    void simpleLayoutRejectsAValueOutsideTheHeaderColumns() {
        byte[] xlsx = Workbooks.sheet(
                "s", new Object[] {"a", "b"}, new Object[] {"x", "y"}, new Object[] {"x", "y", "stray"});

        assertThatThrownBy(() -> convert(xlsx, ConversionOptions.defaults()))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessage("sheet 's': cell C3 has no header in row 1");
    }

    @Test
    void advancedRejectsAMisspelledColumnMarker() {
        byte[] xlsx = Workbooks.sheet(
                "bad", new Object[] {null, "Inptu", "Output"}, new Object[] {}, new Object[] {}, new Object[] {
                    null, "a", "b"
                });

        assertThatThrownBy(() -> convert(xlsx, ConversionOptions.defaults().withLayout(Layout.ADVANCED)))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessage("sheet 'bad': cell B1 holds 'Inptu', row 1 marks a column with Input or Output");
    }

    @Test
    void advancedRejectsAnInputOrOutputMarkerInColumnA() {
        byte[] xlsx = Workbooks.sheet(
                "bad", new Object[] {"Input", "Output"}, new Object[] {}, new Object[] {}, new Object[] {"a", "b"});

        assertThatThrownBy(() -> convert(xlsx, ConversionOptions.defaults().withLayout(Layout.ADVANCED)))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessageContaining("column A holds the hit policy and the rule numbers")
                .hasMessageContaining("cell A1 cannot mark it Input");
    }

    @Test
    void advancedRejectsARuleValueInAnUnmarkedColumn() {
        byte[] xlsx = Workbooks.sheet(
                "bad",
                new Object[] {null, "Input", null, "Output"},
                new Object[] {},
                new Object[] {},
                new Object[] {null, "a", null, "b"},
                new Object[] {},
                new Object[] {1, "x", "gap", "y"});

        assertThatThrownBy(() -> convert(xlsx, ConversionOptions.defaults().withLayout(Layout.ADVANCED)))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessage("sheet 'bad': cell C6 is in a column that is not marked Input or Output in row 1"
                        + " and is not the annotation column");
    }

    @Test
    void emptyRowsAreSkippedAndRowIdsKeepTheExcelRowNumber() {
        byte[] xlsx = Workbooks.sheet(
                "gaps", new Object[] {"x", "y"}, new Object[] {"a", "b"}, null, null, new Object[] {"c", "d"});

        List<Rule> rules =
                List.copyOf(table(convert(xlsx, ConversionOptions.defaults())).getRules());

        assertThat(rules).extracting(Rule::getId).containsExactly("excelRow2", "excelRow5");
    }

    @Test
    void secondSheetCanBeSelectedByName() {
        byte[] xlsx = Workbooks.sheets(new String[] {"first", "second"}, new Object[][][] {
            {{"a", "b"}, {"1", "2"}}, {{"c", "d", "e"}, {"x", "y", "z"}}
        });

        DecisionTable first = table(convert(xlsx, ConversionOptions.defaults()));
        DecisionTable second = table(convert(xlsx, ConversionOptions.defaults().withSheet("second")));

        assertThat(first.getInputs()).hasSize(1);
        assertThat(second.getInputs()).hasSize(2);
    }

    // static layout

    @Test
    void staticLayoutPicksTheNamedColumnsInSheetOrder() {
        byte[] xlsx = Workbooks.sheet(
                "static", new Object[] {"in1", "ignored", "in2", "out1", "out2"}, new Object[] {"a", "zzz", 7, "r1", 1
                });

        DecisionTable table =
                table(convert(xlsx, ConversionOptions.defaults().withColumns(Set.of("C", "A"), Set.of("D", "E"))));

        assertThat(table.getInputs().stream().map(i -> i.getInputExpression().getTextContent()))
                .containsExactly("in1", "in2");
        assertThat(table.getOutputs().stream().map(Output::getName)).containsExactly("out1", "out2");
        Rule rule = table.getRules().iterator().next();
        assertThat(inputEntries(rule)).containsExactly("\"a\"", "7");
        assertThat(outputEntries(rule)).containsExactly("\"r1\"", "1");
    }

    @Test
    void staticLayoutRejectsAColumnWithoutHeader() {
        byte[] xlsx = Workbooks.sheet("static", new Object[] {"a", "b"}, new Object[] {1, 2});

        assertThatThrownBy(() -> convert(xlsx, ConversionOptions.defaults().withColumns(Set.of("A"), Set.of("D"))))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessageContaining("column D")
                .hasMessageContaining("no header in row 1");
    }

    // advanced layout

    private static byte[] advancedSheet(Object hitPolicy) {
        return Workbooks.sheet(
                "advanced",
                new Object[] {null, "Input", "Input", "Output", "Output"},
                new Object[] {null, "InputLabel1", "InputLabel2", "OutputLabel1", "OutputLabel2"},
                new Object[] {null, null, "javascript", null, null},
                new Object[] {null, "Exp1", "if (exp1 % 2 == 0) {1} else {2}", "Out1", "Out2"},
                new Object[] {hitPolicy, "string", "integer", "string", "string"},
                new Object[] {1, "Foo", 1, "Bar", "BarBar", "Comment1"},
                new Object[] {2, "FooFoo", ">1", "BarBar", "Bar", "Another Comment"});
    }

    @Test
    void advancedLayoutReadsLabelsLanguageTypesHitPolicyAndAnnotations() {
        DecisionTable table = table(
                convert(advancedSheet("FIRST"), ConversionOptions.defaults().withLayout(Layout.ADVANCED)));

        assertThat(table.getHitPolicy()).isEqualTo(HitPolicy.FIRST);
        List<Input> inputs = List.copyOf(table.getInputs());
        assertThat(inputs).hasSize(2);
        assertThat(inputs.get(0).getId()).isEqualTo("InputB");
        assertThat(inputs.get(0).getLabel()).isEqualTo("InputLabel1");
        assertThat(inputs.get(0).getInputExpression().getTypeRef()).isEqualTo("string");
        assertThat(inputs.get(0).getInputExpression().getExpressionLanguage()).isNull();
        assertThat(inputs.get(0).getInputExpression().getTextContent()).isEqualTo("Exp1");
        assertThat(inputs.get(1).getInputExpression().getExpressionLanguage()).isEqualTo("javascript");
        assertThat(inputs.get(1).getInputExpression().getTypeRef()).isEqualTo("integer");
        assertThat(inputs.get(1).getInputExpression().getTextContent()).isEqualTo("if (exp1 % 2 == 0) {1} else {2}");
        List<Output> outputs = List.copyOf(table.getOutputs());
        assertThat(outputs.stream().map(Output::getName)).containsExactly("Out1", "Out2");
        assertThat(outputs.get(0).getLabel()).isEqualTo("OutputLabel1");
        assertThat(outputs.get(1).getTypeRef()).isEqualTo("string");

        List<Rule> rules = List.copyOf(table.getRules());
        assertThat(rules).hasSize(2);
        assertThat(inputEntries(rules.get(0))).containsExactly("\"Foo\"", "1");
        assertThat(outputEntries(rules.get(0))).containsExactly("\"Bar\"", "\"BarBar\"");
        assertThat(rules.get(0).getDescription().getTextContent()).isEqualTo("Comment1");
        assertThat(inputEntries(rules.get(1))).containsExactly("\"FooFoo\"", ">1");
        assertThat(rules.get(1).getDescription().getTextContent()).isEqualTo("Another Comment");
    }

    @Test
    void advancedHitPolicyAcceptsAggregationsAndSpacedNames() {
        ConversionOptions advanced = ConversionOptions.defaults().withLayout(Layout.ADVANCED);

        DecisionTable collectSum = table(convert(advancedSheet("collect sum"), advanced));
        DecisionTable ruleOrder = table(convert(advancedSheet("Rule Order"), advanced));
        DecisionTable none = table(convert(advancedSheet(null), advanced));

        assertThat(collectSum.getHitPolicy()).isEqualTo(HitPolicy.COLLECT);
        assertThat(collectSum.getAggregation()).isEqualTo(BuiltinAggregator.SUM);
        assertThat(ruleOrder.getHitPolicy()).isEqualTo(HitPolicy.RULE_ORDER);
        assertThat(none.getHitPolicy()).isEqualTo(HitPolicy.UNIQUE);
    }

    @Test
    void advancedRejectsUnknownHitPolicy() {
        assertThatThrownBy(() -> convert(
                        advancedSheet("LAST"), ConversionOptions.defaults().withLayout(Layout.ADVANCED)))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessageContaining("A5")
                .hasMessageContaining("'LAST'")
                .hasMessageContaining("not a hit policy");
    }

    @Test
    void advancedRejectsSheetWithoutOutputMarker() {
        byte[] xlsx = Workbooks.sheet(
                "bad", new Object[] {null, "Input"}, new Object[] {}, new Object[] {}, new Object[] {null, "x"});

        assertThatThrownBy(() -> convert(xlsx, ConversionOptions.defaults().withLayout(Layout.ADVANCED)))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessageContaining("at least one column marked Output");
    }

    @Test
    void advancedRejectsMarkedColumnWithoutExpression() {
        byte[] xlsx = Workbooks.sheet(
                "bad", new Object[] {null, "Input", "Output"}, new Object[] {}, new Object[] {}, new Object[] {null, "x"
                });

        assertThatThrownBy(() -> convert(xlsx, ConversionOptions.defaults().withLayout(Layout.ADVANCED)))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessageContaining("column C is marked Output but row 4 has no output name");
    }

    // failures

    @Test
    void rejectsBytesThatAreNotAnXlsx() {
        assertThatThrownBy(() -> convert(new byte[] {1, 2, 3, 4}, ConversionOptions.defaults()))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessageContaining("cannot read the workbook as .xlsx");
    }

    @Test
    void rejectsAnEmptySheet() {
        assertThatThrownBy(() -> convert(Workbooks.sheet("empty"), ConversionOptions.defaults()))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessage("sheet 'empty' is empty");
    }

    @Test
    void rejectsAMissingSheetAndListsTheExistingOnes() {
        assertThatThrownBy(() -> convert(
                        Workbooks.discountTable(), ConversionOptions.defaults().withSheet("nope")))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessage("the workbook has no worksheet 'nope', it has [discount]");
    }

    @Test
    void rejectsAHeaderWithASingleColumn() {
        assertThatThrownBy(() -> convert(Workbooks.sheet("one", new Object[] {"only"}), ConversionOptions.defaults()))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessageContaining("at least one input and one output column");
    }

    @Test
    void rejectsAFormulaErrorWithItsCoordinate() {
        byte[] xlsx = Workbooks.sheet("err", new Object[] {"x", "y"}, new Object[] {"FORMULA:1/0", "a"});

        assertThatThrownBy(() -> convert(xlsx, ConversionOptions.defaults()))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessageContaining("cell A2 holds the error #DIV/0!");
    }

    @Test
    void rejectsAnEqualsSignWithoutExpression() {
        byte[] xlsx = Workbooks.sheet("eq", new Object[] {"x", "y"}, new Object[] {"=", "a"});

        assertThatThrownBy(() -> convert(xlsx, ConversionOptions.defaults()))
                .isInstanceOf(XlsxConversionException.class)
                .hasMessage("cell A2 holds '=' without a FEEL expression");
    }

    // options

    @Test
    void optionsRejectInconsistentSettings() {
        assertThatThrownBy(() -> new ConversionOptions(Layout.SIMPLE, Set.of("A"), Set.of(), "", null, null))
                .hasMessageContaining("only allowed with layout STATIC");
        assertThatThrownBy(() -> ConversionOptions.defaults().withColumns(Set.of("A"), Set.of()))
                .hasMessageContaining("at least one output column");
        assertThatThrownBy(() -> ConversionOptions.defaults().withColumns(Set.of("A"), Set.of("A")))
                .hasMessageContaining("cannot be input and output");
        assertThatThrownBy(() -> ConversionOptions.defaults().withColumns(Set.of("1"), Set.of("B")))
                .hasMessageContaining("not a column letter");
        assertThatThrownBy(() -> ConversionOptions.defaults().withDecisionId("1 bad"))
                .hasMessageContaining("not a valid id");
        assertThatThrownBy(() -> ConversionOptions.defaults().withSheet(" ")).hasMessageContaining("must not be blank");
    }

    @Test
    void lowerCaseColumnLettersAreAccepted() {
        ConversionOptions options = ConversionOptions.defaults().withColumns(Set.of("a"), Set.of("b"));

        assertThat(options.inputColumns()).containsExactly("A");
        assertThat(options.outputColumns()).containsExactly("B");
    }
}
