<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Http;

/** One HTTP request of the client. */
final class Request
{
    /**
     * @param array<string, string> $headers
     * @param float                 $timeout seconds for the whole request
     */
    public function __construct(
        public readonly string $method,
        public readonly string $url,
        #[\SensitiveParameter] public readonly array $headers = [],
        public readonly ?string $body = null,
        public readonly float $timeout = 30.0,
    ) {
    }

    /** The text form never contains headers: they carry credentials. */
    public function __toString(): string
    {
        return $this->method . ' ' . $this->url;
    }
}
