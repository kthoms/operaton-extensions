<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

/**
 * Thrown by a handler to end its task with a BPMN error: the client reports it with
 * `handleBpmnError` and the process model catches it with an error boundary event.
 */
final class BpmnError extends OperatonException
{
    /**
     * @param array<string, mixed>|null $variables variables passed to the process with the error
     */
    public function __construct(
        public readonly string $errorCode,
        string $errorMessage = '',
        public readonly ?array $variables = null,
    ) {
        parent::__construct($errorMessage);
    }
}
