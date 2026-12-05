/*
 * Modifications Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported from https://github.com/camunda-community-hub/camunda-dmn-xlsx (Apache-2.0)
 */

package io.github.kthoms.operaton.plugin.dmnxlsx;

import io.github.kthoms.operaton.plugin.dmnxlsx.converter.ConversionOptions;
import io.github.kthoms.operaton.plugin.dmnxlsx.converter.Layout;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

/**
 * Per-workbook settings from a YAML file deployed next to the workbook ({@code <workbook>.yaml}),
 * applied on top of the plugin's defaults. Keys: {@code layout} (simple, static, advanced), {@code
 * inputs} and {@code outputs} (column letters, imply layout static), {@code historyTimeToLive},
 * {@code sheet}, {@code decisionId}. Unknown keys fail the deployment.
 */
final class SidecarSettings {

    private static final Set<String> KEYS =
            Set.of("layout", "inputs", "outputs", "historyTimeToLive", "sheet", "decisionId");

    private SidecarSettings() {}

    static ConversionOptions apply(byte[] yamlBytes, ConversionOptions defaults) {
        Object loaded;
        try {
            loaded = new Yaml(new SafeConstructor(new LoaderOptions())).load(new ByteArrayInputStream(yamlBytes));
        } catch (YAMLException e) {
            throw new IllegalArgumentException("not valid YAML: " + e.getMessage(), e);
        }
        if (loaded == null) {
            return defaults;
        }
        if (!(loaded instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("expected a YAML mapping with the keys " + KEYS);
        }
        for (Object key : map.keySet()) {
            if (!KEYS.contains(String.valueOf(key))) {
                throw new IllegalArgumentException("unknown key '" + key + "', allowed keys: " + KEYS);
            }
        }
        ConversionOptions options = defaults;
        if (map.containsKey("historyTimeToLive")) {
            options = options.withHistoryTimeToLive(historyTimeToLive(map));
        }
        if (map.containsKey("sheet")) {
            options = options.withSheet(text(map, "sheet"));
        }
        if (map.containsKey("decisionId")) {
            options = options.withDecisionId(text(map, "decisionId"));
        }
        boolean hasColumns = map.containsKey("inputs") || map.containsKey("outputs");
        Layout layout = map.containsKey("layout") ? layout(text(map, "layout")) : null;
        if (layout == null && hasColumns) {
            layout = Layout.STATIC;
        }
        if (layout == null) {
            return options;
        }
        if (layout != Layout.STATIC) {
            if (hasColumns) {
                throw new IllegalArgumentException("inputs and outputs require layout static, not " + layout);
            }
            return options.withLayout(layout);
        }
        return options.withColumns(columns(map, "inputs"), columns(map, "outputs"));
    }

    private static Layout layout(String name) {
        try {
            return Layout.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("layout must be simple, static or advanced, not '" + name + "'", e);
        }
    }

    /** YAML 1.1 reads {@code No} as a boolean and {@code 2026-01-01} as a date, so only text is accepted. */
    private static String text(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value instanceof Map || value instanceof List) {
            throw new IllegalArgumentException("'" + key + "' must be a single value");
        }
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(
                    "'" + key + "' must be quoted text, for example " + key + ": 'value', not " + value);
        }
        return text;
    }

    private static String historyTimeToLive(Map<?, ?> map) {
        Object value = map.get("historyTimeToLive");
        if (value == null) {
            return "";
        }
        if (value instanceof Map || value instanceof List) {
            throw new IllegalArgumentException("'historyTimeToLive' must be a single value");
        }
        if (value instanceof String || value instanceof Integer || value instanceof Long) {
            return String.valueOf(value);
        }
        throw new IllegalArgumentException(
                "'historyTimeToLive' must be an ISO-8601 duration, a number of days or empty, not " + value);
    }

    private static Set<String> columns(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value == null) {
            return Set.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new IllegalArgumentException(
                    "'" + key + "' must be a list of column letters, for example ['A', 'B']");
        }
        List<String> letters = new ArrayList<>();
        for (Object item : list) {
            letters.add(String.valueOf(item));
        }
        return new LinkedHashSet<>(letters);
    }
}
