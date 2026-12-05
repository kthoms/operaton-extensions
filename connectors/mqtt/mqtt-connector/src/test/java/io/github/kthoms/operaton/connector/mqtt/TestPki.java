/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.mqtt;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.util.Base64;
import java.util.List;

/**
 * A throw-away certificate authority for the TLS tests, generated at test time with the JDK's {@code keytool}: nothing
 * secret is checked in. Issues server and client certificates signed by the CA, as PKCS12 stores and as the PEM files
 * Mosquitto reads.
 */
final class TestPki {

    static final String PASSWORD = "changeit";

    private final Path dir;

    TestPki(Path dir) throws IOException, InterruptedException {
        this.dir = dir;
        keytool(
                "-genkeypair",
                "-alias",
                "ca",
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-dname",
                "CN=Operaton Test CA",
                "-ext",
                "bc:c",
                "-validity",
                "2",
                "-keystore",
                file("ca.p12"),
                "-storetype",
                "PKCS12",
                "-storepass",
                PASSWORD);
        keytool(
                "-exportcert",
                "-rfc",
                "-alias",
                "ca",
                "-keystore",
                file("ca.p12"),
                "-storepass",
                PASSWORD,
                "-file",
                file("ca.pem"));
        // a trust store that holds only the CA
        keytool(
                "-importcert",
                "-noprompt",
                "-alias",
                "ca",
                "-file",
                file("ca.pem"),
                "-keystore",
                file("trust.p12"),
                "-storetype",
                "PKCS12",
                "-storepass",
                PASSWORD);
    }

    String file(String name) {
        return dir.resolve(name).toString();
    }

    /** The CA certificate as a PEM file. */
    String caPem() {
        return file("ca.pem");
    }

    /** A trust store (PKCS12, password {@link #PASSWORD}) that holds only the CA. */
    String trustStore() {
        return file("trust.p12");
    }

    /**
     * Issues a certificate signed by the CA into {@code <name>.p12}.
     *
     * @param extendedKeyUsage {@code serverAuth} or {@code clientAuth}
     * @param san the subject alternative names, for example {@code dns:localhost,ip:127.0.0.1}
     */
    void issue(String name, String extendedKeyUsage, String san) throws IOException, InterruptedException {
        String store = file(name + ".p12");
        keytool(
                "-genkeypair",
                "-alias",
                name,
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-dname",
                "CN=" + name,
                "-validity",
                "2",
                "-keystore",
                store,
                "-storetype",
                "PKCS12",
                "-storepass",
                PASSWORD);
        keytool("-certreq", "-alias", name, "-keystore", store, "-storepass", PASSWORD, "-file", file(name + ".csr"));
        keytool(
                "-gencert",
                "-alias",
                "ca",
                "-keystore",
                file("ca.p12"),
                "-storepass",
                PASSWORD,
                "-infile",
                file(name + ".csr"),
                "-outfile",
                file(name + ".pem"),
                "-rfc",
                "-validity",
                "2",
                "-ext",
                "san=" + san,
                "-ext",
                "eku=" + extendedKeyUsage);
        // the chain into the store, so that the store holds the certificate and its key
        keytool(
                "-importcert",
                "-noprompt",
                "-alias",
                "ca",
                "-file",
                caPem(),
                "-keystore",
                store,
                "-storepass",
                PASSWORD);
        keytool(
                "-importcert",
                "-noprompt",
                "-alias",
                name,
                "-file",
                file(name + ".pem"),
                "-keystore",
                store,
                "-storepass",
                PASSWORD);
    }

    /** The certificate (with the CA after it) of an issued identity as PEM bytes. */
    byte[] certificatePem(String name) throws IOException {
        return (Files.readString(dir.resolve(name + ".pem")) + Files.readString(dir.resolve("ca.pem")))
                .getBytes(StandardCharsets.UTF_8);
    }

    /** The private key of an issued identity as PKCS#8 PEM bytes. */
    byte[] privateKeyPem(String name) throws IOException, GeneralSecurityException {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(dir.resolve(name + ".p12"))) {
            store.load(in, PASSWORD.toCharArray());
        }
        Key key = store.getKey(name, PASSWORD.toCharArray());
        Certificate[] chain = store.getCertificateChain(name);
        if (key == null || chain == null) {
            throw new IllegalStateException("no key entry '" + name + "' in " + dir);
        }
        String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(key.getEncoded());
        return ("-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----\n")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static void keytool(String... args) throws IOException, InterruptedException {
        String keytool =
                Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        List<String> command = new java.util.ArrayList<>();
        command.add(keytool);
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            throw new IllegalStateException("keytool " + String.join(" ", args) + " failed: " + output);
        }
    }
}
