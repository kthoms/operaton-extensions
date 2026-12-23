/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.docusign.DocusignException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class RsaTest {

    private static KeyPair pair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    /** The PKCS#1 content inside a PKCS#8 structure: SEQUENCE { INTEGER, SEQUENCE, OCTET STRING { pkcs1 } }. */
    private static byte[] pkcs1Of(byte[] pkcs8) {
        int[] pos = {0};
        readHeader(pkcs8, pos); // outer sequence
        skip(pkcs8, pos); // version
        skip(pkcs8, pos); // algorithm
        int length = readHeader(pkcs8, pos); // octet string
        byte[] out = new byte[length];
        System.arraycopy(pkcs8, pos[0], out, 0, length);
        return out;
    }

    private static int readHeader(byte[] der, int[] pos) {
        pos[0]++; // tag
        int first = der[pos[0]++] & 0xff;
        if (first < 0x80) {
            return first;
        }
        int bytes = first & 0x7f;
        int length = 0;
        for (int i = 0; i < bytes; i++) {
            length = (length << 8) | (der[pos[0]++] & 0xff);
        }
        return length;
    }

    private static void skip(byte[] der, int[] pos) {
        int length = readHeader(der, pos);
        pos[0] += length;
    }

    @Test
    void readsPkcs8AndPkcs1AndEscapedNewlines() throws Exception {
        KeyPair pair = pair();
        byte[] pkcs8 = pair.getPrivate().getEncoded();
        String pem8 = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder().encodeToString(pkcs8)
                + "\n-----END PRIVATE KEY-----";
        String pem1 = "-----BEGIN RSA PRIVATE KEY-----\n"
                + Base64.getMimeEncoder().encodeToString(pkcs1Of(pkcs8)) + "\n-----END RSA PRIVATE KEY-----\n";
        String oneLine = pem1.trim().replace("\r\n", "\\n").replace("\n", "\\n");

        for (String pem : new String[] {pem8, pem1, oneLine}) {
            PrivateKey key = Rsa.parsePrivateKey(pem);
            assertThat(key.getEncoded()).isEqualTo(pkcs8);
        }
    }

    @Test
    void refusesWhatIsNoRsaPrivateKeyWithoutEchoingIt() {
        for (String text : new String[] {
            "secret-garbage",
            "-----BEGIN PRIVATE KEY-----\n!!!\n-----END PRIVATE KEY-----",
            "-----BEGIN PRIVATE KEY-----\nQUJD\n"
        }) {
            assertThatThrownBy(() -> Rsa.parsePrivateKey(text))
                    .isInstanceOf(DocusignException.class)
                    .hasMessageNotContaining("garbage")
                    .hasMessageNotContaining("QUJD");
        }
    }
}
