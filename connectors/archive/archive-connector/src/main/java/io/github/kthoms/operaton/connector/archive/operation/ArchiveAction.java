/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.operation;

import io.github.kthoms.operaton.connector.archive.internal.Contents;
import io.github.kthoms.operaton.connector.archive.internal.EngineAccess;
import io.github.kthoms.operaton.connector.archive.internal.JsonValues;
import io.github.kthoms.operaton.connector.archive.internal.Values;
import io.github.kthoms.operaton.connector.archive.service.ArchiveConnectorException;
import io.github.kthoms.operaton.connector.archive.service.ArchiveEntry;
import io.github.kthoms.operaton.connector.archive.service.ArchiveFormat;
import io.github.kthoms.operaton.connector.archive.service.ArchiveService;
import io.github.kthoms.operaton.connector.archive.service.ArchiveSettings;
import io.github.kthoms.operaton.connector.archive.service.CreatedArchive;
import io.github.kthoms.operaton.connector.archive.service.ExtractedFile;
import io.github.kthoms.operaton.connector.archive.service.Listing;
import io.github.kthoms.operaton.connector.archive.service.NamedContent;
import java.net.URLConnection;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.VariableScope;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.BytesValue;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Executes one operation from its parameters; shared by the connectors and the delegates. Parameters by operation:
 *
 * <ul>
 *   <li>{@code CREATE}: {@value #FORMAT} (required); {@value #FILES} (a map of entry path to content, or a list of
 *       file values) or {@value #FILE_VARIABLES} (names of process variables holding file values), exactly one;
 *       {@value #FILE_NAME}; {@value #RESULT_VARIABLE}
 *   <li>{@code EXTRACT}: {@value #ARCHIVE} or {@value #ARCHIVE_VARIABLE}, exactly one; {@value #FORMAT} (default:
 *       detected); {@value #VARIABLE_PREFIX}; {@value #ENTRIES_VARIABLE}
 *   <li>{@code LIST}: {@value #ARCHIVE} or {@value #ARCHIVE_VARIABLE}, exactly one; {@value #FORMAT};
 *       {@value #ENTRIES_VARIABLE}
 * </ul>
 *
 * <p>Outputs: {@code CREATE}: {@code archive} (a file value), {@code entryCount}, {@code size}. {@code EXTRACT} and
 * {@code LIST}: {@code format}, {@code entries} (a list of maps with {@code name}, {@code directory}, {@code size},
 * {@code lastModified}, and for {@code EXTRACT} with {@value #VARIABLE_PREFIX} {@code variable} on the files),
 * {@code entryCount}, {@code fileCount}, {@code totalSize}; {@code EXTRACT} also {@code files} (a list of file values)
 * and, with {@value #VARIABLE_PREFIX}, {@code fileVariables}. Stateless apart from the thread-safe service.
 */
public final class ArchiveAction {

    public static final String FORMAT = "format";
    public static final String FILES = "files";
    public static final String FILE_VARIABLES = "fileVariables";
    public static final String FILE_NAME = "fileName";
    public static final String RESULT_VARIABLE = "resultVariable";
    public static final String ARCHIVE = "archive";
    public static final String ARCHIVE_VARIABLE = "archiveVariable";
    public static final String VARIABLE_PREFIX = "variablePrefix";
    public static final String ENTRIES_VARIABLE = "entriesVariable";

    private static final String OCTET_STREAM = "application/octet-stream";

    private ArchiveAction() {}

    /** The parameter names of an operation; any other name is rejected by the connector. */
    public static List<String> parameters(ArchiveOperation operation) {
        return switch (operation) {
            case CREATE -> List.of(FORMAT, FILES, FILE_VARIABLES, FILE_NAME, RESULT_VARIABLE);
            case EXTRACT -> List.of(ARCHIVE, ARCHIVE_VARIABLE, FORMAT, VARIABLE_PREFIX, ENTRIES_VARIABLE);
            case LIST -> List.of(ARCHIVE, ARCHIVE_VARIABLE, FORMAT, ENTRIES_VARIABLE);
        };
    }

    /**
     * Runs the operation.
     *
     * @param scope the variable scope of the calling activity; {@code null} when there is none, which makes the
     *     parameters that read or write process variables fail
     * @throws ArchiveConnectorException for an unknown parameter, invalid input or a failing operation
     */
    public static Map<String, Object> execute(
            ArchiveService service, ArchiveOperation operation, Map<String, Object> parameters, VariableScope scope) {
        List<String> known = parameters(operation);
        for (String name : parameters.keySet()) {
            if (!known.contains(name)) {
                throw new ArchiveConnectorException("Unknown parameter '%s' for the %s connector; known: %s"
                        .formatted(name, operation.connectorId(), known));
            }
        }
        Map<String, Object> outputs = new LinkedHashMap<>();
        switch (operation) {
            case CREATE -> create(service, parameters, scope, outputs);
            case EXTRACT -> read(service, parameters, scope, outputs, true);
            case LIST -> read(service, parameters, scope, outputs, false);
        }
        return outputs;
    }

    private static void create(
            ArchiveService service, Map<String, Object> parameters, VariableScope scope, Map<String, Object> outputs) {
        ArchiveFormat format = ArchiveFormat.parse(Values.requireString(parameters, FORMAT));
        String fileName = Values.fileName(parameters, FILE_NAME, null);
        String resultVariable = Values.variableName(parameters, RESULT_VARIABLE);
        boolean byValue = parameters.get(FILES) != null;
        boolean byName = parameters.get(FILE_VARIABLES) != null;
        if (byValue == byName) {
            throw new ArchiveConnectorException("Exactly one of 'files' and 'fileVariables' is required");
        }
        if (resultVariable != null) {
            requireScope(scope, RESULT_VARIABLE);
        }
        ArchiveSettings settings = service.settings();
        List<NamedContent> files =
                byValue ? filesByValue(parameters.get(FILES), settings) : filesByName(parameters, scope, settings);
        CreatedArchive created = service.create(format, files);
        if (fileName == null) {
            fileName = format == ArchiveFormat.GZIP ? gzipName(files.get(0).path()) : format.defaultFileName();
        }
        FileValue archive = Variables.fileValue(fileName)
                .file(created.bytes())
                .mimeType(format.mimeType())
                .create();
        if (resultVariable != null) {
            scope.setVariable(resultVariable, archive);
        }
        outputs.put("archive", archive);
        outputs.put("entryCount", created.entryCount());
        outputs.put("size", (long) created.bytes().length);
    }

    private static String gzipName(String path) {
        return path.substring(path.lastIndexOf('/') + 1) + ".gz";
    }

    private static List<NamedContent> filesByValue(Object value, ArchiveSettings settings) {
        List<NamedContent> files = new ArrayList<>();
        Budget budget = new Budget(settings);
        if (value instanceof Map<?, ?> map) {
            budget.checkCount(map.size());
            int index = 0;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                index++;
                if (!(entry.getKey() instanceof CharSequence path)) {
                    throw new ArchiveConnectorException(
                            "Parameter 'files' must map entry paths (strings) to contents; key %d is %s"
                                    .formatted(
                                            index,
                                            entry.getKey() == null
                                                    ? "null"
                                                    : entry.getKey().getClass().getName()));
                }
                files.add(new NamedContent(path.toString(), budget.read("File " + index, entry.getValue())));
            }
        } else if (value instanceof Collection<?> collection) {
            budget.checkCount(collection.size());
            int index = 0;
            for (Object item : collection) {
                index++;
                if (!(item instanceof FileValue file)) {
                    throw new ArchiveConnectorException(
                            ("Parameter 'files' as a list must hold file values (their file names become the entry"
                                            + " paths); item %d is %s: use a map of entry path to content instead")
                                    .formatted(
                                            index,
                                            item == null
                                                    ? "null"
                                                    : item.getClass().getName()));
                }
                files.add(new NamedContent(file.getFilename(), budget.read("File " + index, file)));
            }
        } else {
            throw new ArchiveConnectorException(
                    "Parameter 'files' must be a map of entry path to content or a list of file values, got %s"
                            .formatted(value.getClass().getName()));
        }
        return files;
    }

    private static List<NamedContent> filesByName(
            Map<String, Object> parameters, VariableScope scope, ArchiveSettings settings) {
        requireScope(scope, FILE_VARIABLES);
        List<String> names = Values.names(FILE_VARIABLES, parameters.get(FILE_VARIABLES));
        Budget budget = new Budget(settings);
        budget.checkCount(names.size());
        List<NamedContent> files = new ArrayList<>();
        for (String name : names) {
            TypedValue value = scope.getVariableTyped(name);
            String what = "Variable '%s'".formatted(name);
            if (value instanceof FileValue file) {
                files.add(new NamedContent(file.getFilename(), budget.read(what, file)));
            } else if (value instanceof BytesValue bytes) {
                files.add(new NamedContent(name, budget.read(what, bytes)));
            } else if (value == null) {
                throw new ArchiveConnectorException("%s does not exist".formatted(what));
            } else {
                throw new ArchiveConnectorException("%s is of type %s: pass file or byte array variables"
                        .formatted(what, value.getType().getName()));
            }
        }
        return files;
    }

    private static void read(
            ArchiveService service,
            Map<String, Object> parameters,
            VariableScope scope,
            Map<String, Object> outputs,
            boolean extract) {
        String formatName = Values.string(parameters, FORMAT);
        ArchiveFormat format = formatName == null ? null : ArchiveFormat.parse(formatName);
        String prefix = extract ? Values.variableName(parameters, VARIABLE_PREFIX) : null;
        String entriesVariable = Values.variableName(parameters, ENTRIES_VARIABLE);
        if (prefix != null) {
            requireScope(scope, VARIABLE_PREFIX);
        }
        if (entriesVariable != null) {
            requireScope(scope, ENTRIES_VARIABLE);
        }
        boolean byValue = parameters.get(ARCHIVE) != null;
        boolean byName = parameters.get(ARCHIVE_VARIABLE) != null;
        if (byValue == byName) {
            throw new ArchiveConnectorException("Exactly one of 'archive' and 'archiveVariable' is required");
        }
        Object input;
        String what;
        if (byValue) {
            input = parameters.get(ARCHIVE);
            what = "Parameter 'archive'";
        } else {
            requireScope(scope, ARCHIVE_VARIABLE);
            String name = Values.variableName(parameters, ARCHIVE_VARIABLE);
            input = scope.getVariableTyped(name);
            what = "Variable '%s'".formatted(name);
            if (input == null) {
                throw new ArchiveConnectorException("%s does not exist".formatted(what));
            }
        }
        long limit = service.settings().maxArchiveBytes();
        byte[] archive = Contents.bytes(what, input, limit, "max-archive-size");
        String fallbackName = gzipFallbackName(input);
        Listing listing =
                extract ? service.extract(archive, format, fallbackName) : service.list(archive, format, fallbackName);

        List<Map<String, Object>> entries = new ArrayList<>();
        Map<String, String> variableOf = new LinkedHashMap<>();
        List<FileValue> files = new ArrayList<>();
        List<String> fileVariables = new ArrayList<>();
        int index = 0;
        for (ExtractedFile file : listing.files()) {
            index++;
            String name = file.entry().name();
            FileValue value = Variables.fileValue(name)
                    .file(file.content())
                    .mimeType(mimeType(name))
                    .create();
            files.add(value);
            if (prefix != null) {
                String variable = prefix + index;
                fileVariables.add(variable);
                variableOf.put(name, variable);
            }
        }
        for (ArchiveEntry entry : listing.entries()) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("name", entry.name());
            map.put("directory", entry.directory());
            map.put("size", entry.size());
            map.put(
                    "lastModified",
                    entry.lastModified() == null ? null : entry.lastModified().toString());
            if (variableOf.containsKey(entry.name()) && !entry.directory()) {
                map.put("variable", variableOf.get(entry.name()));
            }
            entries.add(map);
        }
        if (entriesVariable != null) {
            scope.setVariable(entriesVariable, JsonValues.json(entries, "the entries", configuration()));
        }
        if (prefix != null) {
            for (int i = 0; i < files.size(); i++) {
                scope.setVariable(fileVariables.get(i), files.get(i));
            }
        }
        outputs.put("format", listing.format().name());
        outputs.put("entries", entries);
        outputs.put("entryCount", listing.entries().size());
        outputs.put("fileCount", listing.fileCount());
        outputs.put("totalSize", listing.totalSize());
        if (extract) {
            outputs.put("files", files);
            if (prefix != null) {
                outputs.put("fileVariables", fileVariables);
            }
        }
    }

    /**
     * The entry name of a gzip file without a name in its header: the archive's file name without {@code .gz} (or
     * {@code .gzip}) when the input is a file value with such a name, otherwise {@code data}.
     */
    static String gzipFallbackName(Object input) {
        if (input instanceof FileValue file && file.getFilename() != null) {
            String name = file.getFilename();
            String lower = name.toLowerCase(Locale.ROOT);
            for (String suffix : List.of(".gzip", ".gz")) {
                if (lower.endsWith(suffix) && name.length() > suffix.length()) {
                    return name.substring(0, name.length() - suffix.length());
                }
            }
        }
        return "data";
    }

    private static String mimeType(String path) {
        String type = URLConnection.guessContentTypeFromName(path.substring(path.lastIndexOf('/') + 1));
        return type == null ? OCTET_STREAM : type;
    }

    private static void requireScope(VariableScope scope, String parameter) {
        if (scope == null) {
            throw new ArchiveConnectorException(
                    "Parameter '%s' needs a process activity to read or store variables".formatted(parameter));
        }
    }

    private static ProcessEngineConfigurationImpl configuration() {
        return EngineAccess.processEngineConfiguration();
    }

    /** Counts the files of a creation and their total size while they are read, so no input is read past a limit. */
    private static final class Budget {
        private final ArchiveSettings settings;
        private long total;

        Budget(ArchiveSettings settings) {
            this.settings = settings;
        }

        void checkCount(int count) {
            if (count > settings.maxEntries()) {
                throw new ArchiveConnectorException("Creating an archive of %d files is more than the limit of %d"
                                .formatted(count, settings.maxEntries())
                        + " (max-entries)");
            }
        }

        byte[] read(String what, Object content) {
            byte[] bytes = Contents.bytes(what, content, settings.maxEntryBytes(), "max-entry-size");
            total += bytes.length;
            if (total > settings.maxTotalBytes()) {
                throw new ArchiveConnectorException(
                        "The files total more than %d bytes (max-total-size)".formatted(settings.maxTotalBytes()));
            }
            return bytes;
        }
    }
}
