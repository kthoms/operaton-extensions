Test-only TLS material for the Vector Store connector tests. The private keys protect nothing: they
exist so the tests can run a TLS server (the pgvector container and a stub embeddings endpoint) and
a client against it. Every store has the password "changeit".

ca.crt          CA that signed server.crt and client.crt (valid for 100 years)
other-ca.crt    an unrelated CA (to prove an untrusted CA is rejected)
server.crt/.key server certificate for localhost and 127.0.0.1; server.p12 is the same as a key store
client.crt      client certificate; client.pk8 its key (PKCS-8 DER, as the PostgreSQL driver reads it);
                client.p12 the same as a key store
trust.p12       trust store holding ca.crt

Regenerate with openssl (req -x509, x509 -req with subjectAltName, pkcs12 -export) and keytool -importcert.
