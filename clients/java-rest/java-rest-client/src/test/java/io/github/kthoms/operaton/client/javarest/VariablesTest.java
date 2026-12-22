/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.client.javarest.api.ProcessDefinitionApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessInstanceApi;
import io.github.kthoms.operaton.client.javarest.model.StartProcessInstanceDto;
import io.github.kthoms.operaton.client.javarest.model.VariableValueDto;
import java.math.BigInteger;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A variable's value keeps its type and precision in both directions (CLI-11). */
class VariablesTest {

    private StubServer stub;

    @BeforeEach
    void start() {
        stub = new StubServer();
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    private Map<String, VariableValueDto> variablesAnswered(String json) throws Exception {
        stub.answering(StubServer.Response.json(200, json));
        return new ProcessInstanceApi(stub.apiClient()).getProcessInstanceVariables("p1", true);
    }

    @Test
    void valuesOfEveryPrimitiveTypeKeepTheirJavaType() throws Exception {
        Map<String, VariableValueDto> variables = variablesAnswered("{"
                + "\"s\":{\"type\":\"String\",\"value\":\"text\"},"
                + "\"i\":{\"type\":\"Integer\",\"value\":2147483647},"
                + "\"l\":{\"type\":\"Long\",\"value\":9007199254740993},"
                + "\"big\":{\"type\":\"Long\",\"value\":9223372036854775807},"
                + "\"d\":{\"type\":\"Double\",\"value\":1.5},"
                + "\"b\":{\"type\":\"Boolean\",\"value\":true},"
                + "\"n\":{\"type\":\"Null\",\"value\":null}"
                + "}");

        assertThat(variables.get("s").getValue()).isEqualTo("text");
        assertThat(variables.get("i").getValue()).isEqualTo(2147483647);
        assertThat(variables.get("l").getValue()).isEqualTo(9007199254740993L);
        assertThat(variables.get("big").getValue()).isEqualTo(Long.MAX_VALUE);
        assertThat(variables.get("d").getValue()).isEqualTo(1.5d);
        assertThat(variables.get("b").getValue()).isEqualTo(true);
        assertThat(variables.get("n").getValue()).isNull();
        assertThat(variables.get("n").getType()).isEqualTo("Null");
    }

    @Test
    void aNumberBeyondTheLongRangeIsABigIntegerNotALossyDouble() throws Exception {
        Map<String, VariableValueDto> variables =
                variablesAnswered("{\"x\":{\"type\":\"Long\",\"value\":92233720368547758070}}");

        assertThat(variables.get("x").getValue()).isEqualTo(new BigInteger("92233720368547758070"));
    }

    @Test
    void aStringThatLooksLikeADateStaysAString() throws Exception {
        Map<String, VariableValueDto> variables = variablesAnswered("{"
                + "\"a\":{\"type\":\"String\",\"value\":\"2030-01-23T13:42:42.000+0200\"},"
                + "\"b\":{\"type\":\"String\",\"value\":\"2030-01-23\"},"
                + "\"c\":{\"type\":\"String\",\"value\":\"2030-01-23T13:42:42Z\"}"
                + "}");

        assertThat(variables.get("a").getValue()).isEqualTo("2030-01-23T13:42:42.000+0200");
        assertThat(variables.get("b").getValue()).isEqualTo("2030-01-23");
        assertThat(variables.get("c").getValue()).isEqualTo("2030-01-23T13:42:42Z");
    }

    @Test
    void theTextOfAJsonOrObjectVariableIsNotParsed() throws Exception {
        Map<String, VariableValueDto> variables = variablesAnswered("{"
                + "\"j\":{\"type\":\"Json\",\"value\":\"{\\\"a\\\": 1,  \\\"b\\\":[true]}\",\"valueInfo\":{}},"
                + "\"o\":{\"type\":\"Object\",\"value\":\"<xml/>\",\"valueInfo\":{\"objectTypeName\":\"x.Y\","
                + "\"serializationDataFormat\":\"application/xml\"}}"
                + "}");

        assertThat(variables.get("j").getValue()).isEqualTo("{\"a\": 1,  \"b\":[true]}");
        assertThat(variables.get("o").getValue()).isEqualTo("<xml/>");
        assertThat(variables.get("o").getValueInfo()).containsEntry("objectTypeName", "x.Y");
    }

    @Test
    void valuesAreSentWithTheirTypeAndPrecisionAndANullIsSentAsNull() throws Exception {
        stub.answering(StubServer.Response.json(200, "{\"id\":\"p1\"}"));
        Map<String, VariableValueDto> variables = new java.util.LinkedHashMap<>();
        variables.put(
                "s",
                new VariableValueDto().value("2030-01-23T13:42:42.000+0200").type("String"));
        variables.put("l", new VariableValueDto().value(9007199254740993L).type("Long"));
        variables.put("d", new VariableValueDto().value(0.1d).type("Double"));
        variables.put("b", new VariableValueDto().value(false).type("Boolean"));
        variables.put("n", new VariableValueDto().value(null).type("Null"));
        variables.put("j", new VariableValueDto().value("{\"a\":1}").type("Json"));

        new ProcessDefinitionApi(stub.apiClient())
                .startProcessInstanceByKey(ProcessDefinitionApi.APIStartProcessInstanceByKeyRequest.newBuilder()
                        .key("k")
                        .startProcessInstanceDto(new StartProcessInstanceDto()
                                .variables(variables)
                                .businessKey("b1"))
                        .build());

        JsonNode sent = new ObjectMapper().readTree(stub.last().body()).get("variables");
        assertThat(sent.get("s").get("value").asText()).isEqualTo("2030-01-23T13:42:42.000+0200");
        assertThat(sent.get("l").get("value").isLong()).isTrue();
        assertThat(sent.get("l").get("value").asLong()).isEqualTo(9007199254740993L);
        assertThat(sent.get("d").get("value").isDouble()).isTrue();
        assertThat(sent.get("d").get("value").asDouble()).isEqualTo(0.1d);
        assertThat(sent.get("b").get("value").isBoolean()).isTrue();
        assertThat(sent.get("n").has("value")).as("a null value is present").isTrue();
        assertThat(sent.get("n").get("value").isNull()).isTrue();
        assertThat(sent.get("j").get("value").isTextual())
                .as("Json value is sent as text")
                .isTrue();
        assertThat(sent.get("j").get("value").asText()).isEqualTo("{\"a\":1}");
        assertThat(sent.get("s").get("type").asText()).isEqualTo("String");
    }
}
