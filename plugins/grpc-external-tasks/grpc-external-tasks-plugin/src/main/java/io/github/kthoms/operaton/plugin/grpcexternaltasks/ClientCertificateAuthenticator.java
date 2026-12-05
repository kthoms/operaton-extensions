/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

import java.util.Optional;
import java.util.function.Function;
import javax.naming.InvalidNameException;
import javax.naming.ldap.LdapName;
import javax.naming.ldap.Rdn;

/**
 * Authenticates the caller as the engine user whose id is the common name (CN) of the verified client
 * certificate. The TLS handshake has already checked the certificate against the server's trust store or CA
 * ({@code tls.trustStore} / {@code tls.caCertificate}); this only maps its subject to a user. Calls without
 * a client certificate are not authenticated here, so the next authenticator is asked.
 */
public final class ClientCertificateAuthenticator implements GrpcAuthenticator {

    private final Function<String, AuthenticatedUser> userResolver;

    /**
     * @param userResolver builds the {@link AuthenticatedUser} of the CN, normally
     *     {@code userId -> AuthenticatedUser.forUser(engine, userId)}
     */
    public ClientCertificateAuthenticator(Function<String, AuthenticatedUser> userResolver) {
        this.userResolver = userResolver;
    }

    @Override
    public Optional<AuthenticatedUser> authenticate(AuthenticationRequest request) throws GrpcAuthenticationException {
        if (request.peerCertificate().isEmpty()) {
            return Optional.empty();
        }
        String commonName = null;
        try {
            LdapName subject = new LdapName(
                    request.peerCertificate().get().getSubjectX500Principal().getName());
            for (int i = subject.size() - 1; i >= 0; i--) { // the most specific RDN is the last one
                Rdn rdn = subject.getRdn(i);
                if (rdn.getType().equalsIgnoreCase("CN")) {
                    commonName = String.valueOf(rdn.getValue());
                    break;
                }
            }
        } catch (InvalidNameException e) {
            throw new GrpcAuthenticationException("invalid credentials", e);
        }
        if (commonName == null || commonName.isBlank()) {
            throw new GrpcAuthenticationException("invalid credentials");
        }
        return Optional.of(userResolver.apply(commonName));
    }
}
