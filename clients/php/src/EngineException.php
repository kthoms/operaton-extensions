<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

/**
 * The engine answered with a status outside 2xx (a redirect included: redirects are not followed),
 * or with a 2xx answer that cannot be read.
 *
 * `$status` is the HTTP status, `$errorType` and `$engineMessage` come from the engine's JSON error
 * body (`type` and `message`) when there is one, `$body` is the raw answer.
 */
final class EngineException extends OperatonException
{
    public function __construct(
        public readonly int $status,
        public readonly string $engineMessage,
        public readonly ?string $errorType = null,
        public readonly ?string $method = null,
        public readonly ?string $url = null,
        public readonly string $body = '',
    ) {
        $where = $method !== null && $url !== null ? " ($method $url)" : '';
        $kind = $errorType !== null ? " $errorType:" : '';
        parent::__construct("engine answered $status$kind $engineMessage$where", $status);
    }
}
