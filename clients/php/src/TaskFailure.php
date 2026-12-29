<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

/**
 * Thrown by a handler to fail its task with explicit retry settings; any other exception fails the
 * task with default settings. Unset (`null`) values use the retry rules of `handleFailure`.
 */
final class TaskFailure extends OperatonException
{
    public function __construct(
        string $message,
        public readonly ?string $details = null,
        public readonly ?int $retries = null,
        public readonly int|float|null $retryTimeout = null,
    ) {
        parent::__construct($message);
    }
}
