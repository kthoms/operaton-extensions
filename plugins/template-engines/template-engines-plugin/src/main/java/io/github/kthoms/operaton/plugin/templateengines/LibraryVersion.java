/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

/** Reads the version of a template library from the {@code Implementation-Version} of its jar manifest. */
final class LibraryVersion {

    private LibraryVersion() {}

    /**
     * @param libraryClass a class of the library
     * @throws IllegalStateException when the library's jar declares no version (a repackaged or shaded jar)
     */
    static String of(Class<?> libraryClass) {
        String version = libraryClass.getPackage().getImplementationVersion();
        if (version == null || version.isBlank()) {
            throw new IllegalStateException("template-engines: the jar of " + libraryClass.getName()
                    + " declares no Implementation-Version in its manifest");
        }
        return version;
    }
}
