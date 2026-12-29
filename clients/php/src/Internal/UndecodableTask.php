<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Internal;

use Kthoms\Operaton\ExternalTaskClient\ExternalTask;
use Kthoms\Operaton\ExternalTaskClient\VariableException;

/**
 * A task the engine locked but whose answer cannot be decoded (a variable that is not valid JSON, an
 * unparseable date ...). It carries what is needed to report the failure: `$task` has the id, the topic and
 * the retries, but no variables.
 *
 * @internal
 */
final class UndecodableTask
{
    public function __construct(
        public readonly ExternalTask $task,
        public readonly VariableException $cause,
    ) {
    }
}
