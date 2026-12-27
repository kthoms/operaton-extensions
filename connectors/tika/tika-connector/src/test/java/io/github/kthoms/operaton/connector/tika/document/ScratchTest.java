/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.document;

import java.io.ByteArrayOutputStream;
import java.util.zip.*;
import org.junit.jupiter.api.Test;

class ScratchTest {
    @Test
    void explore() throws Exception {
        for (String first : new String[] {"[Content_Types].xml", "mimetype", "other"}) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(out)) {
                zip.putNextEntry(new ZipEntry(first));
                zip.write(
                        "<?xml version=\"1.0\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                                .getBytes());
                byte[] chunk = new byte[1 << 20];
                java.util.Arrays.fill(chunk, (byte) ' ');
                for (int i = 0; i < 400; i++) zip.write(chunk);
                zip.write("</Types>".getBytes());
                zip.closeEntry();
            }
            TikaService s = new TikaService(TikaService.Settings.defaults());
            long t = System.nanoTime();
            String r;
            try {
                r = s.detect(out.toByteArray(), null);
            } catch (Throwable e) {
                r = "FAIL " + e;
            }
            System.out.println("SCRATCH " + first + " size=" + out.size() + " -> " + r + " in "
                    + (System.nanoTime() - t) / 1_000_000 + " ms");
            s.close();
        }
    }
}
