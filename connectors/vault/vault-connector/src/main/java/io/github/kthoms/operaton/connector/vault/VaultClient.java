/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The operations on one Vault connection: Transit encrypt, decrypt, rewrap, sign, verify and HMAC,
 * and KV version 2 read, write and delete. Decrypted values and KV data are handed to a {@link
 * SecretSink} (in the engine: a transient variable), never returned. Thread-safe: the configuration
 * is immutable, the HTTP client and the authentication are thread-safe.
 */
public final class VaultClient {

    private static final Logger LOG = LoggerFactory.getLogger(VaultClient.class);

    private static final Set<String> ENCODINGS = Set.of("utf-8", "base64");
    private static final Set<String> SIGNATURE_ALGORITHMS = Set.of("pss", "pkcs1v15");
    private static final Pattern CIPHERTEXT = Pattern.compile("[a-z]+:v[0-9]+:[A-Za-z0-9+/=:_-]+");
    private static final Pattern ERROR_CODE = Pattern.compile("[A-Za-z0-9_.-]{1,100}");
    private static final int MAX_KEY_VERSION = 1_000_000;
    private static final int MAX_KV_VERSION = Integer.MAX_VALUE;

    /** Receives a secret value: the plaintext of a decrypt, the data of a KV read. */
    @FunctionalInterface
    interface SecretSink {
        void accept(String operation, String variable, TypedValue value);
    }

    private final String name;
    private final VaultConnectionProperties config;
    private final VaultHttp http;
    private final VaultAuth auth;
    private final Clock clock;

    VaultClient(String name, VaultConnectionProperties config, Clock clock) {
        this.name = name;
        this.config = config;
        this.clock = clock;
        this.http = new VaultHttp(name, config, clock);
        this.auth = new VaultAuth(name, config, http, System::nanoTime);
    }

    /** The connection name. */
    public String name() {
        return name;
    }

    /**
     * Runs one operation.
     *
     * @param operation the operation
     * @param inputs the connector inputs
     * @param sink receives the decrypted value or the KV data
     * @return the non-secret results (ciphertext, signature, HMAC, versions, validity)
     */
    Map<String, Object> execute(VaultOperation operation, Map<String, Object> inputs, SecretSink sink) {
        String op = operation.connectorId();
        Params params = new Params(inputs, op);
        params.requireKnown(operation.inputs());
        Instant deadline = clock.instant().plus(config.getMaxCallDuration());
        return switch (operation) {
            case ENCRYPT -> encrypt(params, deadline);
            case DECRYPT -> decrypt(params, deadline, sink);
            case REWRAP -> rewrap(params, deadline);
            case SIGN -> sign(params, deadline);
            case VERIFY -> verify(params, deadline);
            case HMAC -> hmac(params, deadline);
            case KV_READ -> kvRead(params, deadline, sink);
            case KV_WRITE -> kvWrite(params, deadline);
            case KV_DELETE -> kvDelete(params, deadline);
        };
    }

    // --- Transit -----------------------------------------------------------------------------------

    private Map<String, Object> encrypt(Params params, Instant deadline) {
        String key = params.requiredName("key");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("plaintext", base64Input(params, "plaintext"));
        putContext(params, body);
        putInt(body, "key_version", params.integer("keyVersion", 1, MAX_KEY_VERSION));
        JsonNode data = transit("encrypt", key, body, deadline);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(
                "ciphertext",
                storable(VaultOperation.ENCRYPT, "ciphertext", requiredText(data, "ciphertext", "encrypt")));
        result.put("keyVersion", requiredInt(data, "key_version", "encrypt"));
        return result;
    }

    private Map<String, Object> decrypt(Params params, Instant deadline, SecretSink sink) {
        String key = params.requiredName("key");
        String variable = params.requiredVariable("resultVariable");
        String encoding = encoding(params);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ciphertext", ciphertext(params));
        putContext(params, body);
        JsonNode data = transit("decrypt", key, body, deadline);
        String plaintext = requiredText(data, "plaintext", "decrypt");
        String value = "base64".equals(encoding) ? plaintext : decodeUtf8(plaintext, "decrypt");
        sink.accept(VaultOperation.DECRYPT.connectorId(), variable, Variables.stringValue(value, true));
        return new LinkedHashMap<>();
    }

    private Map<String, Object> rewrap(Params params, Instant deadline) {
        String key = params.requiredName("key");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ciphertext", ciphertext(params));
        putContext(params, body);
        putInt(body, "key_version", params.integer("keyVersion", 1, MAX_KEY_VERSION));
        JsonNode data = transit("rewrap", key, body, deadline);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(
                "ciphertext",
                storable(VaultOperation.REWRAP, "ciphertext", requiredText(data, "ciphertext", "rewrap")));
        result.put("keyVersion", requiredInt(data, "key_version", "rewrap"));
        return result;
    }

    private Map<String, Object> sign(Params params, Instant deadline) {
        String key = params.requiredName("key");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("input", base64Input(params, "input"));
        putIfPresent(body, "hash_algorithm", params.name("hashAlgorithm"));
        putIfPresent(body, "signature_algorithm", params.choice("signatureAlgorithm", SIGNATURE_ALGORITHMS));
        putContext(params, body);
        putInt(body, "key_version", params.integer("keyVersion", 1, MAX_KEY_VERSION));
        JsonNode data = transit("sign", key, body, deadline);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("signature", storable(VaultOperation.SIGN, "signature", requiredText(data, "signature", "sign")));
        result.put("keyVersion", requiredInt(data, "key_version", "sign"));
        return result;
    }

    private Map<String, Object> verify(Params params, Instant deadline) {
        String key = params.requiredName("key");
        String signature = params.text("signature");
        String hmac = params.text("hmac");
        if ((signature == null) == (hmac == null)) {
            throw new VaultConnectorException("vault-verify: give exactly one of the inputs 'signature' and 'hmac'");
        }
        if (hmac != null && params.text("signatureAlgorithm") != null) {
            throw new VaultConnectorException("vault-verify: input 'signatureAlgorithm' applies to 'signature' only");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("input", base64Input(params, "input"));
        if (signature != null) {
            body.put("signature", vaultValue(params, signature, "signature"));
        } else {
            body.put("hmac", vaultValue(params, hmac, "hmac"));
        }
        putIfPresent(body, "hash_algorithm", params.name("hashAlgorithm"));
        putIfPresent(body, "signature_algorithm", params.choice("signatureAlgorithm", SIGNATURE_ALGORITHMS));
        putContext(params, body);
        JsonNode data = transit("verify", key, body, deadline);
        JsonNode valid = data.path("valid");
        if (!valid.isBoolean()) {
            throw new VaultConnectorException(where("verify") + ": the answer has no boolean data.valid");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("valid", valid.booleanValue());
        return result;
    }

    private Map<String, Object> hmac(Params params, Instant deadline) {
        String key = params.requiredName("key");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("input", base64Input(params, "input"));
        putIfPresent(body, "algorithm", params.name("hashAlgorithm"));
        putInt(body, "key_version", params.integer("keyVersion", 1, MAX_KEY_VERSION));
        JsonNode data = transit("hmac", key, body, deadline);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("hmac", storable(VaultOperation.HMAC, "hmac", requiredText(data, "hmac", "hmac")));
        return result;
    }

    /** {@code POST /v1/<transit-mount>/<action>/<key>}; returns the answer's {@code data}. */
    private JsonNode transit(String action, String key, Map<String, Object> body, Instant deadline) {
        String what = "transit " + action + " with key '" + key + "'";
        VaultHttp.Answer answer =
                call("POST", "v1/" + config.getTransitMount() + "/" + action + "/" + key, body, what, deadline, false);
        if (!answer.ok()) {
            throw http.failure(what, answer);
        }
        JsonNode data = answer.body() == null ? null : answer.body().path("data");
        if (data == null || !data.isObject()) {
            throw new VaultConnectorException(where(action) + ": the answer has no data object");
        }
        return data;
    }

    private String base64Input(Params params, String input) {
        String text = params.requiredText(input);
        if ("base64".equals(encoding(params))) {
            String trimmed = text.trim();
            try {
                Base64.getDecoder().decode(trimmed);
            } catch (IllegalArgumentException e) {
                throw new VaultConnectorException(
                        params.operation() + ": input '" + input + "' is not valid base64 (encoding base64)");
            }
            return trimmed;
        }
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String encoding(Params params) {
        String encoding = params.choice("encoding", ENCODINGS);
        return encoding == null ? "utf-8" : encoding;
    }

    private static String ciphertext(Params params) {
        return vaultValue(params, params.requiredText("ciphertext"), "ciphertext");
    }

    /** A value in Vault's {@code vault:v<n>:<base64>} form; the message never quotes it. */
    private static String vaultValue(Params params, String text, String input) {
        String trimmed = text.trim();
        if (!CIPHERTEXT.matcher(trimmed).matches()) {
            throw new VaultConnectorException(
                    params.operation() + ": input '" + input + "' is not in Vault's form 'vault:v<version>:<base64>'");
        }
        return trimmed;
    }

    private static void putContext(Params params, Map<String, Object> body) {
        String context = params.text("context");
        if (context != null) {
            body.put("context", Base64.getEncoder().encodeToString(context.getBytes(StandardCharsets.UTF_8)));
        }
    }

    private String decodeUtf8(String base64, String action) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw new VaultConnectorException(where(action) + ": the answer's plaintext is not base64");
        }
        CharsetDecoder decoder = StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            return decoder.decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new VaultConnectorException(where(action)
                    + ": the plaintext is not UTF-8 text; decrypt it with encoding base64 to get the bytes as base64");
        }
    }

    // --- KV version 2 ------------------------------------------------------------------------------

    private Map<String, Object> kvRead(Params params, Instant deadline, SecretSink sink) {
        String path = params.requiredPath("path");
        String variable = params.requiredVariable("resultVariable");
        Integer version = params.integer("version", 1, MAX_KV_VERSION);
        String field = params.name("field");
        String what = "KV read of '" + config.getKvMount() + "/" + path + "'";
        String url = "v1/" + config.getKvMount() + "/data/" + path + (version == null ? "" : "?version=" + version);
        VaultHttp.Answer answer = call("GET", url, null, what, deadline, false);
        if (answer.status() == 404) {
            throw new VaultApiException(
                    http.message(what, answer)
                            + (version == null
                                    ? " (no secret at this path, or its latest version is deleted)"
                                    : " (no version " + version + " at this path, or it is deleted)"),
                    404,
                    answer.errors());
        }
        if (!answer.ok()) {
            throw http.failure(what, answer);
        }
        JsonNode data = answer.body() == null ? null : answer.body().path("data");
        JsonNode values = data == null ? null : data.path("data");
        if (values == null || !values.isObject()) {
            throw new VaultConnectorException("Vault " + what + " (connection '" + name
                    + "'): the answer has no data.data" + " object (is the mount a KV version 2 engine?)");
        }
        TypedValue value;
        if (field == null) {
            value = Variables.untypedValue(Json.toJava(values), true);
        } else {
            if (!values.has(field)) {
                throw new VaultConnectorException("Vault " + what + " (connection '" + name
                        + "'): the secret has no field '" + shortened(field) + "'");
            }
            JsonNode node = values.get(field);
            value = node.isTextual()
                    ? Variables.stringValue(node.asText(), true)
                    : Variables.untypedValue(Json.toJava(node), true);
        }
        JsonNode versionNode = data.path("metadata").path("version");
        if (!versionNode.isIntegralNumber() || !versionNode.canConvertToInt()) {
            throw new VaultConnectorException(
                    "Vault " + what + " (connection '" + name + "'): the answer has no data.metadata.version");
        }
        sink.accept(VaultOperation.KV_READ.connectorId(), variable, value);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("version", versionNode.intValue());
        return result;
    }

    private Map<String, Object> kvWrite(Params params, Instant deadline) {
        String path = params.requiredPath("path");
        Map<String, Object> data = params.map("data");
        if (data == null || data.isEmpty()) {
            throw new VaultConnectorException("vault-kv-write: input 'data' is required and must not be empty");
        }
        Integer cas = params.guardInteger("cas", 0, MAX_KV_VERSION);
        String errorCode = errorCode(params);
        Map<String, Object> body = new LinkedHashMap<>();
        if (cas != null) {
            body.put("options", Map.of("cas", cas));
        }
        body.put("data", data);
        String what = "KV write of '" + config.getKvMount() + "/" + path + "'";
        VaultHttp.Answer answer = effect(
                what, () -> call("POST", "v1/" + config.getKvMount() + "/data/" + path, body, what, deadline, true));
        if (!answer.ok()) {
            if (cas != null && answer.status() == 400 && mentionsCas(answer.errors())) {
                throw casMismatch(what, answer, errorCode, true);
            }
            throw http.failure(what, answer);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        // ERR-9: Vault confirmed the write; an unreadable confirmation must not fail the job
        JsonNode version =
                answer.body() == null ? null : answer.body().path("data").path("version");
        if (version == null || !version.canConvertToInt()) {
            LOG.warn(
                    "Vault {} (connection '{}') answered HTTP {} without a readable data.version; the write is done,"
                            + " the output 'version' stays unset",
                    what,
                    name,
                    answer.status());
            result.put("version", null);
        } else {
            result.put("version", version.intValue());
        }
        return result;
    }

    private Map<String, Object> kvDelete(Params params, Instant deadline) {
        String path = params.requiredPath("path");
        Integer cas = params.guardInteger("cas", 1, MAX_KV_VERSION);
        List<Integer> versions = params.guardIntegers("versions", 1, MAX_KV_VERSION);
        String errorCode = errorCode(params);
        if (cas != null && versions != null) {
            throw new VaultConnectorException("vault-kv-delete: give at most one of the inputs 'cas' and 'versions'");
        }
        String what = "KV delete of '" + config.getKvMount() + "/" + path + "'";
        if (cas != null) {
            String metadataWhat = "KV metadata read of '" + config.getKvMount() + "/" + path + "'";
            VaultHttp.Answer metadata =
                    call("GET", "v1/" + config.getKvMount() + "/metadata/" + path, null, metadataWhat, deadline, false);
            if (!metadata.ok()) {
                throw http.failure(metadataWhat, metadata);
            }
            JsonNode current = metadata.body() == null
                    ? null
                    : metadata.body().path("data").path("current_version");
            if (current == null || !current.canConvertToInt()) {
                throw new VaultConnectorException("Vault " + metadataWhat + " (connection '" + name
                        + "'): the answer has no data.current_version");
            }
            if (current.intValue() != cas) {
                VaultHttp.Answer mismatch = new VaultHttp.Answer(
                        400,
                        null,
                        List.of("check-and-set version " + cas + " is not the current version " + current.intValue()));
                throw casMismatch(what, mismatch, errorCode, false);
            }
            versions = List.of(cas);
        }
        VaultHttp.Answer answer;
        if (versions == null) {
            answer = effect(
                    what,
                    () -> call("DELETE", "v1/" + config.getKvMount() + "/data/" + path, null, what, deadline, true));
        } else {
            List<Integer> chosen = versions;
            answer = effect(
                    what,
                    () -> call(
                            "POST",
                            "v1/" + config.getKvMount() + "/delete/" + path,
                            Map.of("versions", chosen),
                            what,
                            deadline,
                            true));
        }
        if (!answer.ok()) {
            throw http.failure(what, answer);
        }
        return new LinkedHashMap<>();
    }

    private static boolean mentionsCas(List<String> errors) {
        return errors.stream().anyMatch(e -> e.contains("check-and-set"));
    }

    /**
     * @param writeAttempt {@code true} for a write that Vault refused: a retried job whose first attempt was applied
     *     but whose answer was lost gets this refusal for its own earlier write, so the message cannot claim that
     *     nothing was changed (a delete's version check is made before anything is sent and can)
     */
    private RuntimeException casMismatch(String what, VaultHttp.Answer answer, String errorCode, boolean writeAttempt) {
        String message = http.message(what, answer) + " (check-and-set: the secret has another current version"
                + (writeAttempt
                        ? "; if an earlier attempt of this call was applied and only its answer was lost, that"
                                + " attempt wrote it; otherwise this write changed nothing)"
                        : "; nothing was changed)");
        if (errorCode != null) {
            return new BpmnError(errorCode, message);
        }
        return new VaultCasMismatchException(message, answer.status(), answer.errors());
    }

    private static String errorCode(Params params) {
        params.refuseEmptyGuard("casMismatchErrorCode");
        String code = params.text("casMismatchErrorCode");
        if (code == null) {
            return null;
        }
        if (params.text("cas") == null) {
            throw new VaultConnectorException(params.operation() + ": input 'casMismatchErrorCode' needs 'cas'");
        }
        String trimmed = code.trim();
        if (!ERROR_CODE.matcher(trimmed).matches()) {
            throw new VaultConnectorException(params.operation()
                    + ": input 'casMismatchErrorCode' must be 1 to 100 letters, digits, '_', '.' or '-'");
        }
        return trimmed;
    }

    /**
     * Runs a request that changes Vault. A transport failure after the request left says that the
     * change may or may not have been applied.
     */
    private VaultHttp.Answer effect(String what, Supplier<VaultHttp.Answer> request) {
        try {
            return request.get();
        } catch (VaultApiException e) {
            throw e;
        } catch (VaultConnectorException e) {
            throw new VaultConnectorException(
                    e.getMessage() + "; the " + what + " may or may not have been applied (a job retry repeats it)", e);
        }
    }

    // --- requests ----------------------------------------------------------------------------------

    /**
     * One authenticated request. With AppRole, a 403 for a token that Vault reports as invalid makes the
     * client log in again and send the request once more (Vault refused it, so nothing was applied); a 403
     * for a valid token is a policy denial and is returned as it is.
     */
    private VaultHttp.Answer call(
            String method, String path, Object body, String what, Instant deadline, boolean lenient) {
        String token = auth.token(deadline);
        VaultHttp.Answer answer = http.send(method, path, body, token, what, deadline, lenient);
        if (answer.status() == 403 && auth.canRenew()) {
            String fresh = auth.renewAfterRefusal(token, deadline);
            if (fresh != null) {
                LOG.debug(
                        "Vault {} (connection '{}') answered 403 to an invalid token; repeating with a new login",
                        what,
                        name);
                answer = http.send(method, path, body, fresh, what, deadline, lenient);
                auth.repeatAnswered(fresh, answer.status() == 403);
            }
        }
        return answer;
    }

    /** A text result within the connection's string-variable-limit, see {@link LongText}. */
    private String storable(VaultOperation operation, String result, String text) {
        return LongText.requireWithin(operation.connectorId(), result, text, config.getStringVariableLimit());
    }

    /** A name from the inputs, cut to 32 characters for a message. */
    private static String shortened(String text) {
        return text.length() <= 32 ? text : text.substring(0, 32) + "...";
    }

    private String where(String action) {
        return "Vault " + action + " (connection '" + name + "')";
    }

    private String requiredText(JsonNode data, String field, String action) {
        JsonNode node = data.path(field);
        if (!node.isTextual() || node.asText().isEmpty()) {
            throw new VaultConnectorException(where(action) + ": the answer has no data." + field);
        }
        return node.asText();
    }

    private int requiredInt(JsonNode data, String field, String action) {
        JsonNode node = data.path(field);
        if (!node.isIntegralNumber() || !node.canConvertToInt()) {
            throw new VaultConnectorException(where(action) + ": the answer has no data." + field);
        }
        return node.intValue();
    }

    private static void putIfPresent(Map<String, Object> body, String key, String value) {
        if (value != null) {
            body.put(key, value);
        }
    }

    private static void putInt(Map<String, Object> body, String key, Integer value) {
        if (value != null) {
            body.put(key, value);
        }
    }
}
