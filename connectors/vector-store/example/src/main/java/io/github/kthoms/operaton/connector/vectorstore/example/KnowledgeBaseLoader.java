/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.example;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.variable.Variables;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/**
 * Starts the {@code knowledge-base-import} process with the articles in
 * {@code classpath:knowledge-base/} when the application starts. An article file is named
 * {@code <category>-<id>.md}; its first line is the title (after {@code # }), the rest is the text.
 * Ingesting an article again overwrites its chunks (the connector gives a chunk the same id every time), so
 * starting the application twice, or two instances starting at once on one pgvector table, leave one set
 * of chunks.
 *
 * <p>Opt-in: the import runs only with {@code example.knowledge-base.load-on-startup=true} (the example's
 * {@code application.yaml} sets it; a shared deployment leaves it off and imports through the process).
 */
@Component
public class KnowledgeBaseLoader implements ApplicationRunner {

    private final RuntimeService runtimeService;
    private final boolean enabled;

    public KnowledgeBaseLoader(
            RuntimeService runtimeService, @Value("${example.knowledge-base.load-on-startup:false}") boolean enabled) {
        this.runtimeService = runtimeService;
        this.enabled = enabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (enabled) {
            importArticles();
        }
    }

    /** Starts the import process for every article on the class path; returns the number of articles. */
    public int importArticles() {
        List<Map<String, Object>> articles = readArticles();
        if (articles.isEmpty()) {
            throw new IllegalStateException("No article found in classpath:knowledge-base/*.md");
        }
        runtimeService.startProcessInstanceByKey(
                "knowledge-base-import",
                Variables.putValue(
                        "articles",
                        Variables.objectValue(articles)
                                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                                .create()));
        return articles.size();
    }

    static List<Map<String, Object>> readArticles() {
        try {
            List<Map<String, Object>> articles = new ArrayList<>();
            for (Resource resource :
                    new PathMatchingResourcePatternResolver().getResources("classpath:knowledge-base/*.md")) {
                String file = resource.getFilename();
                String name = file.replaceFirst("\\.md$", "");
                int dash = name.indexOf('-');
                if (dash < 1 || dash == name.length() - 1) {
                    throw new IllegalStateException("Knowledge base file '" + file
                            + "': the name must be <category>-<id>.md, for example billing-refund-policy.md");
                }
                String text = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                int firstLineEnd = text.indexOf('\n');
                String title =
                        firstLineEnd < 0 ? "" : text.substring(0, firstLineEnd).strip();
                String body =
                        firstLineEnd < 0 ? "" : text.substring(firstLineEnd + 1).strip();
                if (!title.startsWith("#") || title.replaceFirst("^#+\\s*", "").isBlank() || body.isEmpty()) {
                    throw new IllegalStateException("Knowledge base file '" + file
                            + "': the first line must be the title ('# Title') followed by the text");
                }
                Map<String, Object> article = new LinkedHashMap<>();
                article.put("documentId", name.substring(dash + 1));
                article.put("category", name.substring(0, dash));
                article.put("title", title.replaceFirst("^#+\\s*", "").trim());
                article.put("text", body);
                articles.add(article);
            }
            articles.sort((a, b) -> ((String) a.get("documentId")).compareTo((String) b.get("documentId")));
            return articles;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the knowledge base articles", e);
        }
    }
}
