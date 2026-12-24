/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.example;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.apache.ftpserver.ConnectionConfigFactory;
import org.apache.ftpserver.FtpServer;
import org.apache.ftpserver.FtpServerFactory;
import org.apache.ftpserver.ftplet.FtpException;
import org.apache.ftpserver.ftplet.UserManager;
import org.apache.ftpserver.listener.Listener;
import org.apache.ftpserver.listener.ListenerFactory;
import org.apache.ftpserver.ssl.SslConfigurationFactory;
import org.apache.ftpserver.usermanager.ClearTextPasswordEncryptor;
import org.apache.ftpserver.usermanager.PropertiesUserManagerFactory;
import org.apache.ftpserver.usermanager.impl.BaseUser;
import org.apache.ftpserver.usermanager.impl.ConcurrentLoginPermission;
import org.apache.ftpserver.usermanager.impl.WritePermission;

/**
 * Stands in for the trading partner's FTPS server (explicit TLS on the loopback interface) so that the example runs
 * without a second container and its test needs no FTP image. The partner has the folders {@code /inbox},
 * {@code /archive}, {@code /rejected} and {@code /reports}.
 *
 * <p>Its certificate is generated with the JDK's {@code keytool} when the server starts, and a trust store with
 * exactly that certificate is written next to it: nothing secret is checked in, and the connector is configured the
 * way it is against a real partner (TLS with certificate verification, a trust store).
 */
final class DemoFtpsServer implements AutoCloseable {

    static final String USER = "partner";
    static final String PASSWORD = "partner-demo-pw";

    private final FtpServer server;
    private final int port;
    private final Path root;
    private final Path trustStore;

    private DemoFtpsServer(FtpServer server, int port, Path root, Path trustStore) {
        this.server = server;
        this.port = port;
        this.root = root;
        this.trustStore = trustStore;
    }

    /**
     * @param directory where the server's files and the generated key material go (emptied first)
     * @param port the port to listen on, 0 for a free one
     */
    static DemoFtpsServer start(Path directory, int port) throws IOException, FtpException, InterruptedException {
        deleteTree(directory);
        Path root = Files.createDirectories(directory.resolve("files"));
        for (String folder : List.of("inbox", "archive", "rejected", "reports")) {
            Files.createDirectories(root.resolve(folder));
        }
        Path keyStore = directory.resolve("server.p12");
        Path trustStore = directory.resolve("trust.p12");
        Path certificate = directory.resolve("server.pem");
        keytool(
                "-genkeypair",
                "-alias",
                "partner",
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-validity",
                "30",
                "-dname",
                "CN=localhost",
                "-ext",
                "san=dns:localhost,ip:127.0.0.1",
                "-storetype",
                "PKCS12",
                "-keystore",
                keyStore.toString(),
                "-storepass",
                PASSWORD,
                "-keypass",
                PASSWORD);
        keytool(
                "-exportcert",
                "-rfc",
                "-alias",
                "partner",
                "-keystore",
                keyStore.toString(),
                "-storepass",
                PASSWORD,
                "-file",
                certificate.toString());
        keytool(
                "-importcert",
                "-noprompt",
                "-alias",
                "partner",
                "-file",
                certificate.toString(),
                "-storetype",
                "PKCS12",
                "-keystore",
                trustStore.toString(),
                "-storepass",
                PASSWORD);

        FtpServerFactory factory = new FtpServerFactory();
        factory.setUserManager(users(root));
        ConnectionConfigFactory connection = new ConnectionConfigFactory();
        connection.setAnonymousLoginEnabled(false);
        factory.setConnectionConfig(connection.createConnectionConfig());
        SslConfigurationFactory ssl = new SslConfigurationFactory();
        ssl.setKeystoreFile(keyStore.toFile());
        ssl.setKeystoreType("PKCS12");
        ssl.setKeystorePassword(PASSWORD);
        ssl.setKeyPassword(PASSWORD);
        ssl.setSslProtocol("TLSv1.2");
        ListenerFactory listenerFactory = new ListenerFactory();
        listenerFactory.setServerAddress("127.0.0.1");
        listenerFactory.setPort(port);
        listenerFactory.setSslConfiguration(ssl.createSslConfiguration());
        listenerFactory.setImplicitSsl(false);
        org.apache.ftpserver.DataConnectionConfigurationFactory data =
                new org.apache.ftpserver.DataConnectionConfigurationFactory();
        data.setPassiveAddress("127.0.0.1");
        data.setSslConfiguration(ssl.createSslConfiguration());
        listenerFactory.setDataConnectionConfiguration(data.createDataConnectionConfiguration());
        Listener listener = listenerFactory.createListener();
        factory.addListener("default", listener);
        FtpServer server = factory.createServer();
        server.start();
        return new DemoFtpsServer(server, listener.getPort(), root, trustStore);
    }

    int port() {
        return port;
    }

    /** The directory on disk that is the partner's {@code /}. */
    Path root() {
        return root;
    }

    /** A PKCS12 trust store (password {@link #PASSWORD}) with the server's certificate. */
    Path trustStore() {
        return trustStore;
    }

    @Override
    public void close() {
        server.stop();
    }

    private static UserManager users(Path root) throws FtpException {
        PropertiesUserManagerFactory factory = new PropertiesUserManagerFactory();
        factory.setPasswordEncryptor(new ClearTextPasswordEncryptor());
        UserManager users = factory.createUserManager();
        BaseUser user = new BaseUser();
        user.setName(USER);
        user.setPassword(PASSWORD);
        user.setHomeDirectory(root.toString());
        user.setAuthorities(List.of(new WritePermission(), new ConcurrentLoginPermission(0, 0)));
        users.save(user);
        return users;
    }

    private static void keytool(String... arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw new IllegalStateException("keytool " + arguments[0] + " failed: " + output);
        }
    }

    private static void deleteTree(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        try (var walk = Files.walk(directory)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }
}
