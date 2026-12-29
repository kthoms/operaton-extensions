<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

/**
 * A typed process variable: PHP `$value`, engine `$type` and `$valueInfo`.
 *
 * The REST API carries every variable as `{"value": ..., "type": ..., "valueInfo": {...}}`. A plain PHP
 * value is mapped to its natural type by {@see Variable::of()}; the factories choose a type explicitly.
 *
 * | Type    | PHP value                    | Notes |
 * |---------|------------------------------|-------|
 * | String  | `string`                     | |
 * | Boolean | `bool`                       | |
 * | Integer | `int`                        | 32 bit; larger ints are sent as Long |
 * | Long    | `int`                        | 64 bit |
 * | Double  | `float`                      | NaN and infinity are refused |
 * | Date    | `DateTimeInterface`          | sent as `yyyy-MM-dd'T'HH:mm:ss.SSSZ`; read as `DateTimeImmutable` |
 * | Json    | array, `stdClass`, scalars   | read with `json_decode(..., true)`: an empty object comes back as `[]`; integers beyond 64 bit come back as strings |
 * | Object  | `string` (serialised form)   | with the object type name and data format |
 * | File    | `string` (bytes)             | with file name, MIME type, encoding; content is fetched with `TaskService::downloadFile()` |
 * | Bytes   | `string` (bytes)             | |
 * | Null    | `null`                       | |
 *
 * Other engine types (`Short`, `Xml`, ...) are kept as they arrive. A PHP `string` is always a String:
 * binary data needs {@see Variable::bytes()}.
 */
final class Variable
{
    public const INT_MIN = -2147483648;
    public const INT_MAX = 2147483647;

    private const DATE_FORMAT = 'Y-m-d\TH:i:s.vO';

    /**
     * @param array<mixed> $valueInfo
     */
    public function __construct(
        public readonly mixed $value,
        public readonly string $type,
        public readonly array $valueInfo = [],
    ) {
    }

    public static function string(string $value): self
    {
        return new self($value, 'String');
    }

    public static function boolean(bool $value): self
    {
        return new self($value, 'Boolean');
    }

    public static function integer(int $value): self
    {
        if ($value < self::INT_MIN || $value > self::INT_MAX) {
            throw new VariableException("$value does not fit Integer (32 bit): use Variable::long()");
        }

        return new self($value, 'Integer');
    }

    public static function long(int $value): self
    {
        return new self($value, 'Long');
    }

    public static function double(int|float $value): self
    {
        if (is_nan((float) $value) || is_infinite((float) $value)) {
            throw new VariableException('a Double variable cannot be NaN or infinite');
        }

        return new self((float) $value, 'Double');
    }

    public static function date(\DateTimeInterface $value): self
    {
        return new self($value, 'Date');
    }

    /** A JSON document; `$value` is anything `json_encode` accepts. */
    public static function json(mixed $value): self
    {
        self::encodeJson($value);

        return new self($value, 'Json');
    }

    /** A serialised (Java) object: its serialised text, class name and data format. */
    public static function object(string $serialized, string $objectTypeName, string $serializationDataFormat = 'application/json'): self
    {
        if ($objectTypeName === '') {
            throw new VariableException('an Object variable needs its object type name');
        }

        return new self($serialized, 'Object', [
            'objectTypeName' => $objectTypeName,
            'serializationDataFormat' => $serializationDataFormat,
        ]);
    }

    public static function file(string $content, string $filename, ?string $mimeType = null, ?string $encoding = null): self
    {
        if ($filename === '') {
            throw new VariableException('a File variable needs a file name');
        }
        $info = ['filename' => $filename];
        if ($mimeType !== null && $mimeType !== '') {
            $info['mimeType'] = $mimeType;
        }
        if ($encoding !== null && $encoding !== '') {
            $info['encoding'] = $encoding;
        }

        return new self($content, 'File', $info);
    }

    /** Binary data (a PHP `string` holding bytes). */
    public static function bytes(string $value): self
    {
        return new self($value, 'Bytes');
    }

    public static function null(): self
    {
        return new self(null, 'Null');
    }

    /**
     * The variable for a plain PHP value, by its natural type: `bool` Boolean, `int` Integer (Long outside
     * 32 bit), `float` Double, `string` String, `DateTimeInterface` Date, array or `stdClass` Json, `null`
     * Null; a Variable is returned unchanged. Anything else raises instead of guessing.
     */
    public static function of(mixed $value): self
    {
        return match (true) {
            $value instanceof self => $value,
            $value === null => self::null(),
            is_bool($value) => self::boolean($value),
            is_int($value) => $value >= self::INT_MIN && $value <= self::INT_MAX ? self::integer($value) : self::long($value),
            is_float($value) => self::double($value),
            is_string($value) => self::string($value),
            $value instanceof \DateTimeInterface => self::date($value),
            is_array($value), $value instanceof \stdClass => self::json($value),
            default => throw new VariableException(sprintf(
                'cannot map %s to an Operaton variable type; use a Variable factory (Variable::string, ::json, ::object, ::file, ...)',
                get_debug_type($value),
            )),
        };
    }

    /**
     * Variables as the REST `variables` object. An empty map is an empty JSON object.
     *
     * @param array<string, mixed>|null $variables plain values or Variable objects, by name
     */
    public static function encodeAll(?array $variables): \stdClass
    {
        $out = new \stdClass();
        foreach ($variables ?? [] as $name => $value) {
            if (!is_string($name) || $name === '') {
                throw new VariableException('variable names must be non-empty strings');
            }
            $out->{$name} = self::of($value)->toRest();
        }

        return $out;
    }

    /**
     * @param array<mixed>|null $body the REST `variables` object, decoded as an array
     *
     * @return array<string, self>
     */
    public static function decodeAll(?array $body): array
    {
        $out = [];
        foreach ($body ?? [] as $name => $variable) {
            if (!is_array($variable)) {
                throw new VariableException("variable $name is not an object");
            }
            try {
                $out[(string) $name] = self::fromRest($variable);
            } catch (VariableException $e) {
                throw new VariableException("variable $name: " . $e->getMessage(), 0, $e);
            }
        }

        return $out;
    }

    /**
     * The REST representation.
     *
     * @return array<string, mixed>
     */
    public function toRest(): array
    {
        $value = $this->value;
        if ($this->type === 'Date' && $value instanceof \DateTimeInterface) {
            $value = self::formatDate($value);
        } elseif ($this->type === 'Json') {
            $value = self::encodeJson($value);
        } elseif (($this->type === 'File' || $this->type === 'Bytes') && is_string($value)) {
            $value = base64_encode($value);
        } elseif (is_float($value) && (is_nan($value) || is_infinite($value))) {
            throw new VariableException('a Double variable cannot be NaN or infinite');
        }
        $body = ['value' => $value, 'type' => $this->type];
        if ($this->valueInfo !== []) {
            $body['valueInfo'] = $this->valueInfo;
        }

        return $body;
    }

    /**
     * Decodes the REST representation (as fetched with `deserializeValues=false`).
     *
     * @param array<mixed> $body
     */
    public static function fromRest(array $body): self
    {
        if (!isset($body['type']) || !is_string($body['type'])) {
            throw new VariableException('not a typed variable: ' . json_encode($body));
        }
        $type = $body['type'];
        $value = $body['value'] ?? null;
        $info = $body['valueInfo'] ?? [];
        if (!is_array($info)) {
            throw new VariableException("variable of type $type has a valueInfo that is not an object");
        }
        if ($value !== null) {
            $value = match ($type) {
                'Json' => is_string($value) ? self::decodeJson($value) : $value,
                'Date' => is_string($value) ? self::parseDate($value) : $value,
                'Bytes', 'File' => is_string($value) ? self::decodeBase64($value, $type) : $value,
                'Integer', 'Long', 'Short' => is_int($value) ? $value : (is_float($value) && floor($value) === $value ? (int) $value : $value),
                'Double' => is_int($value) ? (float) $value : $value,
                default => $value,
            };
        }

        return new self($value, $type, $info);
    }

    /** Formats as the engine does: `2026-01-31T12:00:00.000+0000`. */
    public static function formatDate(\DateTimeInterface $value): string
    {
        return $value->format(self::DATE_FORMAT);
    }

    /** Parses the engine's date format: milliseconds optional, `+0000`, `+00:00` or `Z`. */
    public static function parseDate(string $text): \DateTimeImmutable
    {
        foreach ([self::DATE_FORMAT, 'Y-m-d\TH:i:sO', 'Y-m-d\TH:i:s.vP', 'Y-m-d\TH:i:sP'] as $format) {
            $date = \DateTimeImmutable::createFromFormat('!' . $format, $text);
            if ($date !== false && \DateTimeImmutable::getLastErrors() === false) {
                return $date;
            }
        }
        if (preg_match('/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d{1,9})?(Z|[+-]\d\d:?\d\d)$/', $text) === 1) {
            try {
                return new \DateTimeImmutable($text);
            } catch (\Exception $e) {
                throw new VariableException("not an engine date: '$text'", 0, $e);
            }
        }
        throw new VariableException("not an engine date: '$text'");
    }

    private static function encodeJson(mixed $value): string
    {
        try {
            return json_encode($value, JSON_THROW_ON_ERROR | JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE | JSON_PRESERVE_ZERO_FRACTION);
        } catch (\JsonException $e) {
            throw new VariableException('not JSON serialisable: ' . $e->getMessage(), 0, $e);
        }
    }

    private static function decodeJson(string $text): mixed
    {
        try {
            return json_decode($text, true, 512, JSON_THROW_ON_ERROR | JSON_BIGINT_AS_STRING);
        } catch (\JsonException $e) {
            throw new VariableException('a Json variable does not hold valid JSON: ' . $e->getMessage(), 0, $e);
        }
    }

    private static function decodeBase64(string $text, string $type): string
    {
        $bytes = base64_decode($text, true);
        if ($bytes === false) {
            throw new VariableException("a $type variable does not hold valid base64");
        }

        return $bytes;
    }
}
