<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

/**
 * Authentication for the engine REST API: HTTP basic or a bearer token.
 *
 * Secrets never appear in an error message or in the text form of this object (`var_dump`,
 * `print_r`, `(string)`).
 */
final class Auth implements \Stringable
{
    /** @param \Closure(): string|string $secret */
    private function __construct(
        private readonly string $scheme,
        private readonly ?string $user,
        #[\SensitiveParameter] private readonly \Closure|string $secret,
    ) {
    }

    /** HTTP basic authentication. A user without a password is refused, not sent as no authentication. */
    public static function basic(string $user, #[\SensitiveParameter] string $password): self
    {
        if ($user === '' || str_contains($user, ':')) {
            throw new ConfigurationException('basic authentication needs a user name without a colon');
        }
        if ($password === '') {
            throw new ConfigurationException('basic authentication needs a password');
        }

        return new self('Basic', $user, $password);
    }

    /**
     * Bearer token authentication. `$token` is a string or a closure returning the current token:
     * the closure runs for every request, so a refreshing token provider works without rebuilding
     * the client.
     *
     * @param \Closure(): string|string $token
     */
    public static function bearer(#[\SensitiveParameter] \Closure|string $token): self
    {
        if (is_string($token)) {
            self::checkToken($token);
        }

        return new self('Bearer', null, $token);
    }

    /** The value of the `Authorization` header for one request. */
    public function headerValue(): string
    {
        $secret = $this->secret instanceof \Closure ? ($this->secret)() : $this->secret;
        if ($this->scheme === 'Basic') {
            return 'Basic ' . base64_encode($this->user . ':' . $secret);
        }
        self::checkToken($secret);

        return 'Bearer ' . $secret;
    }

    public function __toString(): string
    {
        return $this->scheme === 'Basic' ? "Auth(basic, user={$this->user}, password=***)" : 'Auth(bearer, token=***)';
    }

    /** @return array<string, string> */
    public function __debugInfo(): array
    {
        return ['auth' => (string) $this];
    }

    private static function checkToken(#[\SensitiveParameter] string $token): void
    {
        if ($token === '') {
            throw new ConfigurationException('the bearer token is empty');
        }
        if (preg_match('/[\x00-\x20\x7f]/', $token) === 1) {
            throw new ConfigurationException('the bearer token contains a space or a control character');
        }
    }
}
