/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Reads a text file given as {@code classpath:/name}, {@code file:/path} or a plain file path (UTF-8). */
final class ResourceText {

    private static final String CLASSPATH = "classpath:";

    private ResourceText() {}

    static String read(String location) {
        String text = location.strip();
        try {
            if (text.startsWith(CLASSPATH)) {
                return readClasspath(text);
            }
            Path path = text.startsWith("file:") ? Path.of(URI.create(text)) : Path.of(text);
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read '" + location + "'", e);
        }
    }

    private static String readClasspath(String location) throws IOException {
        String name = location.substring(CLASSPATH.length());
        while (name.startsWith("/")) {
            name = name.substring(1);
        }
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        for (ClassLoader loader : new ClassLoader[] {context, ResourceText.class.getClassLoader()}) {
            if (loader == null) {
                continue;
            }
            try (InputStream in = loader.getResourceAsStream(name)) {
                if (in != null) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new IllegalArgumentException("classpath resource '" + name + "' not found");
    }
}
