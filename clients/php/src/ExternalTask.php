<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

/**
 * A locked external task as fetched from the engine.
 *
 * `variables()` holds the decoded PHP values, `typedVariables()` the {@see Variable} objects (type and
 * value info included). `$raw` is the unmodified engine JSON, decoded as an array.
 */
final class ExternalTask
{
    /**
     * @param array<string, string>   $extensionProperties
     * @param array<string, Variable> $typedVariables
     * @param array<mixed>            $raw
     */
    public function __construct(
        public readonly string $id,
        public readonly string $topicName,
        public readonly ?string $workerId,
        public readonly ?string $processInstanceId,
        public readonly ?string $processDefinitionId,
        public readonly ?string $processDefinitionKey,
        public readonly ?string $processDefinitionVersionTag,
        public readonly ?string $activityId,
        public readonly ?string $activityInstanceId,
        public readonly ?string $executionId,
        public readonly ?string $businessKey,
        public readonly ?string $tenantId,
        public readonly int $priority,
        public readonly ?int $retries,
        public readonly ?string $errorMessage,
        public readonly ?\DateTimeImmutable $lockExpirationTime,
        public readonly array $extensionProperties,
        public readonly array $typedVariables,
        public readonly array $raw,
    ) {
    }

    /**
     * Variable values by name.
     *
     * @return array<string, mixed>
     */
    public function variables(): array
    {
        return array_map(static fn (Variable $v): mixed => $v->value, $this->typedVariables);
    }

    /** The value of variable `$name`, or `$default` if the task has no such variable. */
    public function getVariable(string $name, mixed $default = null): mixed
    {
        return isset($this->typedVariables[$name]) ? $this->typedVariables[$name]->value : $default;
    }

    public function getTypedVariable(string $name): ?Variable
    {
        return $this->typedVariables[$name] ?? null;
    }

    public function getExtensionProperty(string $name, ?string $default = null): ?string
    {
        return $this->extensionProperties[$name] ?? $default;
    }

    /**
     * Builds the task from one element of the `fetchAndLock` answer.
     *
     * @param array<mixed> $body
     */
    public static function fromRest(array $body): self
    {
        $id = $body['id'] ?? null;
        $topic = $body['topicName'] ?? null;
        if (!is_string($id) || $id === '' || !is_string($topic)) {
            throw new VariableException('an external task of the answer has no id or topicName');
        }
        $props = $body['extensionProperties'] ?? [];
        if (!is_array($props)) {
            throw new VariableException("task $id: extensionProperties is not an object");
        }
        $extension = [];
        foreach ($props as $key => $prop) {
            // engine versions answer an object, or a list of {name, value}
            if (is_array($prop) && isset($prop['name'])) {
                $extension[self::text($prop['name'])] = self::text($prop['value'] ?? '');
            } else {
                $extension[(string) $key] = self::text($prop);
            }
        }
        $variables = $body['variables'] ?? null;
        $lock = $body['lockExpirationTime'] ?? null;

        return new self(
            $id,
            $topic,
            self::str($body, 'workerId'),
            self::str($body, 'processInstanceId'),
            self::str($body, 'processDefinitionId'),
            self::str($body, 'processDefinitionKey'),
            self::str($body, 'processDefinitionVersionTag'),
            self::str($body, 'activityId'),
            self::str($body, 'activityInstanceId'),
            self::str($body, 'executionId'),
            self::str($body, 'businessKey'),
            self::str($body, 'tenantId'),
            self::int($body, 'priority') ?? 0,
            self::int($body, 'retries'),
            self::str($body, 'errorMessage'),
            is_string($lock) && $lock !== '' ? Variable::parseDate($lock) : null,
            $extension,
            Variable::decodeAll(is_array($variables) ? $variables : null),
            $body,
        );
    }

    /** @param array<mixed> $body */
    private static function str(array $body, string $key): ?string
    {
        $value = $body[$key] ?? null;

        return $value === null ? null : self::text($value);
    }

    /** @param array<mixed> $body */
    private static function int(array $body, string $key): ?int
    {
        $value = $body[$key] ?? null;
        if ($value === null) {
            return null;
        }
        if (!is_int($value) && !(is_numeric($value) && (float) $value === floor((float) $value))) {
            throw new VariableException("an external task has a non-integer $key");
        }

        return (int) $value;
    }

    private static function text(mixed $value): string
    {
        if (is_string($value)) {
            return $value;
        }
        if (is_scalar($value)) {
            return (string) $value;
        }
        throw new VariableException('an external task has a text property that is not a string');
    }
}
