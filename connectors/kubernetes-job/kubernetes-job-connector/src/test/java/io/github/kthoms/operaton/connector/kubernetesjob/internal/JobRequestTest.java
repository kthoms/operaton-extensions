/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobConfig;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobRefusedException;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobSettings;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class JobRequestTest {

    private static final KubernetesJobSettings SETTINGS = settings();

    private static KubernetesJobSettings settings() {
        KubernetesJobConfig config = new KubernetesJobConfig();
        config.setAllowedNamespaces(List.of("batch", "reports"));
        config.setDefaultNamespace("batch");
        config.setAllowedImages(List.of("registry\\.example\\.com/batch/[a-z-]+:[0-9.]+", "busybox:.*"));
        config.setAllowedEnvNames(List.of("CUSTOMER_FILE", "DB_PASSWORD"));
        config.setAllowedSecrets(List.of("customer-db"));
        return config.resolve();
    }

    private static Map<String, Object> call(Object... keysAndValues) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("image", "busybox:1.37.0");
        for (int i = 0; i < keysAndValues.length; i += 2) {
            variables.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return variables;
    }

    private static void refused(Map<String, Object> variables, String message) {
        assertThatThrownBy(() -> JobRequest.parse(variables, SETTINGS))
                .isInstanceOf(KubernetesJobRefusedException.class)
                .hasMessageContaining(message);
    }

    @Test
    void aMinimalCallGetsTheConfiguredDefaults() {
        JobRequest request = JobRequest.parse(call(), SETTINGS);

        assertThat(request.image()).isEqualTo("busybox:1.37.0");
        assertThat(request.namespace()).isEqualTo("batch");
        assertThat(request.command()).isNull();
        assertThat(request.args()).isNull();
        assertThat(request.env()).isEmpty();
        assertThat(request.cpuLimit().toString()).isEqualTo("500m");
        assertThat(request.memoryLimit().toString()).isEqualTo("512Mi");
        assertThat(request.activeDeadlineSeconds()).isEqualTo(3600);
        assertThat(request.backoffLimit()).isZero();
        assertThat(request.onFailure()).isEqualTo(JobRequest.OnFailure.FAIL);
        assertThat(request.errorCode()).isEqualTo("KUBERNETES_JOB_FAILED");
        assertThat(request.cleanup()).isEqualTo(JobRequest.Cleanup.ALWAYS);
        assertThat(request.logTailLines()).isEqualTo(100);
        assertThat(request.logTailChars()).isEqualTo(2000);
        assertThat(request.resultPrefix()).isEqualTo("kubernetesJob");
    }

    @Test
    void everyParameterIsRead() {
        JobRequest request = JobRequest.parse(
                call(
                        "image", "registry.example.com/batch/file-processor:1.4",
                        "namespace", "reports",
                        "command", List.of("/bin/process"),
                        "args", List.of("--file", "a.csv"),
                        "env", Map.of("CUSTOMER_FILE", "a.csv"),
                        "secretEnv", Map.of("DB_PASSWORD", "customer-db:password"),
                        "cpuLimit", "1",
                        "memoryLimit", "1Gi",
                        "activeDeadlineSeconds", 120L,
                        "backoffLimit", 2,
                        "onFailure", "bpmn-error",
                        "errorCode", "FILE_FAILED",
                        "cleanup", "on-success",
                        "logTailLines", 10,
                        "logTailChars", "500",
                        "resultPrefix", "fileJob"),
                SETTINGS);

        assertThat(request.image()).isEqualTo("registry.example.com/batch/file-processor:1.4");
        assertThat(request.namespace()).isEqualTo("reports");
        assertThat(request.command()).containsExactly("/bin/process");
        assertThat(request.args()).containsExactly("--file", "a.csv");
        assertThat(request.env()).containsExactly(Map.entry("CUSTOMER_FILE", "a.csv"));
        assertThat(request.secretEnv())
                .containsExactly(Map.entry("DB_PASSWORD", new JobRequest.SecretRef("customer-db", "password")));
        assertThat(request.cpuLimit().toString()).isEqualTo("1");
        assertThat(request.memoryLimit().toString()).isEqualTo("1Gi");
        assertThat(request.activeDeadlineSeconds()).isEqualTo(120);
        assertThat(request.backoffLimit()).isEqualTo(2);
        assertThat(request.onFailure()).isEqualTo(JobRequest.OnFailure.BPMN_ERROR);
        assertThat(request.errorCode()).isEqualTo("FILE_FAILED");
        assertThat(request.cleanup()).isEqualTo(JobRequest.Cleanup.ON_SUCCESS);
        assertThat(request.logTailLines()).isEqualTo(10);
        assertThat(request.logTailChars()).isEqualTo(500);
        assertThat(request.resultPrefix()).isEqualTo("fileJob");
    }

    @Test
    void theImageMustMatchTheAllowListCompletely() {
        refused(call("image", "alpine:3"), "image 'alpine:3' is not allowed");
        refused(call("image", "evil.example.com/registry.example.com/batch/x:1"), "is not allowed");
        refused(
                call("image", "registry.example.com/batch/x:1.0 --privileged"),
                "printable ASCII characters without whitespace");
    }

    @Test
    void anImageWithAnyNonAsciiOrControlCharacterIsRefusedNotLeftToTheApiServer() {
        // U+00A0 no-break space, U+2007 figure space, U+202F narrow no-break space, a tab, a NUL, an e acute;
        // String.trim
        // strips a leading or trailing tab and NUL, so they are tested inside the reference
        for (String intruder : List.of("\u00a0", "\u2007", "\u202f", "\t", "\u0000", "\u00e9")) {
            refused(call("image", "busybox:1" + intruder + ".0"), "printable ASCII characters without whitespace");
        }
        for (String trailing : List.of("\u00a0", "\u2007", "\u202f", "\u00e9")) {
            refused(call("image", "busybox:1" + trailing), "printable ASCII characters without whitespace");
        }
    }

    @Test
    void anImageIsRequired() {
        Map<String, Object> variables = call();
        variables.remove("image");
        refused(variables, "parameter 'image' is required");
    }

    @Test
    void theNamespaceMustBeAllowed() {
        refused(call("namespace", "kube-system"), "namespace 'kube-system' is not allowed; allowed: [batch, reports]");
    }

    @Test
    void environmentVariablesAreCheckedByNameAndSecretsByReference() {
        refused(call("env", Map.of("PATH", "/x")), "environment variable 'PATH' is not allowed");
        refused(call("env", Map.of("1X", "x")), "'1X' is not a valid environment variable name");
        refused(call("secretEnv", Map.of("DB_PASSWORD", "other:password")), "Secret 'other', which is not allowed");
        refused(
                call("secretEnv", Map.of("DB_PASSWORD", "customer-db")),
                "must reference a Secret key as '<secret>:<key>'");
        refused(call("secretEnv", Map.of("DB_PASSWORD", "customer-db:bad key")), "invalid key 'bad key'");
        refused(
                call("env", Map.of("DB_PASSWORD", "x"), "secretEnv", Map.of("DB_PASSWORD", "customer-db:password")),
                "'DB_PASSWORD' is set in both 'env' and 'secretEnv'");
    }

    @Test
    void aSecretReferenceNeverEchoesItsValueInTheRefusal() {
        assertThatThrownBy(() -> JobRequest.parse(call("secretEnv", Map.of("DB_PASSWORD", "hunter2")), SETTINGS))
                .hasMessageContaining("the value is not shown")
                .hasMessageNotContaining("hunter2");
    }

    @ParameterizedTest
    @CsvSource({
        "cpuLimit,2,true",
        "cpuLimit,2001m,false",
        "cpuLimit,0,false",
        "cpuLimit,-1,false",
        "memoryLimit,2Gi,true",
        "memoryLimit,2049Mi,false",
        "memoryLimit,2147483649,false",
        "memoryLimit,2147483648,true"
    })
    void resourceLimitsAreCheckedAtTheBoundary(String parameter, String value, boolean accepted) {
        if (accepted) {
            assertThat(JobRequest.parse(call(parameter, value), SETTINGS)).isNotNull();
        } else {
            assertThatThrownBy(() -> JobRequest.parse(call(parameter, value), SETTINGS))
                    .isInstanceOf(KubernetesJobRefusedException.class)
                    .hasMessageContaining("parameter '" + parameter + "'");
        }
    }

    @Test
    void aMalformedQuantityIsRefused() {
        refused(call("cpuLimit", "lots"), "parameter 'cpuLimit' is 'lots', not a Kubernetes quantity");
    }

    @ParameterizedTest
    @CsvSource({
        "activeDeadlineSeconds,0,false",
        "activeDeadlineSeconds,1,true",
        "activeDeadlineSeconds,21600,true",
        "activeDeadlineSeconds,21601,false",
        "backoffLimit,-1,false",
        "backoffLimit,0,true",
        "backoffLimit,3,true",
        "backoffLimit,4,false",
        "logTailLines,-1,false",
        "logTailLines,0,true",
        "logTailLines,1000,true",
        "logTailLines,1001,false",
        "logTailChars,0,false",
        "logTailChars,1,true",
        "logTailChars,65536,true",
        "logTailChars,65537,false"
    })
    void numbersAreCheckedAtTheBoundary(String parameter, long value, boolean accepted) {
        if (accepted) {
            assertThat(JobRequest.parse(call(parameter, value), SETTINGS)).isNotNull();
        } else {
            assertThatThrownBy(() -> JobRequest.parse(call(parameter, value), SETTINGS))
                    .isInstanceOf(KubernetesJobRefusedException.class)
                    .hasMessageContaining("parameter '" + parameter + "' is " + value);
        }
    }

    @Test
    void typesAreChecked() {
        refused(call("activeDeadlineSeconds", 1.5), "must be a whole number, but is a Double");
        refused(call("activeDeadlineSeconds", "soon"), "'soon', not a whole number");
        refused(call("command", "sh -c"), "must be a list of text");
        refused(call("command", List.of(1)), "must contain only text entries");
        refused(call("command", List.of()), "is an empty list");
        refused(call("env", "A=B"), "must be a map");
        refused(call("env", Map.of("CUSTOMER_FILE", List.of())), "must map names to text, number or boolean values");
        refused(call("namespace", 7), "must be text, but is a Integer");
    }

    @Test
    void enumeratedParametersRejectOtherValues() {
        refused(call("onFailure", "ignore"), "parameter 'onFailure' is 'ignore'; allowed: fail, bpmn-error");
        refused(call("cleanup", "sometimes"), "parameter 'cleanup' is 'sometimes'; allowed: always, on-success, never");
        refused(call("errorCode", "X"), "parameter 'errorCode' needs onFailure=bpmn-error");
        refused(call("resultPrefix", "1bad"), "parameter 'resultPrefix' is '1bad'");
    }

    @ParameterizedTest
    @CsvSource({
        "image",
        "namespace",
        "cpuLimit",
        "memoryLimit",
        "onFailure",
        "cleanup",
        "resultPrefix",
        "activeDeadlineSeconds"
    })
    void aBlankTextParameterIsRefusedNotTurnedIntoItsDefault(String parameter) {
        refused(call(parameter, ""), "parameter '" + parameter + "' is blank; leave it unset to use its default");
        refused(call(parameter, "   "), "parameter '" + parameter + "'");
    }

    @Test
    void aBlankErrorCodeIsRefused() {
        refused(call("onFailure", "bpmn-error", "errorCode", " "), "parameter 'errorCode' is blank");
    }

    @Test
    void whenTheLogIsSwitchedOffNoCallReadsOne() {
        KubernetesJobConfig config = new KubernetesJobConfig();
        config.setAllowedNamespaces(List.of("batch"));
        config.setAllowedImages(List.of("busybox:.*"));
        config.setMaxLogTailLines(0);
        config.setDefaultLogTailLines(0);
        KubernetesJobSettings off = config.resolve();

        assertThat(JobRequest.parse(call(), off).logTailLines()).isZero();
        assertThat(JobRequest.parse(call("logTailLines", 0), off).logTailLines())
                .isZero();
        assertThatThrownBy(() -> JobRequest.parse(call("logTailLines", 1), off))
                .isInstanceOf(KubernetesJobRefusedException.class)
                .hasMessageContaining("parameter 'logTailLines' is 1; allowed: 0 (no log) to 0 (max-log-tail-lines)");
    }

    @Test
    void anUnsetParameterStillGetsItsDefault() {
        Map<String, Object> variables = call("namespace", null, "onFailure", null, "cleanup", null);

        JobRequest request = JobRequest.parse(variables, SETTINGS);

        assertThat(request.namespace()).isEqualTo("batch");
        assertThat(request.onFailure()).isEqualTo(JobRequest.OnFailure.FAIL);
        assertThat(request.cleanup()).isEqualTo(JobRequest.Cleanup.ALWAYS);
    }

    @Test
    void theEnginesOwnMultiInstanceVariablesAreNotParametersAndAreNotRefused() {
        JobRequest.requireKnownNames(
                List.of("image", "loopCounter", "nrOfInstances", "nrOfActiveInstances", "nrOfCompletedInstances"));

        refused(call("loopCounters", 1), "unknown parameter(s) [loopCounters]");
        assertThatThrownBy(() -> JobRequest.requireKnownNames(List.of("image", "loopCounter", "imge")))
                .isInstanceOf(KubernetesJobRefusedException.class)
                .hasMessageContaining("unknown parameter(s) [imge]");
    }

    @Test
    void unknownParametersAreRefusedByName() {
        refused(call("privileged", true, "hostNetwork", "yes"), "unknown parameter(s) [hostNetwork, privileged]");
        refused(call("token", "abc"), "unknown parameter(s) [token]");
    }
}
