<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Tests\Unit;

use Kthoms\Operaton\ExternalTaskClient\BpmnError;
use Kthoms\Operaton\ExternalTaskClient\Example\StockReservation;
use Kthoms\Operaton\ExternalTaskClient\ExternalTask;
use Kthoms\Operaton\ExternalTaskClient\TaskFailure;
use Kthoms\Operaton\ExternalTaskClient\Tests\Support\FakeTransport;
use Kthoms\Operaton\ExternalTaskClient\Tests\Support\Tasks;
use PHPUnit\Framework\TestCase;

/** The example's handler without an engine. */
final class ExampleHandlerTest extends TestCase
{
    /** @param list<array{sku: string, quantity: int}> $lines */
    private static function task(array $lines): ExternalTask
    {
        return Tasks::task('t1', StockReservation::TOPIC, [
            'businessKey' => 'ORD-9',
            'variables' => ['order' => ['type' => 'Json', 'value' => json_encode(['customer' => 'ACME', 'lines' => $lines], JSON_THROW_ON_ERROR)]],
        ]);
    }

    private static function service(): \Kthoms\Operaton\ExternalTaskClient\TaskService
    {
        return Tasks::service(new FakeTransport());
    }

    public function testReservesEveryLineAndReducesTheStock(): void
    {
        $handler = new StockReservation(['A' => 5, 'B' => 1]);

        $result = $handler(self::task([['sku' => 'A', 'quantity' => 3], ['sku' => 'B', 'quantity' => 1]]), self::service());

        self::assertSame('RSV-ORD-9', $result['reservationId']);
        self::assertSame(4, $result['reservedUnits']->value);
        self::assertSame('Integer', $result['reservedUnits']->type);
        self::assertSame('Date', $result['reservedAt']->type);

        $this->expectException(BpmnError::class);
        $this->expectExceptionMessage('A: 3 ordered, 2 on hand');
        $handler(self::task([['sku' => 'A', 'quantity' => 3]]), self::service());
    }

    public function testNothingIsReservedWhenOneLineIsShort(): void
    {
        $handler = new StockReservation(['A' => 5, 'B' => 0]);

        try {
            $handler(self::task([['sku' => 'A', 'quantity' => 2], ['sku' => 'B', 'quantity' => 4]]), self::service());
            self::fail('expected a BpmnError');
        } catch (BpmnError $e) {
            self::assertSame('OUT_OF_STOCK', $e->errorCode);
            self::assertSame(['missingSku' => 'B', 'missingUnits' => 4], $e->variables);
        }
        self::assertSame(5, $handler(self::task([['sku' => 'A', 'quantity' => 5]]), self::service())['reservedUnits']->value, 'line A was not reserved by the failed order');
    }

    public function testUnknownProductsAndEmptyOrdersFailTheTaskWithoutRetries(): void
    {
        $handler = new StockReservation(['A' => 1]);

        foreach ([[['sku' => 'ZZZ', 'quantity' => 1]], []] as $lines) {
            try {
                $handler(self::task($lines), self::service());
                self::fail('expected a TaskFailure');
            } catch (TaskFailure $e) {
                self::assertSame(0, $e->retries);
            }
        }
    }
}
