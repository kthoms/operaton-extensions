/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.mcp.internal.Json;
import io.github.kthoms.operaton.connector.mcp.internal.LongText;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The operations of the MCP connector, shared by the connector ({@code mcp}) and the delegate. Inputs and
 * outputs are plain maps with the names below.
 *
 * <p>{@link #CALL_TOOL} calls a tool with JSON arguments, {@link #LIST_TOOLS}, {@link #LIST_RESOURCES} and
 * {@link #LIST_PROMPTS} list what the server offers, {@link #READ_RESOURCE} reads a resource and
 * {@link #GET_PROMPT} renders a prompt. See the README for the inputs and outputs.
 */
public enum McpOperation {
    LIST_TOOLS("listTools"),
    CALL_TOOL("callTool"),
    LIST_RESOURCES("listResources"),
    READ_RESOURCE("readResource"),
    LIST_PROMPTS("listPrompts"),
    GET_PROMPT("getPrompt");

    // inputs
    public static final String OPERATION = "operation";
    public static final String CONNECTION = "connection";
    public static final String URL = "url";
    public static final String TRANSPORT = "transport";
    public static final String TOOL = "tool";
    public static final String ARGUMENTS = "arguments";
    public static final String URI = "uri";
    public static final String PROMPT = "prompt";
    public static final String HEADERS = "headers";
    public static final String ON_TOOL_ERROR = "onToolError";
    public static final String ERROR_VARIABLE_PREFIX = "errorVariablePrefix";
    /** Delegates only: the variable that receives {@link #TEXT}. */
    public static final String RESULT_VARIABLE = "resultVariable";

    // outputs
    public static final String TEXT = "text";
    public static final String IS_ERROR = "isError";
    public static final String CONTENT = "content";
    public static final String STRUCTURED_CONTENT = "structuredContent";
    public static final String TOOLS = "tools";
    public static final String RESOURCES = "resources";
    public static final String PROMPTS = "prompts";
    public static final String NAMES = "names";
    public static final String COUNT = "count";
    public static final String CONTENTS = "contents";
    public static final String MIME_TYPE = "mimeType";
    public static final String DESCRIPTION = "description";
    public static final String MESSAGES = "messages";
    public static final String TRUNCATED = "truncated";

    /** Every output name, in the order of the constants. */
    private static final List<String> ALL_OUTPUTS = List.of(
            TEXT,
            IS_ERROR,
            CONTENT,
            STRUCTURED_CONTENT,
            TOOLS,
            RESOURCES,
            PROMPTS,
            NAMES,
            COUNT,
            CONTENTS,
            MIME_TYPE,
            DESCRIPTION,
            MESSAGES,
            TRUNCATED);

    /** Default of {@link #ERROR_VARIABLE_PREFIX}. */
    public static final String DEFAULT_ERROR_VARIABLE_PREFIX = "mcp";

    private static final Logger LOG = LoggerFactory.getLogger(McpOperation.class);

    /** Pages followed when a listing is paginated; more is reported as an error instead of looping on. */
    private static final int MAX_PAGES = 100;

    private final String id;

    McpOperation(String id) {
        this.id = id;
    }

    /** The value of the {@code operation} input. */
    public String id() {
        return id;
    }

    /** Reads the {@code operation} input; {@code callTool} when absent. @throws McpException for an unknown operation */
    public static McpOperation from(Object value) {
        if (value == null || value.toString().isBlank()) {
            return CALL_TOOL;
        }
        String text = value.toString().trim();
        for (McpOperation operation : values()) {
            if (operation.id.equalsIgnoreCase(text)) {
                return operation;
            }
        }
        throw new McpException("Unknown MCP operation '" + text
                + "'; use listTools, callTool, listResources, readResource, listPrompts or getPrompt");
    }

    /** What to do when a called tool reports {@code isError=true}. */
    enum FailureMode {
        BPMN_ERROR,
        INCIDENT,
        RESULT;

        static FailureMode parse(String value) {
            if (value == null) {
                return BPMN_ERROR;
            }
            return switch (value.toLowerCase(Locale.ROOT)) {
                case "bpmnerror" -> BPMN_ERROR;
                case "incident" -> INCIDENT;
                case "result" -> RESULT;
                default ->
                    throw new McpException("onToolError must be bpmnError, incident or result, not '" + value + "'");
            };
        }
    }

    /**
     * Runs the operation.
     *
     * @param inputs the input parameters (see the constants)
     * @param service the client of the engine's {@link McpPlugin}
     * @param execution the calling execution; may be null outside a process (then no error variables are set)
     * @return the output parameters
     * @throws BpmnError when {@code callTool} ends in a tool error and {@code onToolError} is {@code bpmnError}
     * @throws McpToolErrorException the same with {@code onToolError=incident}
     * @throws McpException on every other failure (bad input, transport, protocol error, timeout)
     */
    public Map<String, Object> execute(Map<String, Object> inputs, McpService service, DelegateExecution execution) {
        Map<String, String> headers = stringMap(inputs.get(HEADERS), HEADERS);
        headers.keySet().forEach(name -> McpService.requireSettableHeader(name, "input headers"));
        McpService.Target target =
                service.resolve(string(inputs, CONNECTION), string(inputs, URL), string(inputs, TRANSPORT));
        McpService.requireNotConnectionHeader(target, headers);
        McpService.requireSecureForHeaders(target, headers);
        Map<String, Object> outputs = switch (this) {
            case LIST_TOOLS -> listTools(service, target, headers);
            case CALL_TOOL -> callTool(inputs, service, execution, target, headers);
            case LIST_RESOURCES -> listResources(service, target, headers);
            case READ_RESOURCE -> readResource(inputs, service, target, headers);
            case LIST_PROMPTS -> listPrompts(service, target, headers);
            case GET_PROMPT -> getPrompt(inputs, service, target, headers);
        };
        if (this != CALL_TOOL) {
            // a read-only operation can fail on an oversized answer: the engine's retry costs nothing
            limit(outputs, service);
        }
        return outputs;
    }

    /**
     * The outputs of an operation completed to every output name (null where the operation has none), so a
     * task can map any output without knowing which operation produced it.
     */
    public static Map<String, Object> withAllOutputs(Map<String, Object> outputs) {
        Map<String, Object> all = new LinkedHashMap<>();
        ALL_OUTPUTS.forEach(name -> all.put(name, outputs.get(name)));
        return all;
    }

    // ---------------------------------------------------------------- tools

    private Map<String, Object> listTools(McpService service, McpService.Target target, Map<String, String> headers) {
        List<McpSchema.Tool> tools = service.execute(target, headers, id, client -> {
            List<McpSchema.Tool> all = new ArrayList<>();
            String cursor = null;
            for (int page = 0; page < MAX_PAGES; page++) {
                McpSchema.ListToolsResult result = cursor == null ? client.listTools() : client.listTools(cursor);
                all.addAll(result.tools());
                cursor = result.nextCursor();
                if (cursor == null) {
                    return all;
                }
            }
            throw tooManyPages();
        });
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put(TOOLS, json(tools, McpSchema.Tool.class));
        outputs.put(NAMES, Json.write(tools.stream().map(McpSchema.Tool::name).toList()));
        outputs.put(COUNT, tools.size());
        return outputs;
    }

    private Map<String, Object> callTool(
            Map<String, Object> inputs,
            McpService service,
            DelegateExecution execution,
            McpService.Target target,
            Map<String, String> headers) {
        String tool = string(inputs, TOOL);
        if (tool == null) {
            throw new McpException("The callTool operation needs the input tool");
        }
        FailureMode mode = FailureMode.parse(string(inputs, ON_TOOL_ERROR));
        Map<String, Object> arguments = arguments(inputs.get(ARGUMENTS));
        McpSchema.CallToolResult result = service.execute(
                target,
                headers,
                id + " " + tool,
                client -> client.callTool(McpSchema.CallToolRequest.builder(tool)
                        .arguments(arguments)
                        .build()));
        boolean isError = Boolean.TRUE.equals(result.isError());
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put(TEXT, text(result.content()));
        outputs.put(IS_ERROR, isError);
        outputs.put(CONTENT, json(result.content(), McpSchema.Content.class));
        outputs.put(
                STRUCTURED_CONTENT, result.structuredContent() == null ? null : Json.write(result.structuredContent()));
        outputs.put(TRUNCATED, false);
        if (isError && mode != FailureMode.RESULT) {
            throw toolError(
                    tool,
                    outputs,
                    mode,
                    execution,
                    string(inputs, ERROR_VARIABLE_PREFIX),
                    target.connection(),
                    service.stringVariableLimit());
        }
        truncateOversized(tool, outputs, service);
        return outputs;
    }

    private static RuntimeException toolError(
            String tool,
            Map<String, Object> outputs,
            FailureMode mode,
            DelegateExecution execution,
            String prefixInput,
            McpConnection connection,
            int stringVariableLimit) {
        // the server's text may echo the credentials it received: nothing of it leaves unredacted
        String errorText = outputs.get(TEXT) == null ? null : McpService.redact((String) outputs.get(TEXT), connection);
        Map<String, Object> present = new LinkedHashMap<>();
        outputs.forEach((key, value) -> {
            if (value instanceof String text) {
                present.put(key, McpService.redact(text, connection));
            } else if (value != null) {
                present.put(key, value);
            }
        });
        McpToolErrorException error = new McpToolErrorException(
                tool, errorText == null ? null : McpService.redactAndCut(errorText, connection), present);
        if (mode == FailureMode.INCIDENT) {
            return error;
        }
        if (execution != null) {
            String prefix = prefixInput == null ? DEFAULT_ERROR_VARIABLE_PREFIX : prefixInput;
            ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                    execution.getProcessEngine().getProcessEngineConfiguration();
            try {
                // a text longer than the string-variable-limit becomes a JSON object value, never a database error
                execution.setVariable(prefix + "Tool", LongText.textValue(tool, stringVariableLimit, configuration));
                execution.setVariable(
                        prefix + "ErrorText", LongText.textValue(errorText, stringVariableLimit, configuration));
            } catch (McpException e) {
                // the tool already ran and reported an error: the storage problem must not hide it
                LOG.error("The error variables of the MCP tool '{}' could not be stored: {}", tool, e.getMessage());
                return new McpException(
                        error.getMessage() + " (not raised as the BPMN error " + McpToolErrorException.ERROR_CODE
                                + " because its variables cannot be stored: " + e.getMessage() + ")",
                        error);
            }
        }
        return new BpmnError(McpToolErrorException.ERROR_CODE, error.getMessage());
    }

    /**
     * A tool ran, possibly with side effects, so an answer beyond {@code max-result-chars} must not fail the task:
     * the engine would retry it and run the tool again. The text is cut, the structured outputs (which would no
     * longer be valid JSON) are dropped, and {@code truncated} says so.
     */
    private static void truncateOversized(String tool, Map<String, Object> outputs, McpService service) {
        boolean oversized = outputs.values().stream()
                .anyMatch(value -> value instanceof String text && text.length() > service.maxResultChars());
        if (!oversized) {
            return;
        }
        LOG.warn(
                "The answer of the MCP tool '{}' is larger than max-result-chars ({}); the text is cut and the "
                        + "structured outputs are dropped",
                tool,
                service.maxResultChars());
        String text = (String) outputs.get(TEXT);
        if (text != null && text.length() > service.maxResultChars()) {
            int end = service.maxResultChars();
            if (Character.isHighSurrogate(text.charAt(end - 1))) {
                end--; // never cut a surrogate pair in two
            }
            outputs.put(TEXT, text.substring(0, end));
        }
        outputs.put(CONTENT, null);
        outputs.put(STRUCTURED_CONTENT, null);
        outputs.put(TRUNCATED, true);
    }

    // ---------------------------------------------------------------- resources

    private Map<String, Object> listResources(
            McpService service, McpService.Target target, Map<String, String> headers) {
        List<McpSchema.Resource> resources = service.execute(target, headers, id, client -> {
            List<McpSchema.Resource> all = new ArrayList<>();
            String cursor = null;
            for (int page = 0; page < MAX_PAGES; page++) {
                McpSchema.ListResourcesResult result =
                        cursor == null ? client.listResources() : client.listResources(cursor);
                all.addAll(result.resources());
                cursor = result.nextCursor();
                if (cursor == null) {
                    return all;
                }
            }
            throw tooManyPages();
        });
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put(RESOURCES, json(resources, McpSchema.Resource.class));
        outputs.put(
                NAMES,
                Json.write(resources.stream().map(McpSchema.Resource::uri).toList()));
        outputs.put(COUNT, resources.size());
        return outputs;
    }

    private Map<String, Object> readResource(
            Map<String, Object> inputs, McpService service, McpService.Target target, Map<String, String> headers) {
        String uri = string(inputs, URI);
        if (uri == null) {
            throw new McpException("The readResource operation needs the input uri");
        }
        McpSchema.ReadResourceResult result = service.execute(
                target, headers, id + " " + uri, client -> client.readResource(new McpSchema.ReadResourceRequest(uri)));
        List<String> texts = new ArrayList<>();
        String mimeType = null;
        for (McpSchema.ResourceContents contents : result.contents()) {
            if (mimeType == null) {
                mimeType = contents.mimeType();
            }
            if (contents instanceof McpSchema.TextResourceContents textContents) {
                texts.add(textContents.text());
            }
        }
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put(TEXT, texts.isEmpty() ? null : String.join("\n", texts));
        outputs.put(MIME_TYPE, mimeType);
        outputs.put(CONTENTS, json(result.contents(), McpSchema.ResourceContents.class));
        return outputs;
    }

    // ---------------------------------------------------------------- prompts

    private Map<String, Object> listPrompts(McpService service, McpService.Target target, Map<String, String> headers) {
        List<McpSchema.Prompt> prompts = service.execute(target, headers, id, client -> {
            List<McpSchema.Prompt> all = new ArrayList<>();
            String cursor = null;
            for (int page = 0; page < MAX_PAGES; page++) {
                McpSchema.ListPromptsResult result = cursor == null ? client.listPrompts() : client.listPrompts(cursor);
                all.addAll(result.prompts());
                cursor = result.nextCursor();
                if (cursor == null) {
                    return all;
                }
            }
            throw tooManyPages();
        });
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put(PROMPTS, json(prompts, McpSchema.Prompt.class));
        outputs.put(
                NAMES, Json.write(prompts.stream().map(McpSchema.Prompt::name).toList()));
        outputs.put(COUNT, prompts.size());
        return outputs;
    }

    private Map<String, Object> getPrompt(
            Map<String, Object> inputs, McpService service, McpService.Target target, Map<String, String> headers) {
        String prompt = string(inputs, PROMPT);
        if (prompt == null) {
            throw new McpException("The getPrompt operation needs the input prompt");
        }
        Map<String, Object> arguments = arguments(inputs.get(ARGUMENTS));
        McpSchema.GetPromptResult result = service.execute(
                target,
                headers,
                id + " " + prompt,
                client -> client.getPrompt(McpSchema.GetPromptRequest.builder(prompt)
                        .arguments(arguments)
                        .build()));
        List<McpSchema.Content> contents =
                result.messages().stream().map(McpSchema.PromptMessage::content).toList();
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put(TEXT, text(contents));
        outputs.put(DESCRIPTION, result.description());
        outputs.put(MESSAGES, json(result.messages(), McpSchema.PromptMessage.class));
        return outputs;
    }

    // ---------------------------------------------------------------- mapping the answer

    /** The text of the text contents (and of embedded text resources), joined by a newline; null when there is none. */
    private static String text(List<McpSchema.Content> contents) {
        if (contents == null) {
            return null;
        }
        List<String> texts = new ArrayList<>();
        for (McpSchema.Content content : contents) {
            if (content instanceof McpSchema.TextContent text) {
                texts.add(text.text());
            } else if (content instanceof McpSchema.EmbeddedResource embedded
                    && embedded.resource() instanceof McpSchema.TextResourceContents textResource) {
                texts.add(textResource.text());
            }
        }
        return texts.isEmpty() ? null : String.join("\n", texts);
    }

    /** Serializes SDK records the way the SDK puts them on the wire (element type declared, see {@link Json#writeList}). */
    private static <T> String json(List<? extends T> values, Class<T> elementType) {
        return Json.writeList(values, elementType);
    }

    private static McpException tooManyPages() {
        return new McpException(
                "The MCP server paginates its listing beyond " + MAX_PAGES + " pages; refusing to follow it on");
    }

    private static void limit(Map<String, Object> outputs, McpService service) {
        outputs.forEach((name, value) -> {
            if (value instanceof String text && text.length() > service.maxResultChars()) {
                throw new McpException("The output '" + name + "' has " + text.length() + " characters, more than "
                        + "max-result-chars (" + service.maxResultChars() + "); raise the limit or ask the server "
                        + "for less");
            }
        });
    }

    // ---------------------------------------------------------------- reading inputs

    /** A map, or a string holding a JSON object (also anything whose toString() is JSON, such as a Spin node). */
    private static Map<String, Object> arguments(Object value) {
        if (value == null) {
            return Map.of();
        }
        JsonNode node = value instanceof Map<?, ?>
                ? Json.toTree(value, "The input arguments")
                : Json.parse(value.toString(), "The input arguments");
        if (node == null || node.isNull() || (node.isTextual() && node.asText().isBlank())) {
            return Map.of();
        }
        if (!node.isObject()) {
            throw new McpException("The input arguments must be a map / JSON object");
        }
        return Json.MAPPER.convertValue(node, new TypeReference<LinkedHashMap<String, Object>>() {});
    }

    private static String string(Map<String, Object> inputs, String name) {
        Object value = inputs.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof CharSequence)) {
            throw new McpException("The input " + name + " must be a string, not "
                    + value.getClass().getSimpleName());
        }
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }

    private static Map<String, String> stringMap(Object value, String name) {
        Map<String, String> result = new LinkedHashMap<>();
        if (value == null) {
            return result;
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new McpException("The input " + name + " must be a map");
        }
        map.forEach((key, entry) -> {
            if (key == null || entry == null) {
                throw new McpException("The input " + name + " must not contain null keys or values");
            }
            result.put(key.toString(), entry.toString());
        });
        return result;
    }
}
