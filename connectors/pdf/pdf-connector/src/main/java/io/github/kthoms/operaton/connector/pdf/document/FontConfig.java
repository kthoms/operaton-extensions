/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.document;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The fonts of generated documents. Without a configured {@code regular} font the built-in PDF fonts (Helvetica and
 * Courier, WinAnsi characters only) are used. With a TrueType or OpenType {@code regular} font, that font is embedded
 * (subset) and every style without its own font file falls back to {@code regular}, so a document is never rendered
 * in a mix of built-in and embedded fonts. {@code bold}, {@code italic}, {@code boldItalic} and {@code mono} require
 * {@code regular}.
 *
 * @param regular the regular font file, or {@code null} for the built-in fonts
 * @param bold the bold font file, or {@code null}
 * @param italic the italic font file, or {@code null}
 * @param boldItalic the bold italic font file, or {@code null}
 * @param mono the font file for {@code code}, or {@code null}
 */
public record FontConfig(Path regular, Path bold, Path italic, Path boldItalic, Path mono) {

    private static final FontConfig BUILT_IN = new FontConfig(null, null, null, null, null);

    public FontConfig {
        if (regular == null && (bold != null || italic != null || boldItalic != null || mono != null)) {
            throw new IllegalArgumentException(
                    "A bold, italic, bold italic or mono font file needs a regular font file as well");
        }
        for (Path file : new Path[] {regular, bold, italic, boldItalic, mono}) {
            if (file != null && !Files.isRegularFile(file)) {
                throw new IllegalArgumentException("Font file '%s' does not exist or is not a file".formatted(file));
            }
        }
    }

    /** The built-in PDF fonts. */
    public static FontConfig builtIn() {
        return BUILT_IN;
    }
}
