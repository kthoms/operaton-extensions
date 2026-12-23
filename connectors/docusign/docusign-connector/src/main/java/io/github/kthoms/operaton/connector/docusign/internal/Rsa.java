/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.internal;

import io.github.kthoms.operaton.connector.docusign.DocusignException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/** RSA private keys from PEM text and RS256 signatures; no library. Not API. */
public final class Rsa {

    private static final String PKCS8 = "PRIVATE KEY";
    private static final String PKCS1 = "RSA PRIVATE KEY";

    private Rsa() {}

    /**
     * Reads a PKCS#8 or PKCS#1 PEM private key. The error message never contains key material.
     *
     * @throws DocusignException when the text is no RSA private key
     */
    public static PrivateKey parsePrivateKey(String pem) {
        String text = pem.replace("\\n", "\n").trim();
        boolean pkcs1 = text.startsWith("-----BEGIN " + PKCS1 + "-----");
        boolean pkcs8 = text.startsWith("-----BEGIN " + PKCS8 + "-----");
        if (!pkcs1 && !pkcs8) {
            throw new DocusignException(
                    "docusign: private-key must be a PEM 'BEGIN PRIVATE KEY' (PKCS#8) or 'BEGIN RSA PRIVATE KEY' (PKCS#1) block");
        }
        String label = pkcs1 ? PKCS1 : PKCS8;
        int end = text.indexOf("-----END " + label + "-----");
        if (end < 0) {
            throw new DocusignException("docusign: private-key has no 'END " + label + "' line");
        }
        String base64 =
                text.substring(("-----BEGIN " + label + "-----").length(), end).replaceAll("\\s", "");
        byte[] der;
        try {
            der = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw new DocusignException("docusign: private-key is not valid Base64 inside the PEM block");
        }
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs1 ? wrapPkcs1(der) : der));
        } catch (GeneralSecurityException e) {
            throw new DocusignException("docusign: private-key is not a valid RSA private key");
        }
    }

    /** SHA256withRSA (JWT RS256) over {@code data}. */
    public static byte[] signRs256(PrivateKey key, byte[] data) {
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(key);
            signature.update(data);
            return signature.sign();
        } catch (GeneralSecurityException e) {
            throw new DocusignException("docusign: cannot sign the JWT with the private key (is it an RSA key?)");
        }
    }

    /** Wraps a PKCS#1 RSAPrivateKey into a PKCS#8 PrivateKeyInfo: SEQUENCE { 0, SEQUENCE { rsaEncryption, NULL }, OCTET STRING }. */
    static byte[] wrapPkcs1(byte[] pkcs1) {
        byte[] version = {0x02, 0x01, 0x00};
        byte[] algorithm = {
            0x30,
            0x0d,
            0x06,
            0x09,
            0x2a,
            (byte) 0x86,
            0x48,
            (byte) 0x86,
            (byte) 0xf7,
            0x0d,
            0x01,
            0x01,
            0x01,
            0x05,
            0x00
        };
        byte[] octets = tlv(0x04, pkcs1);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.writeBytes(version);
        body.writeBytes(algorithm);
        body.writeBytes(octets);
        return tlv(0x30, body.toByteArray());
    }

    private static byte[] tlv(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int length = content.length;
        if (length < 0x80) {
            out.write(length);
        } else if (length < 0x100) {
            out.write(0x81);
            out.write(length);
        } else if (length < 0x10000) {
            out.write(0x82);
            out.write(length >> 8);
            out.write(length);
        } else {
            out.write(0x83);
            out.write(length >> 16);
            out.write(length >> 8);
            out.write(length);
        }
        out.writeBytes(content);
        return out.toByteArray();
    }

    /** Base64url without padding, as JWT needs. */
    public static String base64Url(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    /** UTF-8 bytes. */
    public static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
