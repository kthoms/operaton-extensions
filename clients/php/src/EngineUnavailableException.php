<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

/**
 * The engine could not be reached (connection refused, timeout, TLS error ...).
 *
 * `$requestNotSent` is true only when the request certainly never left this process (the connection was
 * not established); after a timeout or a dropped connection it is false, because the engine may have
 * received and executed the request.
 */
final class EngineUnavailableException extends OperatonException
{
    public function __construct(
        string $message,
        public readonly bool $requestNotSent = false,
        int $code = 0,
        ?\Throwable $previous = null,
    ) {
        parent::__construct($message, $code, $previous);
    }
}
