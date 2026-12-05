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

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

class MongoResultsTest {

    private static final Map<String, Object> A = Map.of("a", 1);
    private static final Map<String, Object> B = Map.of("b", 2);

    private static MongoResults.Fetched fetched(boolean more, Map<String, Object>... documents) {
        return new MongoResults.Fetched(List.of(documents), more);
    }

    private static MongoResults.Shaped list(MongoResults.Fetched f, boolean truncate, int limit) {
        return MongoResults.shape(f, ResultFormat.LIST, truncate, false, null, false, true, limit);
    }

    private static MongoResults.Shaped single(MongoResults.Fetched f, boolean allowEmpty, String code) {
        return MongoResults.shape(f, ResultFormat.SINGLE_DOCUMENT, false, allowEmpty, code, false, true, 1);
    }

    @Test
    void listKeepsDocumentsAndFlagsTruncation() {
        assertThat(list(fetched(false, A, B), false, 5).value()).isEqualTo(List.of(A, B));
        MongoResults.Shaped cut = list(fetched(true, A, B), true, 2);
        assertThat(cut.truncated()).isTrue();
        assertThat(cut.count()).isEqualTo(2);
        assertThatThrownBy(() -> list(fetched(true, A, B), false, 2)).hasMessageContaining("more than 2");
    }

    @Test
    void emptyListIsAnEmptyList() {
        assertThat(list(fetched(false), false, 5).value()).isEqualTo(List.of());
    }

    @Test
    void singleDocumentRules() {
        assertThat(single(fetched(false, A), false, null).value()).isEqualTo(A);
        assertThatThrownBy(() -> single(fetched(true, A), false, null)).hasMessageContaining("more than one");
        assertThatThrownBy(() -> single(fetched(false), false, null)).hasMessageContaining("allowEmpty");
        assertThat(single(fetched(false), true, null).value()).isNull();
        assertThatThrownBy(() -> single(fetched(false), true, "GONE"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("GONE"));
    }

    @Test
    void anErrorCodeAppliesToListsToo() {
        assertThatThrownBy(() ->
                        MongoResults.shape(fetched(false), ResultFormat.LIST, false, false, "GONE", false, true, 5))
                .isInstanceOf(BpmnError.class);
    }

    @Test
    void parsesResultFormatsAndRefusesUnknownOnes() {
        assertThat(ResultFormat.parse("single-document")).isEqualTo(ResultFormat.SINGLE_DOCUMENT);
        assertThat(ResultFormat.parse(ResultFormat.LIST)).isEqualTo(ResultFormat.LIST);
        assertThatThrownBy(() -> ResultFormat.parse("ROW")).hasMessageContaining("Unknown resultFormat 'ROW'");
    }
}
