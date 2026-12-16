/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.operation;

import io.github.kthoms.operaton.connector.datatransform.internal.Documents;
import io.github.kthoms.operaton.connector.datatransform.internal.LongText;
import io.github.kthoms.operaton.connector.datatransform.internal.Values;
import io.github.kthoms.operaton.connector.datatransform.transform.DataTransformException;
import io.github.kthoms.operaton.connector.datatransform.transform.DataTransformService;
import io.github.kthoms.operaton.connector.datatransform.transform.ExpressionSource;
import io.github.kthoms.operaton.connector.datatransform.transform.Result;
import io.github.kthoms.operaton.connector.datatransform.transform.ResultFormat;
import io.github.kthoms.operaton.connector.datatransform.transform.Settings;
import io.github.kthoms.operaton.connector.datatransform.transform.XPathResultType;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Executes one transformation from its parameters; shared by the {@code data-transform} connector and the
 * {@code dataTransform} delegate.
 *
 * <p>Parameters (strings may come from literal BPMN input parameters). A parameter that does not apply to the operation
 * fails the task instead of being ignored.
 *
 * <ul>
 *   <li>all: {@value #OPERATION} ({@code JSONATA}, {@code XSLT}, {@code XPATH} or {@code JSON_POINTER}, required);
 *       {@value #INPUT} (the document: text, a file variable, a byte array or, for JSON, a map, list or scalar) or
 *       {@value #INPUT_VARIABLE} (the name of a process variable that holds it), exactly one; the expression, exactly
 *       one of {@value #EXPRESSION} (written in the model; the JSONata expression, XSLT stylesheet, XPath expression
 *       or JSON Pointer), {@value #EXPRESSION_VARIABLE} (the name of a process variable that holds the text) and
 *       {@value #EXPRESSION_RESOURCE} (the name of a resource of the deployment of the running process definition),
 *       each only where the plugin's {@code expressionSources} allow it; {@value #RESULT_VARIABLE} (a process variable
 *       that receives the result, a text longer than the string variable limit as a JSON object value)
 *   <li>{@code JSONATA}: {@value #BINDINGS} (a map of values for the variables {@code $name}); {@value #RESULT_FORMAT}
 *       ({@code VALUE}, the default, or {@code JSON}); {@value #ON_NO_RESULT}
 *   <li>{@code JSON_POINTER}: {@value #RESULT_FORMAT}; {@value #ON_NO_RESULT}
 *   <li>{@code XSLT}: {@value #BINDINGS} (a map of values for the stylesheet's {@code xsl:param}s)
 *   <li>{@code XPATH}: {@value #BINDINGS} (a map of values for the variables {@code $name}); {@value #NAMESPACES} (a
 *       map of prefix to namespace URI); {@value #RESULT_TYPE} ({@code STRING}, the default, {@code NUMBER},
 *       {@code BOOLEAN} or {@code NODESET}); {@value #ON_NO_RESULT}
 * </ul>
 *
 * <p>{@value #ON_NO_RESULT} is {@code FAIL} (the default: an expression that selects nothing fails the task) or
 * {@code NULL} (the result is {@code null} and {@code found} is {@code false}).
 *
 * <p>Outputs: {@code operation}, {@code result} (a string for XSLT and the XPath types {@code STRING}; a number or
 * boolean for the other XPath types; a list of strings for {@code NODESET}; for JSON a map, list, string, number,
 * boolean or {@code null}, or the JSON text with {@code resultFormat=JSON}), {@code found} (whether the expression
 * selected something) and {@code size} (bytes of the result). Stateless apart from the thread-safe service.
 */
public final class DataTransformAction {

    public static final String OPERATION = "operation";
    public static final String INPUT = "input";
    public static final String INPUT_VARIABLE = "inputVariable";
    public static final String EXPRESSION = "expression";
    public static final String EXPRESSION_VARIABLE = "expressionVariable";
    public static final String EXPRESSION_RESOURCE = "expressionResource";
    public static final String BINDINGS = "bindings";
    public static final String RESULT_FORMAT = "resultFormat";
    public static final String RESULT_TYPE = "resultType";
    public static final String NAMESPACES = "namespaces";
    public static final String ON_NO_RESULT = "onNoResult";
    public static final String RESULT_VARIABLE = "resultVariable";

    /** Every parameter name; an unknown name is rejected. */
    public static final List<String> PARAMETERS = List.of(
            OPERATION,
            INPUT,
            INPUT_VARIABLE,
            EXPRESSION,
            EXPRESSION_VARIABLE,
            EXPRESSION_RESOURCE,
            BINDINGS,
            RESULT_FORMAT,
            RESULT_TYPE,
            NAMESPACES,
            ON_NO_RESULT,
            RESULT_VARIABLE);

    private static final Set<String> COMMON = Set.of(
            OPERATION, INPUT, INPUT_VARIABLE, EXPRESSION, EXPRESSION_VARIABLE, EXPRESSION_RESOURCE, RESULT_VARIABLE);

    private static final Set<String> JSONATA_PARAMETERS = union(COMMON, BINDINGS, RESULT_FORMAT, ON_NO_RESULT);
    private static final Set<String> POINTER_PARAMETERS = union(COMMON, RESULT_FORMAT, ON_NO_RESULT);
    private static final Set<String> XSLT_PARAMETERS = union(COMMON, BINDINGS);
    private static final Set<String> XPATH_PARAMETERS = union(COMMON, BINDINGS, NAMESPACES, RESULT_TYPE, ON_NO_RESULT);

    private DataTransformAction() {}

    private static Set<String> union(Set<String> base, String... more) {
        Set<String> all = new java.util.HashSet<>(base);
        all.addAll(List.of(more));
        return Set.copyOf(all);
    }

    /**
     * Runs the operation.
     *
     * @param execution the calling activity's execution; {@code null} when there is none, which makes
     *     {@code inputVariable}, {@code expressionVariable}, {@code expressionResource} and {@code resultVariable}
     *     fail
     * @throws DataTransformException for an unknown or inapplicable parameter, invalid input, a failing expression or
     *     an exceeded limit
     */
    public static Map<String, Object> execute(
            DataTransformService service, Map<String, Object> parameters, DelegateExecution execution) {
        for (String name : parameters.keySet()) {
            if (!PARAMETERS.contains(name)) {
                throw new DataTransformException("Unknown parameter '%s' for the data-transform connector; known: %s"
                        .formatted(name, PARAMETERS));
            }
        }
        TransformOperation operation = TransformOperation.parse(Values.requireString(parameters, OPERATION));
        Set<String> allowed = switch (operation) {
            case JSONATA -> JSONATA_PARAMETERS;
            case JSON_POINTER -> POINTER_PARAMETERS;
            case XSLT -> XSLT_PARAMETERS;
            case XPATH -> XPATH_PARAMETERS;
        };
        for (String name : parameters.keySet()) {
            if (!allowed.contains(name)) {
                throw new DataTransformException(
                        "Parameter '%s' does not apply to the operation %s".formatted(name, operation));
            }
        }
        boolean nullOnNoResult = nullOnNoResult(parameters);
        Settings settings = service.settings();
        String expression = expression(settings, parameters, execution);
        Object input = input(settings, parameters, execution);
        Map<String, Object> bindings = Values.objectMap(parameters, BINDINGS);
        if (bindings == null) {
            bindings = Map.of();
        }
        if (operation.isXml() && !(input instanceof String) && !(input instanceof byte[])) {
            throw new DataTransformException("The input of %s must be XML text, a file variable or a byte array, got %s"
                    .formatted(operation, input.getClass().getName()));
        }

        Result result = switch (operation) {
            case JSONATA -> service.jsonata(expression, input, bindings, resultFormat(parameters));
            case JSON_POINTER -> service.jsonPointer(expression, input, resultFormat(parameters));
            case XSLT -> service.xslt(expression, input, bindings);
            case XPATH -> {
                String type = Values.string(parameters, RESULT_TYPE);
                Map<String, String> namespaces = Values.stringMap(parameters, NAMESPACES);
                yield service.xpath(
                        expression,
                        input,
                        type == null ? XPathResultType.STRING : XPathResultType.parse(type),
                        namespaces == null ? Map.of() : namespaces,
                        bindings);
            }
        };
        if (!result.found() && !nullOnNoResult) {
            throw new DataTransformException(
                    "The %s expression selected nothing; set onNoResult to NULL to accept that".formatted(operation));
        }
        String resultVariable = Values.string(parameters, RESULT_VARIABLE);
        if (resultVariable != null) {
            if (execution == null) {
                throw new DataTransformException("'resultVariable' needs a process activity to store the variable in");
            }
            execution.setVariable(
                    resultVariable,
                    LongText.value(
                            result.value(), settings.stringVariableLimit(), Context.getProcessEngineConfiguration()));
        }
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("operation", operation.name());
        outputs.put("result", result.value());
        outputs.put("found", result.found());
        outputs.put("size", result.size());
        return outputs;
    }

    private static ResultFormat resultFormat(Map<String, Object> parameters) {
        String format = Values.string(parameters, RESULT_FORMAT);
        return format == null ? ResultFormat.VALUE : ResultFormat.parse(format);
    }

    private static boolean nullOnNoResult(Map<String, Object> parameters) {
        String mode = Values.string(parameters, ON_NO_RESULT);
        if (mode == null) {
            return false;
        }
        return switch (mode.trim().toUpperCase(Locale.ROOT)) {
            case "FAIL" -> false;
            case "NULL" -> true;
            default ->
                throw new DataTransformException(
                        "Parameter 'onNoResult' must be FAIL or NULL, got '%s'".formatted(mode));
        };
    }

    private static Object input(Settings settings, Map<String, Object> parameters, DelegateExecution execution) {
        boolean byValue = parameters.get(INPUT) != null;
        String variable = Values.string(parameters, INPUT_VARIABLE);
        if (byValue == (variable != null)) {
            throw new DataTransformException("Exactly one of 'input' and 'inputVariable' is required");
        }
        if (byValue) {
            return Documents.input(INPUT, parameters.get(INPUT), settings.maxInputBytes(), "maxInputSize");
        }
        if (execution == null) {
            throw new DataTransformException("'inputVariable' needs a process activity to read the variable from");
        }
        Object value = execution.getVariableTyped(variable);
        if (value == null) {
            throw new DataTransformException("The process variable '%s' does not exist".formatted(variable));
        }
        return Documents.input("inputVariable '" + variable + "'", value, settings.maxInputBytes(), "maxInputSize");
    }

    private static String expression(Settings settings, Map<String, Object> parameters, DelegateExecution execution) {
        String inline = Values.string(parameters, EXPRESSION);
        String variable = Values.string(parameters, EXPRESSION_VARIABLE);
        String resource = Values.string(parameters, EXPRESSION_RESOURCE);
        int given = (inline != null ? 1 : 0) + (variable != null ? 1 : 0) + (resource != null ? 1 : 0);
        if (given != 1) {
            throw new DataTransformException(
                    "Exactly one of 'expression', 'expressionVariable' and 'expressionResource' is required, got %d"
                            .formatted(given));
        }
        if (inline != null) {
            requireSource(settings, ExpressionSource.INLINE);
            return inline;
        }
        if (execution == null) {
            throw new DataTransformException(
                    "'expressionVariable' and 'expressionResource' need a process activity to look the text up in");
        }
        if (variable != null) {
            requireSource(settings, ExpressionSource.VARIABLE);
            Object value = execution.getVariableTyped(variable);
            if (value == null) {
                throw new DataTransformException("The process variable '%s' does not exist".formatted(variable));
            }
            return Documents.text(
                    "expressionVariable '" + variable + "'", value, settings.maxExpressionBytes(), "maxExpressionSize");
        }
        requireSource(settings, ExpressionSource.DEPLOYMENT);
        return deployedResource(settings, resource, execution);
    }

    private static void requireSource(Settings settings, ExpressionSource source) {
        if (!settings.expressionSources().contains(source)) {
            throw new DataTransformException("The expression source %s is not enabled: expressionSources allows %s"
                    .formatted(source, settings.expressionSources()));
        }
    }

    private static String deployedResource(Settings settings, String resource, DelegateExecution execution) {
        String definitionId = execution.getProcessDefinitionId();
        RepositoryService repository = execution.getProcessEngineServices().getRepositoryService();
        String deploymentId = repository.getProcessDefinition(definitionId).getDeploymentId();
        InputStream stream;
        try {
            stream = repository.getResourceAsStream(deploymentId, resource);
        } catch (ProcessEngineException e) {
            // DeploymentResourceNotFoundException: the engine names no other reason for this call to fail
            throw new DataTransformException(
                    "The resource '%s' is not part of deployment %s of the running process definition"
                            .formatted(resource, deploymentId),
                    e);
        }
        return Documents.text(
                "expressionResource '" + resource + "'", stream, settings.maxExpressionBytes(), "maxExpressionSize");
    }
}
