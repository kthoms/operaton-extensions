<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Tests\Unit;

use Kthoms\Operaton\ExternalTaskClient\Variable;
use Kthoms\Operaton\ExternalTaskClient\VariableException;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\TestCase;

final class VariableTest extends TestCase
{
    /** @return iterable<string, array{mixed, string, mixed}> */
    public static function naturalTypes(): iterable
    {
        yield 'string' => ['text', 'String', 'text'];
        yield 'bool' => [true, 'Boolean', true];
        yield 'int' => [42, 'Integer', 42];
        yield 'int max' => [2147483647, 'Integer', 2147483647];
        yield 'int min' => [-2147483648, 'Integer', -2147483648];
        yield 'beyond 32 bit' => [2147483648, 'Long', 2147483648];
        yield 'below 32 bit' => [-2147483649, 'Long', -2147483649];
        yield 'int64 max' => [PHP_INT_MAX, 'Long', PHP_INT_MAX];
        yield 'float' => [1.5, 'Double', 1.5];
        yield 'float without fraction' => [3.0, 'Double', 3.0];
        yield 'null' => [null, 'Null', null];
        yield 'list' => [[1, 'a'], 'Json', '[1,"a"]'];
        yield 'map' => [['a' => 1], 'Json', '{"a":1}'];
        yield 'empty object' => [new \stdClass(), 'Json', '{}'];
        yield 'date-like string stays a string' => ['2026-01-31T12:00:00.000+0000', 'String', '2026-01-31T12:00:00.000+0000'];
        yield 'numeric string stays a string' => ['42', 'String', '42'];
    }

    #[DataProvider('naturalTypes')]
    public function testPlainValuesKeepTheirNaturalType(mixed $value, string $type, mixed $wire): void
    {
        $rest = Variable::of($value)->toRest();

        self::assertSame($type, $rest['type']);
        self::assertSame($wire, $rest['value']);
    }

    public function testFloatsKeepTheirZeroFractionInJson(): void
    {
        self::assertSame('{"price":10.0}', Variable::json(['price' => 10.0])->toRest()['value']);
    }

    public function testAVariableIsReturnedUnchanged(): void
    {
        $variable = Variable::long(1);

        self::assertSame($variable, Variable::of($variable));
    }

    public function testUnknownObjectsAreRefusedInsteadOfGuessed(): void
    {
        $this->expectException(VariableException::class);
        $this->expectExceptionMessage('cannot map ArrayObject');

        Variable::of(new \ArrayObject([]));
    }

    public function testIntegerRefusesValuesBeyond32Bit(): void
    {
        $this->expectException(VariableException::class);

        Variable::integer(2147483648);
    }

    #[DataProvider('nonFinite')]
    public function testDoubleRefusesNanAndInfinity(float $value): void
    {
        $this->expectException(VariableException::class);

        Variable::double($value);
    }

    /** @return iterable<string, array{float}> */
    public static function nonFinite(): iterable
    {
        yield 'nan' => [NAN];
        yield 'inf' => [INF];
        yield 'negative inf' => [-INF];
    }

    public function testJsonRefusesWhatCannotBeEncoded(): void
    {
        $this->expectException(VariableException::class);
        $this->expectExceptionMessage('not JSON serialisable');

        Variable::json(["bad \xB1 utf8"]);
    }

    public function testDatesAreSentInTheEnginesFormat(): void
    {
        $utc = new \DateTimeImmutable('2026-01-31T12:00:00.123456+00:00');
        $plus = new \DateTimeImmutable('2026-01-31T12:00:00+05:30');
        $minus = new \DateTimeImmutable('1969-12-31T23:59:59.9-03:00');

        self::assertSame('2026-01-31T12:00:00.123+0000', Variable::date($utc)->toRest()['value']);
        self::assertSame('2026-01-31T12:00:00.000+0530', Variable::date($plus)->toRest()['value']);
        self::assertSame('1969-12-31T23:59:59.900-0300', Variable::date($minus)->toRest()['value']);
        self::assertSame('2026-01-31T12:00:00.000+0000', Variable::of(new \DateTime('2026-01-31T12:00:00Z'))->toRest()['value']);
    }

    #[DataProvider('engineDates')]
    public function testDatesAreParsedInEveryFormTheEngineAnswers(string $text, string $expectedUtc): void
    {
        $date = Variable::parseDate($text);

        self::assertSame($expectedUtc, $date->setTimezone(new \DateTimeZone('UTC'))->format('Y-m-d\TH:i:s.v'));
    }

    /** @return iterable<string, array{string, string}> */
    public static function engineDates(): iterable
    {
        yield 'engine form' => ['2026-01-31T12:00:00.000+0000', '2026-01-31T12:00:00.000'];
        yield 'offset without colon' => ['2026-01-31T12:00:00.250+0200', '2026-01-31T10:00:00.250'];
        yield 'offset with colon' => ['2026-01-31T12:00:00.250+02:00', '2026-01-31T10:00:00.250'];
        yield 'no milliseconds' => ['2026-01-31T12:00:00+0000', '2026-01-31T12:00:00.000'];
        yield 'zulu' => ['2026-01-31T12:00:00.5Z', '2026-01-31T12:00:00.500'];
        yield 'before 1970' => ['1969-12-31T23:59:59.000+0000', '1969-12-31T23:59:59.000'];
    }

    public function testAnUnparsableDateFailsLoudly(): void
    {
        $this->expectException(VariableException::class);
        $this->expectExceptionMessage("not an engine date: 'yesterday'");

        Variable::parseDate('yesterday');
    }

    public function testBytesAndFilesTravelAsBase64AndComeBackByteForByte(): void
    {
        $bytes = "\x00\xFF\x10binary\r\n\x80";

        $rest = Variable::bytes($bytes)->toRest();
        self::assertSame(base64_encode($bytes), $rest['value']);
        self::assertSame($bytes, Variable::fromRest($rest)->value);

        $file = Variable::file('a,b', 'data.csv', 'text/csv', 'UTF-8')->toRest();
        self::assertSame(['filename' => 'data.csv', 'mimeType' => 'text/csv', 'encoding' => 'UTF-8'], $file['valueInfo']);
        self::assertSame('a,b', Variable::fromRest($file)->value);
    }

    public function testObjectKeepsItsSerialisedFormAndTypeName(): void
    {
        $rest = Variable::object('{"a":1}', 'com.acme.Order')->toRest();

        self::assertSame('{"a":1}', $rest['value']);
        self::assertSame('Object', $rest['type']);
        self::assertSame(['objectTypeName' => 'com.acme.Order', 'serializationDataFormat' => 'application/json'], $rest['valueInfo']);
    }

    public function testFromRestDecodesEveryType(): void
    {
        $json = Variable::fromRest(['type' => 'Json', 'value' => '{"a":{"b":[1,2]},"e":{}}']);
        self::assertSame(['a' => ['b' => [1, 2]], 'e' => []], $json->value);

        $date = Variable::fromRest(['type' => 'Date', 'value' => '2026-01-31T12:00:00.000+0100']);
        self::assertInstanceOf(\DateTimeImmutable::class, $date->value);
        self::assertSame('2026-01-31T12:00:00.000+0100', Variable::formatDate($date->value));

        self::assertSame(7, Variable::fromRest(['type' => 'Long', 'value' => 7])->value);
        self::assertSame(3.0, Variable::fromRest(['type' => 'Double', 'value' => 3])->value);
        self::assertNull(Variable::fromRest(['type' => 'Null', 'value' => null])->value);
        self::assertNull(Variable::fromRest(['type' => 'File', 'value' => null, 'valueInfo' => ['filename' => 'x']])->value);
        self::assertSame(['filename' => 'x'], Variable::fromRest(['type' => 'File', 'value' => null, 'valueInfo' => ['filename' => 'x']])->valueInfo);
    }

    public function testOtherEngineTypesAreKeptAsTheyArrive(): void
    {
        $xml = Variable::fromRest(['type' => 'Xml', 'value' => '<a/>']);

        self::assertSame('Xml', $xml->type);
        self::assertSame('<a/>', $xml->value);
        self::assertSame(['value' => '<a/>', 'type' => 'Xml'], $xml->toRest());
    }

    public function testHugeJsonIntegersAreNotRoundedToFloats(): void
    {
        $decoded = Variable::fromRest(['type' => 'Json', 'value' => '{"id":123456789012345678901234567890}'])->value;

        self::assertSame(['id' => '123456789012345678901234567890'], $decoded);
    }

    /** @return iterable<string, array<string, mixed>> */
    public static function malformed(): iterable
    {
        yield 'no type' => [['value' => 1]];
        yield 'invalid json' => [['type' => 'Json', 'value' => '{nope']];
        yield 'invalid base64' => [['type' => 'Bytes', 'value' => '***']];
        yield 'invalid date' => [['type' => 'Date', 'value' => 'tomorrow']];
        yield 'info not an object' => [['type' => 'String', 'value' => 'x', 'valueInfo' => 'no']];
    }

    /** @param array<mixed> $body */
    #[DataProvider('malformed')]
    public function testMalformedVariablesFailLoudly(array $body): void
    {
        $this->expectException(VariableException::class);

        Variable::fromRest($body);
    }

    public function testEncodeAllMakesAnEmptyMapAnObjectAndRefusesBadNames(): void
    {
        self::assertSame('{}', json_encode(Variable::encodeAll(null)));
        self::assertSame('{}', json_encode(Variable::encodeAll([])));
        self::assertSame(
            '{"a":{"value":1,"type":"Integer"},"b":{"value":"{\\"k\\":1}","type":"Json"}}',
            json_encode(Variable::encodeAll(['a' => 1, 'b' => Variable::json(['k' => 1])])),
        );

        $this->expectException(VariableException::class);
        Variable::encodeAll([0 => 'x']);
    }

    public function testDecodeAllKeepsTypeAndValue(): void
    {
        $all = Variable::decodeAll(['n' => ['type' => 'Long', 'value' => 5], 's' => ['type' => 'String', 'value' => 'x']]);

        self::assertSame(['n' => 5, 's' => 'x'], array_map(static fn (Variable $v): mixed => $v->value, $all));
        self::assertSame('Long', $all['n']->type);
        self::assertSame([], Variable::decodeAll(null));
    }
}
