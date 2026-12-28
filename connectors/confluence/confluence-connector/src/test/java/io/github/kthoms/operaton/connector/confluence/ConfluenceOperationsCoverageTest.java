/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.confluence.delegate.AbstractConfluenceDelegate;
import io.github.kthoms.operaton.connector.confluence.internal.ConfluenceAction;
import io.github.kthoms.operaton.connector.confluence.internal.ConfluenceParams;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;

/**
 * Class-level guard for the operations: whatever operation exists is registered with the Connect
 * SPI, has a delegate and is documented, parameter by parameter. A new {@link ConfluenceAction} that
 * misses one of these fails here, not in a user's process.
 */
class ConfluenceOperationsCoverageTest {

    private static final Path README = Path.of("..", "README.md");

    private static String camel(ConfluenceAction action) {
        return Arrays.stream(action.name().split("_"))
                .map(part -> part.charAt(0) + part.substring(1).toLowerCase(Locale.ROOT))
                .collect(Collectors.joining());
    }

    @ParameterizedTest
    @EnumSource(ConfluenceAction.class)
    void everyOperationIsRegisteredWithTheConnectSpiUnderItsId(ConfluenceAction action) {
        Connector<?> connector = Connectors.getConnector(action.id());

        assertThat(connector).isNotNull();
        assertThat(connector.getId()).isEqualTo(action.id());
    }

    @ParameterizedTest
    @EnumSource(ConfluenceAction.class)
    void everyOperationHasADelegateThatBothConstructorsCanCreate(ConfluenceAction action) throws Exception {
        Class<?> type =
                Class.forName("io.github.kthoms.operaton.connector.confluence.delegate." + camel(action) + "Delegate");

        assertThat(AbstractConfluenceDelegate.class).isAssignableFrom(type);
        assertThat(type.getConstructor().newInstance()).isNotNull();
    }

    @ParameterizedTest
    @EnumSource(ConfluenceAction.class)
    void theReadmeDocumentsTheOperationAndEveryOneOfItsParameters(ConfluenceAction action) throws IOException {
        String readme = Files.readString(README);

        assertThat(readme).contains("`" + action.id() + "`");
        List<String> undocumented = action.parameters().stream()
                .filter(parameter -> !readme.contains("`" + parameter + "`"))
                .toList();
        assertThat(undocumented)
                .as("parameters of %s missing in the README", action.id())
                .isEmpty();
        assertThat(readme).contains("`" + camel(action) + "Delegate`");
    }

    @ParameterizedTest
    @EnumSource(ConfluenceAction.class)
    void everyOperationOnlyAcceptsParametersThatAreNotCredentials(ConfluenceAction action) {
        assertThat(action.parameters())
                .doesNotContain("token", "apiToken", "email", "password", "baseUrl", "url", "headers");
    }

    @Test
    void theReadmeListsExactlyTheCredentialNamesTheCodeRejects() throws IOException {
        String readme = Files.readString(README);
        String paragraph = readme.substring(readme.indexOf("A variable named like a credential"));
        paragraph = paragraph.substring(0, paragraph.indexOf("). ") + 1);

        List<String> listed = Pattern.compile("`([^`]+)`")
                .matcher(paragraph)
                .results()
                .map(m -> m.group(1).toLowerCase(Locale.ROOT))
                .toList();

        assertThat(listed).containsExactlyInAnyOrderElementsOf(ConfluenceParams.FORBIDDEN);
    }
}
