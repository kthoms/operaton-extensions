/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class OrderImportApplication {

    public static void main(String[] args) {
        // The partner's vsftpd (like some other servers) makes every data connection resume the TLS session of the
        // control connection. vsftpd sends session tickets whose lifetime hint the JDK discards and then issues no
        // session id, so the JDK cannot resume; without the ticket extension it uses session ids. The property is read
        // when the JVM first uses TLS, so it is set here: for your own engine pass
        // -Djdk.tls.client.enableSessionTicketExtension=false.
        System.setProperty("jdk.tls.client.enableSessionTicketExtension", "false");
        SpringApplication.run(OrderImportApplication.class, args);
    }
}
