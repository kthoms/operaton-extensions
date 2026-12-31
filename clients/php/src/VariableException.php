<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

/** A value cannot be represented as (or decoded from) an Operaton typed variable. */
final class VariableException extends OperatonException
{
}
