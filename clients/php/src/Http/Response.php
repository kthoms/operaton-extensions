<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Http;

/** One HTTP answer: the status and the body, byte for byte. */
final class Response
{
    public function __construct(
        public readonly int $status,
        public readonly string $body = '',
    ) {
    }

    public function isSuccess(): bool
    {
        return $this->status >= 200 && $this->status < 300;
    }
}
