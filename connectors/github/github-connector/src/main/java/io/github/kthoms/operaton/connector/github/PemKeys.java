/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/**
 * Reads the RSA private key of a GitHub App. GitHub hands out PKCS#1 PEM ({@code BEGIN RSA PRIVATE
 * KEY}); PKCS#8 ({@code BEGIN PRIVATE KEY}) is accepted too. The JDK reads only PKCS#8, so a PKCS#1
 * key is wrapped in the fixed PKCS#8 envelope for RSA first. Error messages never contain key material.
 */
final class PemKeys {

    private static final String PKCS1 = "RSA PRIVATE KEY";
    private static final String PKCS8 = "PRIVATE KEY";
    /** DER of AlgorithmIdentifier { rsaEncryption, NULL } preceded by version 0, without the SEQUENCE header. */
    private static final byte[] RSA_ALGORITHM = {
        0x02,
        0x01,
        0x00,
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

    private PemKeys() {}

    /** The key from a PEM file. */
    static PrivateKey readFile(String file, String where) {
        try {
            return parse(Files.readString(Path.of(file), StandardCharsets.US_ASCII), where);
        } catch (IOException e) {
            throw new GithubException(
                    where + ": cannot read private-key-file (" + e.getClass().getSimpleName() + ")", e);
        }
    }

    /** The key from PEM text. */
    static PrivateKey parse(String pem, String where) {
        String type;
        if (pem.contains("-----BEGIN " + PKCS1 + "-----")) {
            type = PKCS1;
        } else if (pem.contains("-----BEGIN " + PKCS8 + "-----")) {
            type = PKCS8;
        } else {
            throw new GithubException(where + ": the private key is not an unencrypted RSA PEM "
                    + "('BEGIN RSA PRIVATE KEY' or 'BEGIN PRIVATE KEY')");
        }
        String body =
                pem.substring(pem.indexOf("-----BEGIN " + type + "-----") + ("-----BEGIN " + type + "-----").length());
        int end = body.indexOf("-----END " + type + "-----");
        if (end < 0) {
            throw new GithubException(where + ": the private key PEM has no END line");
        }
        byte[] der;
        try {
            der = Base64.getDecoder().decode(body.substring(0, end).replaceAll("\\s+", ""));
        } catch (IllegalArgumentException e) {
            throw new GithubException(where + ": the private key PEM is not valid base64", e);
        }
        byte[] pkcs8 = type.equals(PKCS1) ? wrapPkcs1(der) : der;
        try {
            PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
            return key;
        } catch (GeneralSecurityException e) {
            throw new GithubException(where + ": the private key is not a valid RSA key", e);
        }
    }

    /** PrivateKeyInfo ::= SEQUENCE { version, algorithm, OCTET STRING { RSAPrivateKey } }. */
    private static byte[] wrapPkcs1(byte[] pkcs1) {
        ByteArrayOutputStream octets = new ByteArrayOutputStream();
        octets.write(0x04);
        writeLength(octets, pkcs1.length);
        octets.writeBytes(pkcs1);
        ByteArrayOutputStream inner = new ByteArrayOutputStream();
        inner.writeBytes(RSA_ALGORITHM);
        inner.writeBytes(octets.toByteArray());
        ByteArrayOutputStream info = new ByteArrayOutputStream();
        info.write(0x30);
        writeLength(info, inner.size());
        info.writeBytes(inner.toByteArray());
        return info.toByteArray();
    }

    private static void writeLength(ByteArrayOutputStream out, int length) {
        if (length < 0x80) {
            out.write(length);
        } else if (length <= 0xff) {
            out.write(0x81);
            out.write(length);
        } else if (length <= 0xffff) {
            out.write(0x82);
            out.write(length >> 8);
            out.write(length & 0xff);
        } else {
            out.write(0x83);
            out.write(length >> 16);
            out.write((length >> 8) & 0xff);
            out.write(length & 0xff);
        }
    }
}
