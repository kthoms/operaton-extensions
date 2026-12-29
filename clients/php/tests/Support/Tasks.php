<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Tests\Support;

use Kthoms\Operaton\ExternalTaskClient\ClientConfig;
use Kthoms\Operaton\ExternalTaskClient\ExternalTask;
use Kthoms\Operaton\ExternalTaskClient\ExternalTaskClient;
use Kthoms\Operaton\ExternalTaskClient\Http\Response;
use Kthoms\Operaton\ExternalTaskClient\Internal\EngineApi;
use Kthoms\Operaton\ExternalTaskClient\TaskService;
use Psr\Log\NullLogger;

/** Builders shared by the unit tests. */
final class Tasks
{
    public const BASE = 'http://engine.test/engine-rest';

    /**
     * @param array<string, mixed> $extra
     *
     * @return array<string, mixed>
     */
    public static function rest(string $id = 't1', string $topic = 'demo', array $extra = []): array
    {
        return $extra + [
            'id' => $id,
            'topicName' => $topic,
            'workerId' => 'w',
            'processInstanceId' => 'pi-1',
            'processDefinitionId' => 'pd-1',
            'processDefinitionKey' => 'demo-process',
            'activityId' => 'Activity_1',
            'activityInstanceId' => 'ai-1',
            'executionId' => 'ex-1',
            'retries' => null,
            'priority' => 0,
            'lockExpirationTime' => '2026-01-31T12:00:00.000+0000',
            'variables' => ['amount' => ['value' => 12, 'type' => 'Integer', 'valueInfo' => []]],
            'extensionProperties' => [],
        ];
    }

    /** @param array<string, mixed> $extra */
    public static function task(string $id = 't1', string $topic = 'demo', array $extra = []): ExternalTask
    {
        return ExternalTask::fromRest(self::rest($id, $topic, $extra));
    }

    public static function empty(): Response
    {
        return FakeTransport::json([]);
    }

    /** @param list<array<string, mixed>> $tasks */
    public static function fetched(array $tasks): Response
    {
        return FakeTransport::json($tasks);
    }

    public static function config(?ClientConfig $config = null): ClientConfig
    {
        return $config ?? new ClientConfig(baseUrl: self::BASE, workerId: 'worker-1');
    }

    public static function service(FakeTransport $transport, ?ExternalTask $task = null, ?ClientConfig $config = null): TaskService
    {
        $config = self::config($config);

        return new TaskService(
            new EngineApi($config, $transport, new NullLogger(), static function (float $s): void {
            }),
            $task ?? self::task(),
            $config,
        );
    }

    /**
     * @param list<float> $sleeps receives every wait
     */
    public static function client(FakeTransport $transport, ArrayLogger $logger, ?ClientConfig $config = null, array &$sleeps = []): ExternalTaskClient
    {
        return new ExternalTaskClient(
            self::config($config),
            $transport,
            $logger,
            static function (float $seconds) use (&$sleeps): void {
                $sleeps[] = $seconds;
            },
        );
    }
}
