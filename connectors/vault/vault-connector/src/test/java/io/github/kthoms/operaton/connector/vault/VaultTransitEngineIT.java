/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static io.github.kthoms.operaton.connector.vault.EngineSupport.inputs;
import static io.github.kthoms.operaton.connector.vault.EngineSupport.outputs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.slf4j.LoggerFactory;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The Transit connectors from BPMN in an embedded engine (H2, history level full) against a real
 * Vault: the issue's scenario (encrypt, wait state, decrypt into a transient variable that only the
 * next task sees), every Transit operation, and the failures, with the proof that no plaintext reaches
 * a table, an incident or a log line.
 */
@Testcontainers
class VaultTransitEngineIT {

    /** The customer's ID document number of the issue's scenario; must never be stored. */
    static final String ID_NUMBER = "L01X00T47-id-document-number";

    @Container
    static VaultContainer vault = VaultContainer.vault();

    static final Recorder RECORDER = new Recorder();

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                vault.withTransitKeys();
                VaultConnectorPlugin plugin = new VaultConnectorPlugin();
                plugin.setConnections(Map.of("default", vault.rootConnection()));
                configuration.setBeans(Map.of("recorder", RECORDER));
                configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
                configuration.getProcessEnginePlugins().add(plugin);
            })
            .build();

    final EngineSupport support = new EngineSupport(engine);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Logger logger;
    private Level previousLevel;

    @BeforeEach
    void captureLogs() {
        RECORDER.values.clear();
        logger = (Logger) LoggerFactory.getLogger("io.github.kthoms.operaton.connector.vault");
        previousLevel = logger.getLevel();
        logger.setLevel(Level.TRACE);
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
        logger.setLevel(previousLevel);
    }

    private void assertNowhere(String secret) {
        assertThat(Database.cellsContaining(engine.getProcessEngine(), secret))
                .as("tables containing the secret")
                .isEmpty();
        assertThat(logs.list)
                .as("log lines containing the secret")
                .noneMatch(event -> event.getFormattedMessage().contains(secret));
    }

    @Test
    void everyConnectorIsRegisteredThroughTheServiceLoader() {
        for (VaultOperation operation : VaultOperation.values()) {
            assertThat(Connectors.getConnector(operation.connectorId()).getId()).isEqualTo(operation.connectorId());
        }
    }

    @Test
    void theIssueScenarioEncryptsStoresOnlyCiphertextAndDecryptsIntoATransientVariable() {
        support.deploy(Processes.process("kyc")
                .connector(
                        "vault-encrypt",
                        inputs("key", "kyc", "plaintext", "${idDocumentNumber}"),
                        outputs("idDocumentCiphertext", "${ciphertext}", "idKeyVersion", "${keyVersion}"))
                .userTask("review")
                .connector(
                        "vault-decrypt",
                        inputs("key", "kyc", "ciphertext", "${idDocumentCiphertext}", "resultVariable", "idNumber"),
                        outputs())
                .expression("${recorder.record(idNumber)}"));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "kyc",
                        Variables.createVariables()
                                .putValueTyped("idDocumentNumber", Variables.stringValue(ID_NUMBER, true)));
        String ciphertext = (String) engine.getRuntimeService().getVariable(instance.getId(), "idDocumentCiphertext");
        assertThat(ciphertext).startsWith("vault:v1:").doesNotContain(ID_NUMBER);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "idKeyVersion"))
                .isEqualTo(1);
        engine.getTaskService()
                .complete(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getId());

        support.assertEnded(instance);
        assertThat(RECORDER.values).containsExactly(ID_NUMBER);
        assertThat(support.historic(instance, "idDocumentCiphertext")).isEqualTo(ciphertext);
        assertThat(support.historic(instance, "idNumber")).isNull();
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .list())
                .extracting(HistoricVariableInstance::getName)
                .containsExactlyInAnyOrder("idDocumentCiphertext", "idKeyVersion");
        assertNowhere(ID_NUMBER);
    }

    @Test
    void theTransientValueIsGoneAfterTheNextWaitState() {
        support.deploy(Processes.process("gone")
                .connector(
                        "vault-encrypt",
                        inputs("key", "kyc", "plaintext", "short-lived"),
                        outputs("cipher", "${ciphertext}"))
                .connector(
                        "vault-decrypt",
                        inputs("key", "kyc", "ciphertext", "${cipher}", "resultVariable", "plain"),
                        outputs())
                .userTask("wait"));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("gone");

        assertThat(engine.getRuntimeService().getVariables(instance.getId())).containsOnlyKeys("cipher");
        assertNowhere("short-lived");
    }

    @Test
    void rewrapMovesACiphertextToTheLatestKeyVersion() {
        String old = (String) encrypt("rotating", "rotate me").get("ciphertext");
        vault.rotate("rotating");
        support.deploy(Processes.process("rewrap")
                .connector(
                        "vault-rewrap",
                        inputs("key", "rotating", "ciphertext", old),
                        outputs("rewrapped", "${ciphertext}", "version", "${keyVersion}"))
                .connector(
                        "vault-decrypt",
                        inputs("key", "rotating", "ciphertext", "${rewrapped}", "resultVariable", "plain"),
                        outputs())
                .expression("${recorder.record(plain)}"));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("rewrap");

        assertThat(old).startsWith("vault:v1:");
        assertThat((String) support.historic(instance, "rewrapped")).startsWith("vault:v2:");
        assertThat(support.historic(instance, "version")).isEqualTo(2);
        assertThat(RECORDER.values).containsExactly("rotate me");
    }

    @Test
    void encryptWithAnOlderKeyVersionAndDecryptWithBase64Encoding() {
        support.deploy(Processes.process("versioned")
                .connector(
                        "vault-encrypt",
                        inputs(
                                "key",
                                "rotating",
                                "plaintext",
                                Base64.getEncoder().encodeToString(new byte[] {0, 1, 2, (byte) 0xFF}),
                                "encoding",
                                "base64",
                                "keyVersion",
                                "1"),
                        outputs("cipher", "${ciphertext}", "version", "${keyVersion}"))
                .connector(
                        "vault-decrypt",
                        inputs(
                                "key",
                                "rotating",
                                "ciphertext",
                                "${cipher}",
                                "encoding",
                                "BASE64",
                                "resultVariable",
                                "b"),
                        outputs())
                .expression("${recorder.record(b)}"));
        vault.rotate("rotating");

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("versioned");

        assertThat((String) support.historic(instance, "cipher")).startsWith("vault:v1:");
        assertThat(support.historic(instance, "version")).isEqualTo(1);
        assertThat(RECORDER.values).containsExactly("AAEC/w==");
    }

    @Test
    void aDerivedKeyNeedsTheSameContextToDecrypt() {
        support.deploy(Processes.process("derived")
                .connector(
                        "vault-encrypt",
                        inputs("key", "derived", "plaintext", "tenant data", "context", "tenant-42"),
                        outputs("cipher", "${ciphertext}"))
                .connector(
                        "vault-decrypt",
                        inputs(
                                "key",
                                "derived",
                                "ciphertext",
                                "${cipher}",
                                "context",
                                "tenant-42",
                                "resultVariable",
                                "p"),
                        outputs())
                .expression("${recorder.record(p)}")
                .connector(
                        "vault-decrypt",
                        inputs(
                                "key",
                                "derived",
                                "ciphertext",
                                "${cipher}",
                                "context",
                                "tenant-43",
                                "resultVariable",
                                "q"),
                        outputs()));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("derived"))
                .isInstanceOf(VaultApiException.class)
                .hasMessageStartingWith(
                        "Vault transit decrypt with key 'derived' (connection 'default') failed with HTTP 400")
                .hasMessageNotContaining("tenant data");
        assertThat(RECORDER.values).containsExactly("tenant data");
    }

    @Test
    void signAndVerifyWithEd25519AndRsa() {
        support.deploy(Processes.process("signing")
                .connector(
                        "vault-sign",
                        inputs("key", "signing", "input", "contract 4711"),
                        outputs("signature", "${signature}", "signedWith", "${keyVersion}"))
                .connector(
                        "vault-verify",
                        inputs("key", "signing", "input", "contract 4711", "signature", "${signature}"),
                        outputs("valid", "${valid}"))
                .connector(
                        "vault-verify",
                        inputs("key", "signing", "input", "contract 4712", "signature", "${signature}"),
                        outputs("tampered", "${valid}"))
                .connector(
                        "vault-sign",
                        inputs(
                                "key",
                                "rsa",
                                "input",
                                "contract 4711",
                                "hashAlgorithm",
                                "sha2-512",
                                "signatureAlgorithm",
                                "pkcs1v15"),
                        outputs("rsaSignature", "${signature}"))
                .connector(
                        "vault-verify",
                        inputs(
                                "key",
                                "rsa",
                                "input",
                                "contract 4711",
                                "signature",
                                "${rsaSignature}",
                                "hashAlgorithm",
                                "sha2-512",
                                "signatureAlgorithm",
                                "pkcs1v15"),
                        outputs("rsaValid", "${valid}"))
                .connector(
                        "vault-verify",
                        inputs(
                                "key",
                                "rsa",
                                "input",
                                "contract 4711",
                                "signature",
                                "${rsaSignature}",
                                "hashAlgorithm",
                                "sha2-512",
                                "signatureAlgorithm",
                                "pss"),
                        outputs("rsaPss", "${valid}")));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("signing");

        assertThat((String) support.historic(instance, "signature")).startsWith("vault:v1:");
        assertThat(support.historic(instance, "signedWith")).isEqualTo(1);
        assertThat(support.historic(instance, "valid")).isEqualTo(true);
        assertThat(support.historic(instance, "tampered")).isEqualTo(false);
        assertThat(support.historic(instance, "rsaValid")).isEqualTo(true);
        assertThat(support.historic(instance, "rsaPss")).isEqualTo(false);
    }

    @Test
    void hmacAndItsVerification() {
        support.deploy(Processes.process("hmac")
                .connector(
                        "vault-hmac",
                        inputs("key", "kyc", "input", "DE89370400440532013000", "hashAlgorithm", "sha2-512"),
                        outputs("fingerprint", "${hmac}"))
                .connector(
                        "vault-hmac",
                        inputs("key", "kyc", "input", "DE89370400440532013000"),
                        outputs("h256", "${hmac}"))
                .connector(
                        "vault-verify",
                        inputs(
                                "key",
                                "kyc",
                                "input",
                                "DE89370400440532013000",
                                "hmac",
                                "${fingerprint}",
                                "hashAlgorithm",
                                "sha2-512"),
                        outputs("matches", "${valid}"))
                .connector(
                        "vault-verify",
                        inputs("key", "kyc", "input", "DE00000000000000000000", "hmac", "${h256}"),
                        outputs("other", "${valid}")));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("hmac");

        assertThat((String) support.historic(instance, "fingerprint")).startsWith("vault:v1:");
        assertThat(support.historic(instance, "fingerprint")).isNotEqualTo(support.historic(instance, "h256"));
        assertThat(support.historic(instance, "matches")).isEqualTo(true);
        assertThat(support.historic(instance, "other")).isEqualTo(false);
    }

    @Test
    void theSameHmacForTheSameInputAndKey() {
        Map<String, Object> first = support.call(VaultOperation.HMAC, inputs("key", "kyc", "input", "same"), "hmac");
        Map<String, Object> second = support.call(VaultOperation.HMAC, inputs("key", "kyc", "input", "same"), "hmac");

        assertThat(first.get("hmac")).isEqualTo(second.get("hmac"));
    }

    @Test
    void aFailedDecryptBecomesAnIncidentWithoutThePlaintext() {
        String ciphertext = (String) encrypt("kyc", ID_NUMBER).get("ciphertext");
        String tampered = ciphertext.substring(0, ciphertext.length() - 4) + "AAAA";
        support.deploy(Processes.process("broken")
                .connector(
                        "vault-decrypt",
                        inputs("key", "kyc", "ciphertext", "${cipher}", "resultVariable", "plain"),
                        outputs(),
                        true,
                        null));

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("broken", Map.of("cipher", tampered));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        engine.getManagementService().setJobRetries(job.getId(), 1);
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .isInstanceOf(VaultApiException.class);

        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident.getIncidentMessage())
                .startsWith("Vault transit decrypt with key 'kyc' (connection 'default') failed with HTTP 400: ");
        assertNowhere(ID_NUMBER);
    }

    @Test
    void anUnknownKeyIsReportedWithStatusAndVaultsErrorText() {
        assertThatThrownBy(() -> support.call(
                        VaultOperation.DECRYPT,
                        inputs("key", "no-such-key", "ciphertext", "vault:v1:AAAA", "resultVariable", "p")))
                .isInstanceOfSatisfying(VaultApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getErrors()).isNotEmpty();
                })
                .hasMessageStartingWith(
                        "Vault transit decrypt with key 'no-such-key' (connection 'default') failed with HTTP 400: ");
    }

    @Test
    void aCiphertextThatNoStringVariableCanHoldFailsWithAnExplanation() {
        // 1470 characters: Vault's ciphertext is 9 + 4 * ceil((12 + 1470 + 16) / 3) = 2009 characters, over the limit
        // of 2000
        String longText = "x".repeat(1470);
        assertThatThrownBy(() ->
                        support.call(VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", longText), "ciphertext"))
                .isInstanceOf(VaultConnectorException.class)
                .hasMessageStartingWith("vault-encrypt: the result 'ciphertext' has 2009 characters, more than the"
                        + " string-variable-limit of 2000")
                .hasMessageNotContaining("xxxx");
        // 1458 characters give 1993 characters, within the limit (exact limit and limit + 1: VaultResultLimitTest)
        Map<String, Object> result =
                support.call(VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "x".repeat(1458)), "ciphertext");
        assertThat((String) result.get("ciphertext")).hasSize(1993);
    }

    @Test
    void inputsAreCheckedBeforeVaultIsCalled() {
        assertThatThrownBy(() ->
                        support.call(VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "x", "token", "t0p")))
                .isInstanceOf(VaultConnectorException.class)
                .hasMessage("vault-encrypt: input 'token' is not accepted: credentials, addresses and namespaces are"
                        + " configuration (operaton.extensions.connector.vault.connections.<name>.*), never call"
                        + " input; select the configuration with 'connection'")
                .hasMessageNotContaining("t0p");
        assertThatThrownBy(() ->
                        support.call(VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "x", "colour", "red")))
                .hasMessageStartingWith("vault-encrypt: unknown input 'colour'; known inputs: [connection, context,");
        assertThatThrownBy(() -> support.call(VaultOperation.ENCRYPT, inputs("key", "kyc")))
                .hasMessage("vault-encrypt: input 'plaintext' is required");
        assertThatThrownBy(() -> support.call(VaultOperation.ENCRYPT, inputs("key", "../sys", "plaintext", "x")))
                .hasMessage("vault-encrypt: input 'key' must consist of letters, digits, '_', '.' and '-' (at most"
                        + " 128, not '.' or '..')");
        assertThatThrownBy(() -> support.call(VaultOperation.ENCRYPT, inputs("key", ".", "plaintext", "x")))
                .hasMessageContaining("not '.' or '..'");
        assertThatThrownBy(() ->
                        support.call(VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "x", "keyVersion", "0")))
                .hasMessage("vault-encrypt: input 'keyVersion' must be between 1 and 1000000");
        assertThatThrownBy(() -> support.call(
                        VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "n0t base64!", "encoding", "base64")))
                .hasMessage("vault-encrypt: input 'plaintext' is not valid base64 (encoding base64)");
        assertThatThrownBy(() -> support.call(
                        VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "x", "encoding", "latin1")))
                .hasMessage("vault-encrypt: input 'encoding' must be one of [base64, utf-8]");
        assertThatThrownBy(() -> support.call(
                        VaultOperation.DECRYPT,
                        inputs("key", "kyc", "ciphertext", "secret-in-clear", "resultVariable", "p")))
                .hasMessage("vault-decrypt: input 'ciphertext' is not in Vault's form 'vault:v<version>:<base64>'");
        assertThatThrownBy(
                        () -> support.call(VaultOperation.DECRYPT, inputs("key", "kyc", "ciphertext", "vault:v1:AAAA")))
                .hasMessage("vault-decrypt: input 'resultVariable' is required (the name of the transient variable"
                        + " that receives the value)");
        assertThatThrownBy(() -> support.call(
                        VaultOperation.DECRYPT,
                        inputs("key", "kyc", "ciphertext", "vault:v1:AAAA", "resultVariable", "1x")))
                .hasMessage("vault-decrypt: input 'resultVariable' must be a variable name of letters, digits and '_'"
                        + " that does not start with a digit");
        assertThatThrownBy(() -> support.call(VaultOperation.VERIFY, inputs("key", "signing", "input", "x")))
                .hasMessage("vault-verify: give exactly one of the inputs 'signature' and 'hmac'");
        assertThatThrownBy(() -> support.call(
                        VaultOperation.VERIFY,
                        inputs("key", "kyc", "input", "x", "hmac", "vault:v1:AAAA", "signatureAlgorithm", "pss")))
                .hasMessage("vault-verify: input 'signatureAlgorithm' applies to 'signature' only");
        assertThatThrownBy(() -> support.call(
                        VaultOperation.SIGN, inputs("key", "rsa", "input", "x", "signatureAlgorithm", "md5")))
                .hasMessage("vault-sign: input 'signatureAlgorithm' must be one of [pkcs1v15, pss]");
        assertThatThrownBy(() -> support.call(VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", List.of("a"))))
                .hasMessage("vault-encrypt: input 'plaintext' must be text, was ArrayList");
        assertThatThrownBy(() -> support.call(
                        VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "x", "connection", "elsewhere")))
                .hasMessage("Unknown Vault connection (input 'connection'); configured: [default]");
    }

    @Test
    void aDecryptIntoTheNameOfAPersistedVariableFails() {
        String ciphertext = (String) encrypt("kyc", "value").get("ciphertext");
        support.deploy(Processes.process("clash")
                .connector(
                        "vault-decrypt",
                        inputs("key", "kyc", "ciphertext", ciphertext, "resultVariable", "existing"),
                        outputs()));

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("clash", Map.of("existing", "persisted value")))
                .isInstanceOf(VaultConnectorException.class)
                .hasMessageStartingWith("vault-decrypt: cannot set the transient variable 'existing' (a persisted"
                        + " variable of that name in the scope cannot become transient): ");
        assertNowhere("value\"");
    }

    @Test
    void theConnectorNeedsTheEngineContextForTransientVariables() {
        VaultRegistry registry = new VaultRegistry(Map.of("default", vault.rootConnection()), null);
        String ciphertext = (String) encrypt("kyc", "outside").get("ciphertext");

        assertThatThrownBy(() -> registry.execute(
                        VaultOperation.DECRYPT,
                        inputs("key", "kyc", "ciphertext", ciphertext, "resultVariable", "plain")))
                .isInstanceOf(VaultConnectorException.class)
                .hasMessage("vault-decrypt: the connector writes the transient variable 'plain' and must run inside a"
                        + " BPMN activity of a process engine");
    }

    private Map<String, Object> encrypt(String key, String plaintext) {
        return support.call(VaultOperation.ENCRYPT, inputs("key", key, "plaintext", plaintext), "ciphertext");
    }
}
