<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Example;

use Kthoms\Operaton\ExternalTaskClient\BpmnError;
use Kthoms\Operaton\ExternalTaskClient\ClientConfig;
use Kthoms\Operaton\ExternalTaskClient\ExternalTask;
use Kthoms\Operaton\ExternalTaskClient\ExternalTaskClient;
use Kthoms\Operaton\ExternalTaskClient\TaskFailure;
use Kthoms\Operaton\ExternalTaskClient\TaskService;
use Kthoms\Operaton\ExternalTaskClient\Variable;

/**
 * The handler of the topic `reserve-stock` of the process `order-fulfilment`: it reserves every line of
 * the order in a (simulated) warehouse and completes the task, or throws a BPMN error the process model
 * routes to "Order backordered", or fails the task for an unknown product.
 */
final class StockReservation
{
    public const TOPIC = 'reserve-stock';

    /** @param array<string, int> $stock units on hand by SKU; reserving reduces them */
    public function __construct(private array $stock = ['KEYBOARD-1' => 25, 'MONITOR-4K' => 2, 'WEBCAM-HD' => 0])
    {
    }

    /** Subscribes a new handler to a client for the engine at `$config`. */
    public static function client(ClientConfig $config, ?self $handler = null): ExternalTaskClient
    {
        $client = new ExternalTaskClient($config);
        $client->subscribe(
            self::TOPIC,
            $handler ?? new self(),
            lockDuration: 30,
            variables: ['order'],
            processDefinitionKey: 'order-fulfilment',
        );

        return $client;
    }

    /** @return array<string, mixed> variables that complete the task */
    public function __invoke(ExternalTask $task, TaskService $service): array
    {
        /** @var array{customer?: string, lines?: list<array{sku: string, quantity: int}>}|null $order */
        $order = $task->getVariable('order');
        $lines = $order['lines'] ?? [];
        if ($lines === []) {
            throw new TaskFailure('the order has no lines', retries: 0); // a data error: open an incident now
        }

        foreach ($lines as $line) {
            if (!array_key_exists($line['sku'], $this->stock)) {
                // retries 0: the engine opens an incident, an operator fixes the order data
                throw new TaskFailure("unknown product {$line['sku']}", retries: 0);
            }
            if ($this->stock[$line['sku']] < $line['quantity']) {
                throw new BpmnError(
                    'OUT_OF_STOCK',
                    "{$line['sku']}: {$line['quantity']} ordered, {$this->stock[$line['sku']]} on hand",
                    ['missingSku' => $line['sku'], 'missingUnits' => $line['quantity'] - $this->stock[$line['sku']]],
                );
            }
        }
        foreach ($lines as $line) {
            $this->stock[$line['sku']] -= $line['quantity'];
        }

        return [
            'reservationId' => 'RSV-' . ($task->businessKey ?? $task->processInstanceId),
            'reservedUnits' => Variable::integer(array_sum(array_column($lines, 'quantity'))),
            'reservedAt' => Variable::date(new \DateTimeImmutable()),
        ];
    }
}
