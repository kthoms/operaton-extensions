<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Internal;

/**
 * An entry of a fetch answer without an id or topic name. It cannot be reported to the engine (there is no
 * id to address); the client logs it and handles the rest of the batch.
 *
 * @internal
 */
final class MalformedTask
{
    public function __construct(public readonly string $problem)
    {
    }
}
