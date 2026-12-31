<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Internal;

use Psr\Log\AbstractLogger;
use Psr\Log\LogLevel;

/**
 * The default logger: warnings and worse go to PHP's error log (standard error in the CLI), so that a
 * worker never fails silently. Inject any PSR-3 logger to change this.
 *
 * @internal
 */
final class StderrLogger extends AbstractLogger
{
    private const LEVELS = [
        LogLevel::DEBUG => 0, LogLevel::INFO => 1, LogLevel::NOTICE => 2, LogLevel::WARNING => 3,
        LogLevel::ERROR => 4, LogLevel::CRITICAL => 5, LogLevel::ALERT => 6, LogLevel::EMERGENCY => 7,
    ];

    public function log($level, string|\Stringable $message, array $context = []): void
    {
        $name = is_string($level) ? $level : 'error';
        if ((self::LEVELS[$name] ?? 4) < self::LEVELS[LogLevel::WARNING]) {
            return;
        }
        $replace = [];
        foreach ($context as $key => $value) {
            if (is_scalar($value) || $value instanceof \Stringable) {
                $replace['{' . $key . '}'] = (string) $value;
            }
        }
        error_log('operaton-external-task-client [' . $name . '] ' . strtr((string) $message, $replace));
    }
}
