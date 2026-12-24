/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.example;

import java.nio.file.Path;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class OrderImportApplication {

    /** The port of the stand-in partner server, see {@link DemoFtpsServer}. */
    static final int DEMO_PORT = 2121;

    public static void main(String[] args) throws Exception {
        // The partner's FTPS server is started first: the connector reads its trust store when the engine starts.
        // A real deployment has no such line: the server is the partner's.
        DemoFtpsServer partner = DemoFtpsServer.start(Path.of("target", "demo-ftps"), DEMO_PORT);
        Runtime.getRuntime().addShutdownHook(new Thread(partner::close));
        System.setProperty("demo.ftp.port", String.valueOf(partner.port()));
        System.setProperty("demo.ftp.trust-store", partner.trustStore().toString());
        System.setProperty("demo.ftp.trust-store-password", DemoFtpsServer.PASSWORD);
        SpringApplication.run(OrderImportApplication.class, args);
    }
}
