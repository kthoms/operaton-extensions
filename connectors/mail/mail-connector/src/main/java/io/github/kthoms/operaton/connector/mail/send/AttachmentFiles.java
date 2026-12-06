/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mail.send;

import io.github.kthoms.operaton.connector.mail.MailConnectorException;
import io.github.kthoms.operaton.connector.mail.config.MailSettings;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Resolves the {@code fileNames} parameter of {@code mail-send}. The entries come from process variables or
 * expressions, so they are never trusted to name a file of the engine host: without {@code
 * mail.attachment.base-directory} every entry is refused, with it each entry must resolve (symbolic links followed)
 * to a readable regular file inside that directory. Messages name the entry index, never a path.
 */
final class AttachmentFiles {

    private static final String PARAMETER = "fileNames";
    private static final String SETTING = "mail.attachment.base-directory";

    private AttachmentFiles() {}

    static List<OutgoingAttachment> read(MailSettings settings, List<Object> entries) {
        return read(settings, entries, path -> {});
    }

    /** {@code afterResolution} runs between the path check and the read: a test seam for file swaps. */
    static List<OutgoingAttachment> read(MailSettings settings, List<Object> entries, Consumer<Path> afterResolution) {
        List<OutgoingAttachment> result = new ArrayList<>();
        if (entries.isEmpty()) {
            return result;
        }
        String configured = settings.attachmentBaseDirectory();
        if (configured == null) {
            throw new MailConnectorException("mail-send: parameter '" + PARAMETER + "' is refused: attaching files of"
                    + " the engine host is off. Set '" + SETTING + "' (Spring Boot: 'attachment-base-directory') to"
                    + " the directory the files may be taken from, or pass the content with 'files', 'attachments'"
                    + " or 'attachmentVariables'");
        }
        Path base = baseDirectory(configured);
        for (int i = 0; i < entries.size(); i++) {
            result.add(readEntry(base, i, entries.get(i), afterResolution));
        }
        return result;
    }

    private static Path baseDirectory(String configured) {
        Path base;
        try {
            base = Path.of(configured).toRealPath();
        } catch (IOException | InvalidPathException e) {
            throw new MailConnectorException(
                    "mail-send: the setting '" + SETTING + "' does not name an existing directory");
        }
        if (!Files.isDirectory(base)) {
            throw new MailConnectorException("mail-send: the setting '" + SETTING + "' is not a directory");
        }
        if (base.getParent() == null) {
            throw new MailConnectorException("mail-send: the setting '" + SETTING
                    + "' must not be a filesystem root, which would allow every file of the host");
        }
        return base;
    }

    // Exception messages and causes of the path operations are dropped on purpose: they carry the path.
    private static OutgoingAttachment readEntry(Path base, int index, Object entry, Consumer<Path> afterResolution) {
        String where = "mail-send: entry " + index + " of '" + PARAMETER + "' ";
        if (entry == null || String.valueOf(entry).isBlank()) {
            throw new MailConnectorException(where + "is empty");
        }
        Path candidate;
        try {
            candidate = base.resolve(String.valueOf(entry)).normalize();
        } catch (InvalidPathException e) {
            throw new MailConnectorException(where + "is not a valid path");
        }
        if (!candidate.startsWith(base)) {
            throw new MailConnectorException(where + "is outside '" + SETTING + "'");
        }
        Path real = realPath(candidate, base, where);
        if (!Files.isRegularFile(real, LinkOption.NOFOLLOW_LINKS) || !Files.isReadable(real)) {
            throw new MailConnectorException(where + "is not a readable regular file");
        }
        afterResolution.accept(real);
        byte[] content;
        // open first (never following a link in the last component), then check again that the path still
        // resolves to the same place inside the base: a swap between check and read cannot leak a file
        try (InputStream in = Files.newInputStream(real, LinkOption.NOFOLLOW_LINKS)) {
            if (!real.equals(realPath(candidate, base, where))) {
                throw new MailConnectorException(where + "changed while it was read");
            }
            content = in.readAllBytes();
        } catch (IOException | UnsupportedOperationException e) {
            throw new MailConnectorException(where + "cannot be read");
        }
        return new OutgoingAttachment(real.getFileName().toString(), "application/octet-stream", content);
    }

    private static Path realPath(Path candidate, Path base, String where) {
        Path real;
        try {
            real = candidate.toRealPath();
        } catch (NoSuchFileException e) {
            throw new MailConnectorException(where + "does not exist inside '" + SETTING + "'");
        } catch (IOException e) {
            throw new MailConnectorException(where + "cannot be resolved");
        }
        if (!real.startsWith(base)) {
            throw new MailConnectorException(where + "is outside '" + SETTING + "' (symbolic link)");
        }
        return real;
    }
}
