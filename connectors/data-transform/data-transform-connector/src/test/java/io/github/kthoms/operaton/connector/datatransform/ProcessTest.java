/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform;

import static io.github.kthoms.operaton.connector.datatransform.Fixtures.text;
import static io.github.kthoms.operaton.connector.datatransform.Models.asyncConnector;
import static io.github.kthoms.operaton.connector.datatransform.Models.connector;
import static io.github.kthoms.operaton.connector.datatransform.Models.delegate;
import static io.github.kthoms.operaton.connector.datatransform.Models.inputs;
import static io.github.kthoms.operaton.connector.datatransform.Models.literal;
import static io.github.kthoms.operaton.connector.datatransform.Models.map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.connect.ConnectorRequestException;

/** The operations used from BPMN on a real embedded engine: connector and delegate, resources, failures. */
class ProcessTest {

    static final DataTransformConnectorPlugin PLUGIN = new DataTransformConnectorPlugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static Locale previous;

    /** The XML processors localise their messages; the tests read them in English. */
    @BeforeAll
    static void english() {
        previous = Locale.getDefault();
        Locale.setDefault(Locale.ENGLISH);
    }

    @AfterAll
    static void restoreLocale() {
        Locale.setDefault(previous);
    }

    private static Map<String, String> outputs(String... namesAndExpressions) {
        return inputs(namesAndExpressions);
    }

    /** Deploys the model together with the named test resources, which are then found by name. */
    private Deployment deploy(String key, String model, String... resources) {
        var builder = engine.getRepositoryService().createDeployment().addString(key + ".bpmn", model);
        for (String resource : resources) {
            builder.addString(resource, text(resource));
        }
        Deployment deployment = builder.deploy();
        engine.manageDeployment(deployment);
        return deployment;
    }

    private Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    private static Map<String, Object> expectedOrder() {
        Map<String, Object> item1 = new LinkedHashMap<>();
        item1.put("sku", "A-1");
        item1.put("quantity", 2);
        item1.put("amount", 19);
        Map<String, Object> item2 = new LinkedHashMap<>();
        item2.put("sku", "B-7");
        item2.put("quantity", 1);
        item2.put("amount", 24.5);
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("id", "V-1001");
        order.put("buyer", "Ada Lovelace");
        order.put("items", List.of(item1, item2));
        order.put("total", 43.5);
        order.put("currency", "EUR");
        return order;
    }

    @Test
    void connectorMapsAVendorOrderWithAJsonataResourceOfTheDeployment() {
        deploy(
                "map-order",
                connector(
                        "map-order",
                        inputs(
                                "operation", "JSONATA",
                                "inputVariable", "vendorOrder",
                                "expressionResource", "mappings/order.jsonata"),
                        outputs("order", "${result}", "found", "${found}", "size", "${size}")),
                "mappings/order.jsonata");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "map-order", Variables.putValue("vendorOrder", text("fixtures/vendor-order.json")));

        assertThat(variable(instance, "order")).isEqualTo(expectedOrder());
        assertThat(variable(instance, "found")).isEqualTo(true);
        assertThat(variable(instance, "size")).isEqualTo(158L);
    }

    @Test
    void delegateMapsWithAnInlineExpressionAndPrefixedOutputs() {
        deploy(
                "inline-delegate",
                delegate(
                        "inline-delegate",
                        inputs(
                                "operation", "JSONATA",
                                "inputVariable", "payload",
                                "expression", literal("{'n': $count(items), 'sum': $sum(items.price)}"),
                                "resultFormat", "JSON"),
                        outputs("json", "${dataTransformResult}", "found", "${dataTransformFound}")));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "inline-delegate",
                        Variables.putValue(
                                "payload", Map.of("items", List.of(Map.of("price", 2), Map.of("price", 3.5)))));

        assertThat(variable(instance, "json")).isEqualTo("{\"n\":2,\"sum\":5.5}");
        assertThat(variable(instance, "found")).isEqualTo(true);
    }

    @Test
    void connectorAppliesAnXsltStylesheetOfTheDeploymentToAFileVariableWithABinding() {
        deploy(
                "summarize",
                connector(
                        "summarize",
                        inputs(
                                "operation", "XSLT",
                                "inputVariable", "orderXml",
                                "expressionResource", "mappings/order-summary.xsl",
                                "bindings", map("currency", "USD")),
                        outputs("summary", "${result}")),
                "mappings/order-summary.xsl");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "summarize",
                        Variables.putValueTyped(
                                "orderXml",
                                Variables.fileValue("order.xml")
                                        .file(Fixtures.bytes("fixtures/order.xml"))
                                        .create()));

        assertThat(variable(instance, "summary"))
                .isEqualTo("<summary id=\"O-7\" currency=\"USD\" lines=\"2\">"
                        + "<item sku=\"A-1\">19</item><item sku=\"B-7\">24.5</item></summary>");
    }

    @Test
    void delegateEvaluatesXPathWithNamespacesAndAListResult() {
        deploy(
                "skus",
                delegate(
                        "skus",
                        inputs(
                                "operation", "XPATH",
                                "inputVariable", "orderXml",
                                "expression", "//o:line/@sku",
                                "namespaces", map("o", "http://example.org/orders"),
                                "resultType", "NODESET"),
                        outputs("skus", "${dataTransformResult}", "count", "${dataTransformSize}")));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("skus", Variables.putValue("orderXml", text("fixtures/order.xml")));

        assertThat(variable(instance, "skus")).isEqualTo(List.of("A-1", "B-7"));
        assertThat(variable(instance, "count")).isEqualTo(6L);
    }

    @Test
    void connectorSelectsWithAJsonPointer() {
        deploy(
                "pointer",
                connector(
                        "pointer",
                        inputs("operation", "JSON_POINTER", "inputVariable", "vendorOrder", "expression", "/lines/0"),
                        outputs("line", "${result}")));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "pointer", Variables.putValue("vendorOrder", text("fixtures/vendor-order.json")));

        assertThat(variable(instance, "line")).isEqualTo(Map.of("sku", "A-1", "qty", 2, "price", 9.5));
    }

    @Test
    void resultVariableStoresTheResultDirectly() {
        deploy(
                "result-variable",
                connector(
                        "result-variable",
                        inputs(
                                "operation", "JSONATA",
                                "input", literal("{\"a\": 21}"),
                                "expression", "a * 2",
                                "resultVariable", "doubled"),
                        outputs()));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("result-variable");

        assertThat(variable(instance, "doubled")).isEqualTo(42);
    }

    // expression sources

    @Test
    void anExpressionFromAVariableIsRefusedUnlessTheSourceIsEnabled() {
        deploy(
                "from-variable",
                connector(
                        "from-variable",
                        inputs(
                                "operation", "JSONATA",
                                "input", literal("{\"a\": 1}"),
                                "expressionVariable", "mapping"),
                        outputs("out", "${result}")));

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("from-variable", Variables.putValue("mapping", "a + 1")))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("The expression source VARIABLE is not enabled: expressionSources allows");
    }

    @Test
    void aMissingResourceNamesTheResourceAndTheDeployment() {
        Deployment deployment = deploy(
                "missing-resource",
                connector(
                        "missing-resource",
                        inputs(
                                "operation", "JSONATA",
                                "input", literal("{}"),
                                "expressionResource", "mappings/none.jsonata"),
                        outputs()));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("missing-resource"))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining(
                        "The resource 'mappings/none.jsonata' is not part of deployment " + deployment.getId());
    }

    // failures reach the engine

    @Test
    void aSyntaxErrorFailsTheTaskWithTheExpressionPosition() {
        deploy(
                "syntax-error",
                connector(
                        "syntax-error",
                        inputs("operation", "JSONATA", "input", literal("{}"), "expression", "a +"),
                        outputs()));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("syntax-error"))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessage(
                        "Connector 'data-transform' failed: JSONata syntax error S0207 at position 3: Unexpected end of expression");
    }

    @Test
    void anExpressionThatSelectsNothingFailsUnlessNullIsAccepted() {
        String key = "no-result";
        deploy(
                key,
                connector(
                        key,
                        inputs("operation", "JSON_POINTER", "input", literal("{\"a\": 1}"), "expression", "/b"),
                        outputs()));
        deploy(
                "no-result-null",
                connector(
                        "no-result-null",
                        inputs(
                                "operation", "JSON_POINTER",
                                "input", literal("{\"a\": 1}"),
                                "expression", "/b",
                                "onNoResult", "NULL"),
                        outputs("out", "${result}", "found", "${found}")));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey(key))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("The JSON_POINTER expression selected nothing; set onNoResult to NULL");
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("no-result-null");

        assertThat(variable(instance, "found")).isEqualTo(false);
        assertThat(variable(instance, "out")).isNull();
    }

    @Test
    void anXPathStringThatSelectsNothingFailsUnlessNullIsAccepted() {
        deploy(
                "xpath-missing",
                connector(
                        "xpath-missing",
                        inputs("operation", "XPATH", "input", literal("<r><a>1</a></r>"), "expression", "/r/b"),
                        outputs()));
        deploy(
                "xpath-missing-null",
                connector(
                        "xpath-missing-null",
                        inputs(
                                "operation", "XPATH",
                                "input", literal("<r><a>1</a></r>"),
                                "expression", "/r/b",
                                "onNoResult", "NULL"),
                        outputs("out", "${result}", "found", "${found}")));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("xpath-missing"))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("The XPATH expression selected nothing; set onNoResult to NULL");
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("xpath-missing-null");

        assertThat(variable(instance, "found")).isEqualTo(false);
        assertThat(variable(instance, "out")).isNull();
    }

    @Test
    void anUnknownParameterFailsTheTask() {
        deploy(
                "unknown-parameter",
                connector(
                        "unknown-parameter",
                        inputs("operation", "JSONATA", "input", literal("{}"), "expression", "1", "language", "xquery"),
                        outputs()));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("unknown-parameter"))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining(
                        "Unknown parameter 'language' for the data-transform connector; known: [operation,");
    }

    @Test
    void aFailingTransformationInAnAsyncTaskIsAFailedJobWithAnIncident() {
        deploy(
                "async-failure",
                asyncConnector(
                        "async-failure",
                        inputs(
                                "operation",
                                "XSLT",
                                "input",
                                literal("<r/>"),
                                "expression",
                                literal("<not-a-stylesheet")),
                        outputs()));
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("async-failure");
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        engine.getManagementService().setJobRetries(job.getId(), 1);

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining("The stylesheet cannot be compiled: ");

        Job failed = engine.getManagementService()
                .createJobQuery()
                .jobId(job.getId())
                .singleResult();
        assertThat(failed.getRetries()).isZero();
        assertThat(failed.getExceptionMessage()).contains("The stylesheet cannot be compiled: ");
        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident.getIncidentMessage()).contains("The stylesheet cannot be compiled: ");
    }

    @Test
    void aDelegateFailureFailsTheTaskToo() {
        deploy(
                "delegate-failure",
                delegate(
                        "delegate-failure",
                        inputs("operation", "XPATH", "input", literal("<r/>"), "expression", "//["),
                        outputs()));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("delegate-failure"))
                .hasMessageContaining("The XPath expression is invalid: ");
    }

    @Test
    void pluginAndConfigurationAreVisibleToTheEngine() {
        ProcessEngineConfigurationImpl configuration = engine.getProcessEngineConfiguration();

        assertThat(configuration.getBeans()).containsKey(DataTransformConnectorPlugin.DELEGATE_BEAN);
    }
}
