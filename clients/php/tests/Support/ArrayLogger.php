<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Tests\Support;

use Psr\Log\AbstractLogger;

/** Records every log record with its placeholders replaced. */
final class ArrayLogger extends AbstractLogger
{
    /** @var list<array{level: string, message: string, context: array<mixed>}> */
    public array $records = [];

    public function log($level, string|\Stringable $message, array $context = []): void
    {
        $replace = [];
        foreach ($context as $key => $value) {
            if (is_scalar($value) || $value instanceof \Stringable) {
                $replace['{' . $key . '}'] = (string) $value;
            }
        }
        $this->records[] = ['level' => (string) $level, 'message' => strtr((string) $message, $replace), 'context' => $context];
    }

    /** @return list<string> the messages of a level */
    public function messages(string $level): array
    {
        return array_values(array_map(
            static fn (array $r): string => $r['message'],
            array_filter($this->records, static fn (array $r): bool => $r['level'] === $level),
        ));
    }
}
