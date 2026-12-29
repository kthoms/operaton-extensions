<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

/**
 * Thrown by a handler to end its task with a BPMN error: the client reports it with
 * `handleBpmnError` and the process model catches it with an error boundary event.
 *
 * It deliberately does not extend {@see OperatonException}, the base class of the errors the client raises
 * itself (engine, configuration, variables ...): a handler's `catch (OperatonException)` around a task
 * service call must not swallow the BPMN error.
 */
final class BpmnError extends \RuntimeException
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
