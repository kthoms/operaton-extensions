Self-signed certificate (CN=localhost, SAN localhost and 127.0.0.1) and key for the TLS test against a throw-away redis container. Test data only; it protects nothing.

other-name.crt / other-name.key: self-signed certificate (CN=redis.invalid, SAN redis.invalid only) for the host name verification test: connecting to localhost must be refused when verifyHostname is on and accepted when it is off. Test data only.
