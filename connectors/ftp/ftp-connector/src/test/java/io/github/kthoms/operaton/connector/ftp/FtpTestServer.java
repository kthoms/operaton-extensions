/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.ftpserver.ConnectionConfigFactory;
import org.apache.ftpserver.DataConnectionConfigurationFactory;
import org.apache.ftpserver.FtpServerFactory;
import org.apache.ftpserver.ftplet.DefaultFtplet;
import org.apache.ftpserver.ftplet.FtpException;
import org.apache.ftpserver.ftplet.FtpReply;
import org.apache.ftpserver.ftplet.FtpRequest;
import org.apache.ftpserver.ftplet.FtpSession;
import org.apache.ftpserver.ftplet.FtpletResult;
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
 * An Apache MINA FtpServer embedded in the test: plain FTP, explicit FTPS or implicit FTPS, on a free port of the
 * loopback interface, serving a directory of its own. User {@code demo} owns it; the directories {@code /data},
 * {@code /in} and {@code /archive} exist. It records every command it receives, so a test can prove that no
 * credential was sent.
 */
public final class FtpTestServer implements AutoCloseable {

    public static final String USER = "demo";
    public static final String PASSWORD = "demo-secret-9f3";

    /** How the test server secures its listener. */
    public enum Mode {
        PLAIN,
        EXPLICIT,
        IMPLICIT
    }

    private final Path root;
    private final Mode mode;
    private final org.apache.ftpserver.FtpServer server;
    private final int port;
    private final List<String> commands = new CopyOnWriteArrayList<>();
    private volatile boolean dropOnQuit;
    private volatile Interceptor interceptor = (command, argument) -> Reaction.PROCEED;

    /** What the server does with a command that an {@link Interceptor} looked at. */
    public enum Reaction {
        /** Handle the command as usual. */
        PROCEED,
        /** Answer {@code 550} without handling the command. */
        REFUSE,
        /** Close the control connection without answering. */
        DROP
    }

    /** Decides per command (upper case name and the argument as the client sent it) what the server does. */
    @FunctionalInterface
    public interface Interceptor {
        Reaction on(String command, String argument);
    }

    /** A plain FTP server. */
    public static FtpTestServer plain(Path root) throws IOException, FtpException {
        return new FtpTestServer(root, Mode.PLAIN, null);
    }

    /** An FTPS server with the certificate in {@code keyStore} (PKCS12, password {@link TestCertificates#PASSWORD}). */
    public static FtpTestServer tls(Path root, Mode mode, Path keyStore) throws IOException, FtpException {
        return new FtpTestServer(root, mode, keyStore);
    }

    private FtpTestServer(Path root, Mode mode, Path keyStore) throws IOException, FtpException {
        this.root = root;
        this.mode = mode;
        for (String directory : List.of("data", "in", "archive")) {
            Files.createDirectories(root.resolve(directory));
        }
        FtpServerFactory factory = new FtpServerFactory();
        factory.setUserManager(users(root));
        ConnectionConfigFactory connection = new ConnectionConfigFactory();
        connection.setMaxLogins(200);
        connection.setMaxLoginFailures(200);
        connection.setLoginFailureDelay(0);
        connection.setAnonymousLoginEnabled(false);
        factory.setConnectionConfig(connection.createConnectionConfig());

        ListenerFactory listenerFactory = new ListenerFactory();
        listenerFactory.setServerAddress("127.0.0.1");
        listenerFactory.setPort(0);
        listenerFactory.setIdleTimeout(60);
        DataConnectionConfigurationFactory data = new DataConnectionConfigurationFactory();
        data.setPassiveAddress("127.0.0.1");
        data.setActiveEnabled(true);
        data.setActiveLocalPort(0);
        if (keyStore != null) {
            SslConfigurationFactory ssl = new SslConfigurationFactory();
            ssl.setKeystoreFile(keyStore.toFile());
            ssl.setKeystoreType("PKCS12");
            ssl.setKeystorePassword(TestCertificates.PASSWORD);
            ssl.setKeyPassword(TestCertificates.PASSWORD);
            ssl.setSslProtocol("TLSv1.2");
            listenerFactory.setSslConfiguration(ssl.createSslConfiguration());
            listenerFactory.setImplicitSsl(mode == Mode.IMPLICIT);
            data.setSslConfiguration(ssl.createSslConfiguration());
        }
        listenerFactory.setDataConnectionConfiguration(data.createDataConnectionConfiguration());
        Listener listener = listenerFactory.createListener();
        factory.addListener("default", listener);
        Map<String, org.apache.ftpserver.ftplet.Ftplet> ftplets = new java.util.LinkedHashMap<>();
        ftplets.put("recorder", new DefaultFtplet() {
            @Override
            public FtpletResult beforeCommand(FtpSession session, FtpRequest request) throws FtpException {
                String command = request.getCommand().toUpperCase(java.util.Locale.ROOT);
                commands.add(command);
                // a server that closes the connection instead of answering QUIT: the work before it is done
                if (dropOnQuit && command.equals("QUIT")) {
                    return FtpletResult.DISCONNECT;
                }
                switch (interceptor.on(command, request.getArgument())) {
                    case REFUSE -> {
                        session.write(new org.apache.ftpserver.ftplet.DefaultFtpReply(
                                FtpReply.REPLY_550_REQUESTED_ACTION_NOT_TAKEN, "refused by the test"));
                        return FtpletResult.SKIP;
                    }
                    case DROP -> {
                        return FtpletResult.DISCONNECT;
                    }
                    default -> {
                        return FtpletResult.DEFAULT;
                    }
                }
            }

            @Override
            public FtpletResult afterCommand(FtpSession session, FtpRequest request, FtpReply reply) {
                return FtpletResult.DEFAULT;
            }
        });
        factory.setFtplets(ftplets);
        server = factory.createServer();
        server.start();
        port = listener.getPort();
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

    public int port() {
        return port;
    }

    public Path root() {
        return root;
    }

    public Mode mode() {
        return mode;
    }

    /** The commands the server received since it started (or since {@link #clearCommands()}), upper case. */
    public List<String> commands() {
        return List.copyOf(commands);
    }

    public void clearCommands() {
        commands.clear();
    }

    /** From now on {@code interceptor} decides what happens with every command: how a test injects a failure. */
    public void intercept(Interceptor interceptor) {
        this.interceptor = interceptor;
    }

    /** From now on the server drops the connection when it receives {@code QUIT}, without a reply. */
    public void dropOnQuit(boolean drop) {
        this.dropOnQuit = drop;
    }

    /** A configuration for user {@code demo}: plain FTP (allowed explicitly) unless the server has TLS. */
    public FtpServerConfig config() {
        FtpServerConfig config = new FtpServerConfig();
        config.setHost("127.0.0.1");
        config.setPort(port);
        config.setUsername(USER);
        config.setPassword(PASSWORD);
        switch (mode) {
            case PLAIN -> {
                config.setSecurity(FtpServerConfig.Security.NONE);
                config.setAllowPlainFtp(true);
            }
            case EXPLICIT -> config.setSecurity(FtpServerConfig.Security.EXPLICIT_TLS);
            case IMPLICIT -> config.setSecurity(FtpServerConfig.Security.IMPLICIT_TLS);
        }
        config.setConnectTimeout(Duration.ofSeconds(20));
        config.setOperationTimeout(Duration.ofSeconds(30));
        config.setMaxDownloadBytes(1024 * 1024);
        return config;
    }

    @Override
    public void close() {
        server.stop();
    }
}
