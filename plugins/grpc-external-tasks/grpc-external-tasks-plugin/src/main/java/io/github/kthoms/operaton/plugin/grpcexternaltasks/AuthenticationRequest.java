/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

import io.grpc.Metadata;
import java.security.cert.X509Certificate;
import java.util.Optional;

/**
 * What an authenticator sees of a call.
 *
 * @param headers the request headers (gRPC metadata); never log them, they carry credentials
 * @param peerCertificate the verified client certificate of the TLS connection, when there is one
 */
public record AuthenticationRequest(Metadata headers, Optional<X509Certificate> peerCertificate) {

    @Override
    public String toString() {
        return "AuthenticationRequest[peerCertificate=" + peerCertificate.isPresent() + "]";
    }
}
