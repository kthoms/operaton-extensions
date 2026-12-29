<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

/** The engine could not be reached (connection refused, timeout, TLS error ...). */
final class EngineUnavailableException extends OperatonException
{
}
