<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

/**
 * A task service call was made in a state where it is not allowed, for example completing a task
 * that was already completed or reported as failed.
 */
final class TaskServiceException extends OperatonException
{
}
