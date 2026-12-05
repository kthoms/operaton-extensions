/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.mongodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.mongodb.internal.BsonConverter;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bson.BsonArray;
import org.bson.BsonDecimal128;
import org.bson.BsonDocument;
import org.bson.BsonObjectId;
import org.bson.BsonString;
import org.bson.types.Decimal128;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;

class BsonConverterTest {

    private static BsonConverter.Parameters none() {
        return MongoParameters.resolver(Map.of());
    }

    @Test
    void parsesExtendedJson() {
        BsonDocument doc = BsonConverter.document(
                "d",
                "{\"_id\": {\"$oid\": \"64b64c0f9b1e8a0001a1b2c3\"}, \"at\": {\"$date\": \"2026-01-01T00:00:00Z\"},"
                        + " \"p\": {\"$numberDecimal\": \"1.10\"}}",
                none());

        assertThat(doc.get("_id")).isEqualTo(new BsonObjectId(new ObjectId("64b64c0f9b1e8a0001a1b2c3")));
        assertThat(doc.get("p")).isEqualTo(new BsonDecimal128(Decimal128.parse("1.10")));
        assertThat(BsonConverter.toJava(doc.get("at"))).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
    }

    @Test
    void bindsPlaceholdersAnywhereWithTypedValues() {
        BsonDocument doc = BsonConverter.document(
                "filter",
                "{\"a\": {\"$param\": \"x\"}, \"b\": [{\"$param\": \"y\"}, 2], \"c\": {\"d\": {\"$param\": \"z\"}}}",
                MongoParameters.resolver(Map.of(
                        "x", new BigDecimal("2.50"), "y", List.of("p", "q"), "z", LocalDateTime.of(2026, 1, 1, 0, 0))));

        assertThat(doc.get("a")).isEqualTo(new BsonDecimal128(Decimal128.parse("2.50")));
        assertThat(doc.getArray("b").get(0))
                .isEqualTo(new BsonArray(List.of(new BsonString("p"), new BsonString("q"))));
        assertThat(doc.getDocument("c").get("d").isDateTime()).isTrue();
    }

    @Test
    void aPlaceholderValueIsNotRescannedForPlaceholders() {
        BsonDocument doc = BsonConverter.document(
                "filter",
                "{\"a\": {\"$param\": \"x\"}}",
                MongoParameters.resolver(Map.of("x", "{\"$param\": \"y\"}", "y", "boom")));

        assertThat(doc.getString("a").getValue()).isEqualTo("{\"$param\": \"y\"}");
    }

    @Test
    void rejectsOperatorKeysInBoundValuesAtAnyDepth() {
        for (Object bad : List.of(Map.of("$ne", 1), Map.of("a", Map.of("$gt", 1)), List.of(Map.of("$where", "1")))) {
            assertThatThrownBy(() -> BsonConverter.document(
                            "filter", "{\"a\": {\"$param\": \"x\"}}", MongoParameters.resolver(Map.of("x", bad))))
                    .isInstanceOf(MongoConnectorException.class)
                    .hasMessageContaining("not accepted in bound values");
        }
    }

    private static final String MATCH_EXPR =
            "[{\"$match\": {\"$expr\": {\"$eq\": [\"$owner\", {\"$param\": \"x\"}]}}}]";

    @Test
    void aBoundTextStartingWithDollarIsRejectedInAnAggregationPipeline() {
        for (String text : List.of("$owner", "$$ROOT")) {
            assertThatThrownBy(() -> BsonConverter.documents(
                            "pipeline", MATCH_EXPR, MongoParameters.resolver(Map.of("x", text)), true))
                    .isInstanceOf(MongoConnectorException.class)
                    .hasMessageContaining("field path")
                    .hasMessageContaining("$literal");
        }
        // nested in a bound list or map as well
        assertThatThrownBy(() -> BsonConverter.documents(
                        "pipeline",
                        "[{\"$addFields\": {\"a\": {\"$param\": \"x\"}}}]",
                        MongoParameters.resolver(Map.of("x", Map.of("k", List.of("$owner")))),
                        true))
                .hasMessageContaining("field path");
    }

    @Test
    void aBoundTextStartingWithDollarIsRejectedBelowExprOfAFilterAndInAnUpdatePipeline() {
        assertThatThrownBy(() -> BsonConverter.document(
                        "filter",
                        "{\"$expr\": {\"$eq\": [\"$owner\", {\"$param\": \"x\"}]}}",
                        MongoParameters.resolver(Map.of("x", "$owner"))))
                .hasMessageContaining("field path");
        assertThatThrownBy(() -> BsonConverter.documents(
                        "update",
                        "[{\"$set\": {\"copy\": {\"$param\": \"x\"}}}]",
                        MongoParameters.resolver(Map.of("x", "$owner")),
                        true))
                .hasMessageContaining("field path");
    }

    @Test
    void literalBindsADollarTextAsAPlainValueAndOrdinaryTextIsAccepted() {
        BsonDocument stage = BsonConverter.documents(
                        "pipeline",
                        "[{\"$match\": {\"$expr\": {\"$eq\": [\"$owner\", {\"$literal\": {\"$param\": \"x\"}}]}}}]",
                        MongoParameters.resolver(Map.of("x", "$owner")),
                        true)
                .get(0);
        assertThat(stage.toJson()).contains("{\"$literal\": \"$owner\"}");

        assertThat(BsonConverter.documents(
                        "pipeline", MATCH_EXPR, MongoParameters.resolver(Map.of("x", "alice")), true))
                .hasSize(1);
    }

    @Test
    void aDollarTextIsPlainDataOutsideAggregationExpressions() {
        // a filter outside $expr, a $match outside $expr, an insert document, a classic update
        Map<String, Object> p = Map.of("x", "$owner");
        assertThat(BsonConverter.document("filter", "{\"owner\": {\"$param\": \"x\"}}", MongoParameters.resolver(p))
                        .getString("owner")
                        .getValue())
                .isEqualTo("$owner");
        assertThat(BsonConverter.documents(
                        "pipeline",
                        "[{\"$match\": {\"owner\": {\"$param\": \"x\"}}}]",
                        MongoParameters.resolver(p),
                        true))
                .hasSize(1);
        assertThat(BsonConverter.document(
                        "update", "{\"$set\": {\"owner\": {\"$param\": \"x\"}}}", MongoParameters.resolver(p)))
                .isNotNull();
    }

    @Test
    void aBsonValueBoundAsAParameterIsScreenedForOperatorKeys() {
        BsonDocument bad = new BsonDocument("$ne", new BsonString("x"));

        assertThatThrownBy(() -> BsonConverter.document(
                        "filter", "{\"a\": {\"$param\": \"x\"}}", MongoParameters.resolver(Map.of("x", bad))))
                .hasMessageContaining("not accepted in bound values");
    }

    @Test
    void serverSideJavaScriptAndWriteStagesAreFoundAtAnyDepth() {
        for (String key : List.of("$where", "$function", "$accumulator")) {
            BsonDocument nested = BsonDocument.parse("{\"a\": [{\"b\": {\"" + key + "\": 1}}]}");
            assertThatThrownBy(() -> BsonConverter.rejectServerSideJavaScript("filter", nested))
                    .isInstanceOf(MongoConnectorException.class)
                    .hasMessageContaining("'filter' uses '" + key + "'");
        }
        for (String key : List.of("$out", "$merge")) {
            BsonDocument stage = BsonDocument.parse("{\"" + key + "\": \"c\"}");
            assertThatThrownBy(() -> BsonConverter.rejectWriteStages("pipeline", stage))
                    .hasMessageContaining("'pipeline' uses '" + key + "'");
        }
        BsonConverter.rejectServerSideJavaScript("filter", BsonDocument.parse("{\"a\": {\"$gt\": 1}}"));
        BsonConverter.rejectWriteStages("pipeline", BsonDocument.parse("{\"$match\": {\"a\": 1}}"));
    }

    @Test
    void onlyTheStandardUuidSubtypeBecomesAUuid() {
        UUID uuid = UUID.randomUUID();

        assertThat(BsonConverter.toJava(new org.bson.BsonBinary(uuid))).isEqualTo(uuid);
        byte[] legacy = new byte[16];
        assertThat(BsonConverter.toJava(new org.bson.BsonBinary(org.bson.BsonBinarySubType.UUID_LEGACY, legacy)))
                .isEqualTo(legacy);
    }

    @Test
    void anOidMapBecomesAnObjectIdAndAnInvalidOneFails() {
        BsonDocument doc = BsonConverter.document(
                "f",
                "{\"_id\": {\"$param\": \"id\"}}",
                MongoParameters.resolver(Map.of("id", Map.of("$oid", "64b64c0f9b1e8a0001a1b2c3"))));
        assertThat(doc.get("_id")).isInstanceOf(BsonObjectId.class);

        assertThatThrownBy(() -> BsonConverter.document(
                        "f",
                        "{\"_id\": {\"$param\": \"id\"}}",
                        MongoParameters.resolver(Map.of("id", Map.of("$oid", "nope")))))
                .hasMessageContaining("24 character hex");
    }

    @Test
    void aMapOrListInputIsConvertedWithoutScreeningItsOwnOperators() {
        BsonDocument doc = BsonConverter.document("f", Map.of("age", Map.of("$gt", 1)), none());

        assertThat(doc.getDocument("age").getInt32("$gt").getValue()).isEqualTo(1);
        assertThat(BsonConverter.documents("p", List.of(Map.of("a", 1), Map.of("b", 2)), none()))
                .hasSize(2);
    }

    @Test
    void parseErrorKeepsTheOffendingTextOutOfTheMessage() {
        var text = "{\"secret\": hunter2}";
        // precondition: the parser's own message quotes the offending token, so this test can fail
        assertThatThrownBy(() -> org.bson.Document.parse(text))
                .isInstanceOf(org.bson.json.JsonParseException.class)
                .hasMessageContaining("hunter2");

        assertThatThrownBy(() -> BsonConverter.document("filter", text, none()))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessage("'filter' is not valid MongoDB JSON (JsonParseException)")
                .hasNoCause();
    }

    @Test
    void failsLoudlyOnBadInput() {
        assertThatThrownBy(() -> BsonConverter.document("f", null, none())).hasMessageContaining("'f' is required");
        assertThatThrownBy(() -> BsonConverter.document("f", 42, none())).hasMessageContaining("java.lang.Integer");
        assertThatThrownBy(() -> BsonConverter.document("f", "[1]", none()))
                .hasMessageContaining("not valid MongoDB JSON");
        assertThatThrownBy(() -> BsonConverter.documents("p", "[1, 2]", none())).hasMessageContaining("only documents");
        assertThatThrownBy(() -> BsonConverter.documents("p", "{}", none()))
                .hasMessageContaining("not valid MongoDB JSON");
        assertThatThrownBy(() -> BsonConverter.document("f", "{\"a\": {\"$param\": 5}}", none()))
                .hasMessageContaining("parameter name as string");
        assertThatThrownBy(() -> BsonConverter.fromJava("v", new Object(), false))
                .hasMessageContaining("Cannot convert java.lang.Object");
    }

    @Test
    void convertsBsonToPlainJava() {
        UUID uuid = UUID.randomUUID();
        BsonDocument doc = BsonConverter.document(
                "d",
                Map.of(
                        "u",
                        uuid,
                        "n",
                        1L,
                        "s",
                        "x",
                        "l",
                        List.of(1, 2),
                        "nil",
                        BsonConverter.fromJava("x", null, false)),
                none());

        Map<String, Object> java = BsonConverter.toJava(doc);

        assertThat(java).containsEntry("u", uuid).containsEntry("n", 1L).containsEntry("s", "x");
        assertThat(java.get("l")).isEqualTo(List.of(1, 2));
        assertThat(java).containsEntry("nil", null);
    }

    @Test
    void refusesBsonValuesThatNeedNoMappingToAVariable() {
        assertThatThrownBy(() -> BsonConverter.toJava(new org.bson.BsonMinKey()))
                .hasMessageContaining("cannot be mapped to a process variable");
        assertThatThrownBy(() -> BsonConverter.toJava(new BsonDecimal128(Decimal128.POSITIVE_INFINITY)))
                .hasMessageContaining("BigDecimal cannot hold");
    }

    @Test
    void recognisesArrays() {
        assertThat(BsonConverter.isArray(" [{}]")).isTrue();
        assertThat(BsonConverter.isArray("{}")).isFalse();
        assertThat(BsonConverter.isArray(List.of())).isTrue();
        assertThat(BsonConverter.isArray(Map.of())).isFalse();
    }
}
