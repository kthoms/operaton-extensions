<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Tests\Integration;

use Kthoms\Operaton\ExternalTaskClient\Example\StockReservation;
use Kthoms\Operaton\ExternalTaskClient\Tests\Support\Engine;
use PHPUnit\Framework\TestCase;

/** The example worker of `example/` against a real engine: the three orders of deploy_and_start.php. */
final class ExampleTest extends TestCase
{
    public function testTheExampleOrdersEndWhereTheProcessModelSendsThem(): void
    {
        $engine = new Engine();
        $engine->deploy(__DIR__ . '/../../example/order-fulfilment.bpmn');
        $order = static fn (array $lines): array => ['order' => ['type' => 'Json', 'value' => json_encode(['customer' => 'ACME', 'lines' => $lines], JSON_THROW_ON_ERROR)]];
        $ok = $engine->start('order-fulfilment', $order([['sku' => 'KEYBOARD-1', 'quantity' => 2], ['sku' => 'MONITOR-4K', 'quantity' => 1]]), 'ORD-1');
        $short = $engine->start('order-fulfilment', $order([['sku' => 'WEBCAM-HD', 'quantity' => 3]]), 'ORD-2');
        $unknown = $engine->start('order-fulfilment', $order([['sku' => 'TYPEWRITER-X', 'quantity' => 1]]), 'ORD-3');

        $client = StockReservation::client($engine->config());
        // the engine may hold tasks of other runs of this test: process until our three orders were seen
        $engine->await(static function () use ($client, $engine, $ok, $short, $unknown): bool {
            $client->runOnce();

            return $engine->call('GET', "/history/process-instance/$ok")['state'] === 'COMPLETED'
                && $engine->call('GET', "/history/process-instance/$short")['state'] === 'COMPLETED'
                && $engine->incidents($unknown) !== [];
        }, 'the three example orders');

        self::assertSame('orderConfirmed', $engine->endEvent($ok));
        $history = $engine->call('GET', "/history/variable-instance?processInstanceId=$ok&deserializeValues=false");
        self::assertIsArray($history);
        $byName = array_column($history, null, 'name');
        self::assertSame('RSV-ORD-1', $byName['reservationId']['value']);
        self::assertSame(3, $byName['reservedUnits']['value']);
        self::assertSame('Integer', $byName['reservedUnits']['type']);
        self::assertSame('Date', $byName['reservedAt']['type']);

        self::assertSame('orderBackordered', $engine->endEvent($short));
        $missing = array_column($engine->call('GET', "/history/variable-instance?processInstanceId=$short") ?? [], 'value', 'name');
        self::assertSame(['missingSku' => 'WEBCAM-HD', 'missingUnits' => 3], ['missingSku' => $missing['missingSku'], 'missingUnits' => $missing['missingUnits']]);

        $incidents = $engine->incidents($unknown);
        self::assertSame('failedExternalTask', $incidents[0]['incidentType']);
        self::assertStringContainsString('unknown product TYPEWRITER-X', (string) $incidents[0]['incidentMessage']);
    }
}
