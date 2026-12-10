/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.internal;

import io.github.kthoms.operaton.plugin.auditexport.AuditExportException;
import java.util.Optional;
import org.operaton.bpm.engine.impl.interceptor.CommandExecutor;
import org.operaton.bpm.engine.impl.persistence.entity.PropertyEntity;

/**
 * Keeps the {@link ExportState} in the engine's own {@code ACT_GE_PROPERTY} table, property
 * {@code audit-export.cursor.<name>} (the name column holds 64 characters): it lives in the engine's database, survives
 * restarts, is shared by every node and needs no schema of its own.
 *
 * <p>It writes through the engine's {@code PropertyManager} in its own command instead of
 * {@code ManagementService.setProperty}, which would log a "Property" row to the very operation log that is exported
 * (one row per batch, forever). This is engine-internal API ({@code org.operaton.bpm.engine.impl}), the same calls
 * {@code SetPropertyCmd} makes, verified on every supported minor by the build. A write is a compare-and-set: it fails
 * when the stored state is no longer the one the exporter read (another exporter with the same cursor name, or a person
 * editing it), and the property's revision makes two concurrent writes fail with an optimistic locking error.
 */
public final class CursorStore {

    private static final String PREFIX = "audit-export.cursor.";
    private static final int MAX_NAME = 64 - PREFIX.length();

    /** Longest cursor name: the property name column holds 64 characters. */
    public static int maxNameLength() {
        return MAX_NAME;
    }

    private final CommandExecutor executor;
    private final String property;

    public CursorStore(CommandExecutor executor, String cursorName) {
        this.executor = executor;
        this.property = PREFIX + cursorName;
    }

    public String propertyName() {
        return property;
    }

    public Optional<ExportState> load() {
        String stored;
        try {
            stored = executor.execute(ctx -> {
                PropertyEntity entity = ctx.getPropertyManager().findPropertyById(property);
                return entity == null ? null : entity.getValue();
            });
        } catch (RuntimeException e) {
            throw new AuditExportException("cannot read the cursor property " + property, e);
        }
        return stored == null ? Optional.empty() : Optional.of(ExportState.parse(stored));
    }

    /** Creates the property; fails when it exists already. */
    public void create(ExportState state) {
        String value = state.serialize();
        try {
            executor.execute(ctx -> {
                if (ctx.getPropertyManager().findPropertyById(property) != null) {
                    throw new AuditExportException("cursor property " + property + " was created concurrently");
                }
                ctx.getPropertyManager().insert(new PropertyEntity(property, value));
                return null;
            });
        } catch (AuditExportException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new AuditExportException("cannot create the cursor property " + property, e);
        }
    }

    /** Replaces {@code expected} with {@code next}; fails loudly when the stored state is not {@code expected}. */
    public void replace(ExportState expected, ExportState next) {
        String expectedValue = expected.serialize();
        String value = next.serialize();
        try {
            executor.execute(ctx -> {
                PropertyEntity entity = ctx.getPropertyManager().findPropertyById(property);
                if (entity == null) {
                    throw new AuditExportException("cursor property " + property + " was deleted while exporting");
                }
                if (!expectedValue.equals(entity.getValue())) {
                    throw new AuditExportException("cursor property " + property + " was changed by someone else"
                            + " while exporting (another exporter with the same cursor name?); the batch was sent"
                            + " and will be sent again from the stored position");
                }
                entity.setValue(value);
                return null;
            });
        } catch (AuditExportException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new AuditExportException("cannot write the cursor property " + property + ": " + e.getMessage(), e);
        }
    }
}
