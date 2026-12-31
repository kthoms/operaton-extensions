/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The JSON reader and writer: lossless decimals, the nesting limit and messages that never quote the text. */
class JsonTest {

    @Test
    void decimalsKeepTheirDigitsAndIntegersStayIntegers() {
        Map<String, Object> value = Json.readObject("{\"amount\":49.90,\"count\":3,\"big\":12345678901234}");

        assertThat(value.get("amount")).isEqualTo(new BigDecimal("49.90"));
        assertThat(value.get("count")).isEqualTo(3);
        assertThat(value.get("big")).isEqualTo(12345678901234L);
        assertThat(Json.write(value)).isEqualTo("{\"amount\":49.90,\"count\":3,\"big\":12345678901234}");
    }

    @Test
    void nestingUpToTheLimitIsReadAndOneLevelMoreIsRefused() {
        String atLimit = "[".repeat(Json.MAX_DEPTH) + "]".repeat(Json.MAX_DEPTH);
        String over = "[".repeat(Json.MAX_DEPTH + 1) + "]".repeat(Json.MAX_DEPTH + 1);

        assertThat(Json.read(atLimit)).isInstanceOf(List.class);
        assertThatThrownBy(() -> Json.read(over))
                .isInstanceOf(ShopifyException.class)
                .hasMessageStartingWith("the JSON text is not valid");
    }

    @Test
    void malformedTextDuplicateKeysAndTrailingTokensFailWithoutQuotingTheText() {
        assertThatThrownBy(() -> Json.read("{\"email\":\"ada@example.com\""))
                .hasMessageNotContaining("ada@example.com")
                .hasNoCause();
        assertThatThrownBy(() -> Json.read("{\"a\":1,\"a\":2}")).hasMessageStartingWith("the JSON text is not valid");
        assertThatThrownBy(() -> Json.read("{} {}")).hasMessageStartingWith("the JSON text is not valid");
        assertThatThrownBy(() -> Json.read(" ")).hasMessage("the JSON text is empty");
        assertThatThrownBy(() -> Json.readObject("[1]")).hasMessage("the JSON text is not an object");
    }
}
