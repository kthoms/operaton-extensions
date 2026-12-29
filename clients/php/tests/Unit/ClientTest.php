<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Tests\Unit;

use Kthoms\Operaton\ExternalTaskClient\BackOff;
use Kthoms\Operaton\ExternalTaskClient\BpmnError;
use Kthoms\Operaton\ExternalTaskClient\ClientConfig;
use Kthoms\Operaton\ExternalTaskClient\ConfigurationException;
use Kthoms\Operaton\ExternalTaskClient\EngineException;
use Kthoms\Operaton\ExternalTaskClient\ExternalTask;
use Kthoms\Operaton\ExternalTaskClient\ExternalTaskClient;
use Kthoms\Operaton\ExternalTaskClient\Http\Request;
use Kthoms\Operaton\ExternalTaskClient\Http\Response;
use Kthoms\Operaton\ExternalTaskClient\OperatonException;
use Kthoms\Operaton\ExternalTaskClient\TaskFailure;
use Kthoms\Operaton\ExternalTaskClient\TaskService;
use Kthoms\Operaton\ExternalTaskClient\Tests\Support\ArrayLogger;
use Kthoms\Operaton\ExternalTaskClient\Tests\Support\FakeTransport;
use Kthoms\Operaton\ExternalTaskClient\Tests\Support\Tasks;
use Kthoms\Operaton\ExternalTaskClient\Variable;
use PHPUnit\Framework\TestCase;

final class ClientTest extends TestCase
{
    private FakeTransport $engine;
    private ArrayLogger $logger;
    /** @var list<float> */
    private array $sleeps = [];

    protected function setUp(): void
    {
        $this->engine = (new FakeTransport())->fallback(static fn (): Response => new Response(204));
        $this->logger = new ArrayLogger();
        $this->sleeps = [];
    }

    private function client(?ClientConfig $config = null): ExternalTaskClient
    {
        return Tasks::client($this->engine, $this->logger, $config, $this->sleeps);
    }

    /** @param list<array<string, mixed>> $tasks */
    private function fetch(array $tasks): void
    {
        $this->engine->queue(Tasks::fetched($tasks));
    }

    public function testFetchAndLockRequestCarriesTheWorkerLongPollingAndTopics(): void
    {
        $client = $this->client(new ClientConfig(baseUrl: Tasks::BASE, workerId: 'w-7', maxTasks: 4, asyncResponseTimeout: 20, lockDuration: 45, usePriority: false));
        $client->subscribe('a', static fn (): null => null, lockDuration: 5, variables: ['x']);
        $client->subscribe('b', static fn (): null => null);
        $this->fetch([]);

        self::assertSame(0, $client->runOnce());

        $request = $this->engine->requests[0];
        self::assertSame('POST', $request->method);
        self::assertSame('http://engine.test/engine-rest/external-task/fetchAndLock', $request->url);
        self::assertSame(50.0, $request->timeout, 'asyncResponseTimeout plus requestTimeout');
        self::assertSame([
            'workerId' => 'w-7',
            'maxTasks' => 4,
            'usePriority' => false,
            'asyncResponseTimeout' => 20000,
            'topics' => [
                ['topicName' => 'a', 'lockDuration' => 5000, 'deserializeValues' => false, 'localVariables' => false, 'includeExtensionProperties' => true, 'variables' => ['x']],
                ['topicName' => 'b', 'lockDuration' => 45000, 'deserializeValues' => false, 'localVariables' => false, 'includeExtensionProperties' => true],
            ],
        ], $this->engine->body(0));
    }

    public function testTheTaskIsDecodedWithTypedVariables(): void
    {
        $seen = null;
        $client = $this->client();
        $client->subscribe('demo', function (ExternalTask $task) use (&$seen): void {
            $seen = $task;
        });
        $this->fetch([Tasks::rest('t9', 'demo', [
            'businessKey' => 'bk-1',
            'priority' => 5,
            'retries' => 2,
            'tenantId' => 'acme',
            'extensionProperties' => ['region' => 'EU'],
            'variables' => [
                'order' => ['type' => 'Json', 'value' => '{"lines":[1,2]}', 'valueInfo' => []],
                'due' => ['type' => 'Date', 'value' => '2026-03-01T08:30:00.000+0100'],
                'qty' => ['type' => 'Long', 'value' => 9000000000],
            ],
        ])]);

        $client->runOnce();

        self::assertInstanceOf(ExternalTask::class, $seen);
        self::assertSame('t9', $seen->id);
        self::assertSame('bk-1', $seen->businessKey);
        self::assertSame(5, $seen->priority);
        self::assertSame(2, $seen->retries);
        self::assertSame('EU', $seen->getExtensionProperty('region'));
        self::assertSame(['lines' => [1, 2]], $seen->getVariable('order'));
        self::assertSame(9000000000, $seen->getVariable('qty'));
        self::assertSame('Long', $seen->getTypedVariable('qty')?->type);
        self::assertInstanceOf(\DateTimeImmutable::class, $seen->getVariable('due'));
        self::assertSame('fallback', $seen->getVariable('missing', 'fallback'));
        self::assertSame(['lines' => [1, 2]], $seen->variables()['order']);
    }

    public function testAnArrayResultCompletesTheTaskWithTypedVariables(): void
    {
        $client = $this->client();
        $client->subscribe('demo', static fn (ExternalTask $t): array => ['approved' => true, 'total' => Variable::long(5)]);
        $this->fetch([Tasks::rest()]);

        self::assertSame(1, $client->runOnce());

        self::assertSame(['POST /external-task/fetchAndLock', 'POST /external-task/t1/complete'], $this->engine->calls());
        self::assertSame(
            ['approved' => ['value' => true, 'type' => 'Boolean'], 'total' => ['value' => 5, 'type' => 'Long']],
            $this->engine->body(1)['variables'],
        );
    }

    public function testANullResultCompletesWithoutVariables(): void
    {
        $client = $this->client();
        $client->subscribe('demo', static fn (): null => null);
        $this->fetch([Tasks::rest()]);

        $client->runOnce();

        self::assertSame('{"workerId":"worker-1","variables":{},"localVariables":{}}', $this->engine->requests[1]->body);
    }

    public function testAHandlerThatFinishedTheTaskItselfIsNotCompletedAgain(): void
    {
        $client = $this->client();
        $client->subscribe('demo', static function (ExternalTask $t, TaskService $s): void {
            $s->handleBpmnError('E1');
        });
        $this->fetch([Tasks::rest()]);

        $client->runOnce();

        self::assertSame(['POST /external-task/fetchAndLock', 'POST /external-task/t1/bpmnError'], $this->engine->calls());
    }

    public function testBpmnErrorIsNotAnOperatonExceptionSoACatchOfTheBaseClassCannotSwallowIt(): void
    {
        self::assertNotInstanceOf(OperatonException::class, new BpmnError('E1'));

        $client = $this->client();
        $client->subscribe('demo', static function (): null {
            try {
                throw new BpmnError('E1', 'raised');
            } catch (OperatonException) {
                return null; // would complete the task if BpmnError were one
            }
        });
        $this->fetch([Tasks::rest()]);
        $client->runOnce();

        self::assertSame('POST /external-task/t1/bpmnError', $this->engine->calls()[1]);
    }

    public function testBpmnErrorThrownByTheHandlerIsReportedWithItsVariables(): void
    {
        $client = $this->client();
        $client->subscribe('demo', static function (): never {
            throw new BpmnError('OUT_OF_STOCK', 'no stock', ['missing' => 2]);
        });
        $this->fetch([Tasks::rest()]);

        $client->runOnce();

        self::assertSame('POST /external-task/t1/bpmnError', $this->engine->calls()[1]);
        $body = $this->engine->body(1);
        self::assertSame('OUT_OF_STOCK', $body['errorCode']);
        self::assertSame('no stock', $body['errorMessage']);
        self::assertSame(['missing' => ['value' => 2, 'type' => 'Integer']], $body['variables']);
    }

    public function testTaskFailureCarriesItsOwnRetrySettings(): void
    {
        $client = $this->client();
        $client->subscribe('demo', static function (): never {
            throw new TaskFailure('partner down', 'HTTP 503', 7, 30);
        });
        $this->fetch([Tasks::rest()]);

        $client->runOnce();

        self::assertSame('POST /external-task/t1/failure', $this->engine->calls()[1]);
        $body = $this->engine->body(1);
        self::assertSame(['partner down', 'HTTP 503', 7, 30000], [$body['errorMessage'], $body['errorDetails'], $body['retries'], $body['retryTimeout']]);
    }

    public function testAnyOtherThrowableFailsTheTaskWithTypeMessageAndTrace(): void
    {
        $client = $this->client();
        $client->subscribe('demo', static function (): never {
            throw new \DomainException('credit limit exceeded');
        });
        $client->subscribe('err', static function (): never {
            throw new \TypeError('bad type');
        });
        $this->fetch([Tasks::rest('t1', 'demo', ['retries' => 3]), Tasks::rest('t2', 'err')]);

        self::assertSame(2, $client->runOnce(), 'a failing handler does not stop the batch');

        $first = $this->engine->body(1);
        self::assertSame('DomainException: credit limit exceeded', $first['errorMessage']);
        self::assertSame(2, $first['retries'], 'the engine value minus one');
        self::assertStringContainsString('credit limit exceeded', $first['errorDetails']);
        self::assertStringContainsString('ClientTest.php', $first['errorDetails'], 'the trace is the error detail');
        self::assertSame(3, $this->engine->body(2)['retries'], 'default retries on the first failure');
        self::assertSame('TypeError: bad type', $this->engine->body(2)['errorMessage'], 'an Error is caught too');
        self::assertCount(2, array_filter($this->logger->messages('error'), static fn (string $m): bool => str_contains($m, 'failed')));
    }

    public function testATaskWithAnUndecodableVariableIsFailedAndTheRestOfTheBatchIsHandled(): void
    {
        $completed = [];
        $client = $this->client();
        $client->subscribe('demo', static function (ExternalTask $t) use (&$completed): null {
            $completed[] = $t->id;

            return null;
        });
        $bad = Tasks::rest('t2', 'demo', [
            'retries' => 5,
            'variables' => ['doc' => ['value' => '{not json', 'type' => 'Json', 'valueInfo' => []]],
        ]);
        $this->fetch([Tasks::rest('t1'), $bad, Tasks::rest('t3')]);

        self::assertSame(3, $client->runOnce());

        self::assertSame(['t1', 't3'], $completed);
        self::assertSame(
            ['POST /external-task/fetchAndLock', 'POST /external-task/t1/complete', 'POST /external-task/t2/failure', 'POST /external-task/t3/complete'],
            $this->engine->calls(),
        );
        $failure = $this->engine->body(2);
        self::assertStringContainsString('variable doc', $failure['errorMessage']);
        self::assertStringContainsString('valid JSON', $failure['errorMessage']);
        self::assertSame(4, $failure['retries'], 'the engine value minus one, as for a throwing handler');
        self::assertSame(10000, $failure['retryTimeout']);
        self::assertCount(1, array_filter($this->logger->messages('error'), static fn (string $m): bool => str_contains($m, 't2') && str_contains($m, 'its variables cannot be decoded')));
    }

    public function testATaskWithoutIdIsLoggedLoudlyAndTheRestOfTheBatchIsHandled(): void
    {
        $completed = [];
        $client = $this->client();
        $client->subscribe('demo', static function (ExternalTask $t) use (&$completed): null {
            $completed[] = $t->id;

            return null;
        });
        $noId = Tasks::rest('x', 'demo');
        unset($noId['id']);
        $this->fetch([Tasks::rest('t1'), $noId, Tasks::rest('t3')]);

        self::assertSame(2, $client->runOnce());

        self::assertSame(['t1', 't3'], $completed);
        self::assertSame(
            ['POST /external-task/fetchAndLock', 'POST /external-task/t1/complete', 'POST /external-task/t3/complete'],
            $this->engine->calls(),
            'nothing is sent for the entry without an id',
        );
        $errors = array_filter($this->logger->messages('error'), static fn (string $m): bool => str_contains($m, 'missing id') && str_contains($m, 'lock expires by itself'));
        self::assertCount(1, $errors);
    }

    public function testATaskFailureIsNotAnOperatonExceptionSoACatchOfTheBaseClassCannotSwallowIt(): void
    {
        self::assertNotInstanceOf(OperatonException::class, new TaskFailure('x'));

        $client = $this->client();
        $client->subscribe('demo', static function (): null {
            try {
                throw new TaskFailure('partner down', null, 1, 5);
            } catch (OperatonException) {
                return null; // would complete the task if TaskFailure were one
            }
        });
        $this->fetch([Tasks::rest()]);
        $client->runOnce();

        self::assertSame('POST /external-task/t1/failure', $this->engine->calls()[1]);
        self::assertSame(1, $this->engine->body(1)['retries']);
    }

    public function testAWrongReturnTypeFailsTheTaskLoudly(): void
    {
        $client = $this->client();
        $client->subscribe('demo', static fn (): string => 'oops');
        $this->fetch([Tasks::rest()]);

        $client->runOnce();

        self::assertSame('POST /external-task/t1/failure', $this->engine->calls()[1]);
        self::assertStringContainsString('must return null or an array', $this->engine->body(1)['errorMessage']);
    }

    public function testAnEngineErrorWhileCompletingIsLoggedReportedAndTheBatchGoesOn(): void
    {
        $client = $this->client();
        $client->subscribe('demo', static fn (): null => null);
        $this->fetch([Tasks::rest('t1'), Tasks::rest('t2')]);
        $this->engine->queue(FakeTransport::json(['type' => 'RestException', 'message' => 'task gone'], 404));

        self::assertSame(2, $client->runOnce());

        self::assertSame(
            ['POST /external-task/fetchAndLock', 'POST /external-task/t1/complete', 'POST /external-task/t1/failure', 'POST /external-task/t2/complete'],
            $this->engine->calls(),
        );
        self::assertStringContainsString('task gone', $this->engine->body(2)['errorMessage']);
        self::assertCount(1, array_filter($this->logger->messages('error'), static fn (string $m): bool => str_contains($m, 'task gone')));
    }

    public function testAnOutcomeThatCannotBeReportedIsLoggedLoudly(): void
    {
        $client = $this->client(new ClientConfig(baseUrl: Tasks::BASE, workerId: 'w', serviceRetries: 0));
        $client->subscribe('demo', static function (): never {
            throw new \RuntimeException('x');
        });
        $this->fetch([Tasks::rest()]);
        $this->engine->queue(new Response(500, 'down'));

        $client->runOnce();

        self::assertCount(1, array_filter($this->logger->messages('error'), static fn (string $m): bool => str_contains($m, 'could not report the outcome') && str_contains($m, 'lock expires')));
    }

    public function testAHandlerThatThrowsAfterFinishingIsLoggedAndNothingElseIsSent(): void
    {
        $client = $this->client();
        $client->subscribe('demo', static function (ExternalTask $t, TaskService $s): never {
            $s->complete();
            throw new \RuntimeException('late');
        });
        $this->fetch([Tasks::rest()]);

        $client->runOnce();

        self::assertCount(2, $this->engine->requests);
        self::assertCount(1, array_filter($this->logger->messages('error'), static fn (string $m): bool => str_contains($m, 'after the task was finished') && str_contains($m, 'late')));
    }

    public function testATaskOfAnUnknownTopicIsUnlockedNotDropped(): void
    {
        $client = $this->client();
        $client->subscribe('demo', static fn (): null => null);
        $this->fetch([Tasks::rest('t1', 'other')]);

        self::assertSame(0, $client->runOnce());

        self::assertSame(['POST /external-task/fetchAndLock', 'POST /external-task/t1/unlock'], $this->engine->calls());
        self::assertNotSame([], $this->logger->messages('warning'));
    }

    public function testStopFromAHandlerUnlocksTheRestOfTheBatch(): void
    {
        $client = $this->client();
        $client->subscribe('demo', static function (ExternalTask $t, TaskService $s) use (&$client): array {
            $client->stop();

            return ['done' => 1];
        });
        $this->fetch([Tasks::rest('t1'), Tasks::rest('t2'), Tasks::rest('t3')]);

        self::assertSame(1, $client->runOnce());

        self::assertSame(
            ['POST /external-task/fetchAndLock', 'POST /external-task/t1/complete', 'POST /external-task/t2/unlock', 'POST /external-task/t3/unlock'],
            $this->engine->calls(),
        );
    }

    public function testRunPollsUntilStopped(): void
    {
        $client = $this->client();
        $client->subscribe('demo', static function (ExternalTask $t, TaskService $s) use (&$client): null {
            if ($t->id === 't2') {
                $client->stop();
            }

            return null;
        });
        $this->fetch([Tasks::rest('t1')]);
        $this->engine->queue(new Response(204)); // complete t1
        $this->fetch([Tasks::rest('t2')]);

        $client->run(false);

        self::assertSame(['fetchAndLock', 'complete', 'fetchAndLock', 'complete'], array_map(static fn (string $c): string => basename(explode(' ', $c)[1]), $this->engine->calls()));
        self::assertFalse($client->isRunning());
        self::assertSame([], $this->sleeps, 'with long polling an empty poll does not wait');
    }

    public function testWithoutLongPollingAnEmptyPollWaitsTheIdleInterval(): void
    {
        $client = $this->client(new ClientConfig(baseUrl: Tasks::BASE, workerId: 'w', asyncResponseTimeout: 0, idleInterval: 0.25));
        $client->subscribe('demo', static function (): null {
            return null;
        });
        $this->engine->queue(Tasks::empty(), Tasks::empty())->queue(static function (Request $r) use (&$client): Response {
            $client->stop();

            return Tasks::empty();
        });

        $client->run(false);

        self::assertSame(0, $this->engine->body(0)['asyncResponseTimeout']);
        self::assertEqualsWithDelta(0.5, array_sum($this->sleeps), 0.0001, 'two idle waits of 250 ms');
    }

    public function testErrorsBackOffExponentiallyAndASuccessResetsTheSequence(): void
    {
        $config = new ClientConfig(baseUrl: Tasks::BASE, workerId: 'w', backOff: new BackOff(1, 2, 5, 0));
        $client = $this->client($config);
        $client->subscribe('demo', static fn (): null => null);
        $down = FakeTransport::unavailable();
        $this->engine->queue(
            $down,
            new Response(503),
            FakeTransport::json(['type' => 'x', 'message' => 'boom'], 500),
            Tasks::empty(), // success: resets
            $down,
            static function () use (&$client): Response {
                $client->stop();

                return Tasks::empty();
            },
        );

        $client->run(false);

        // delays after errors 1, 2, 3 (capped growth), then 1 again after the reset
        self::assertEqualsWithDelta([1.0, 2.0, 4.0, 1.0], $this->groupedSleeps([1.0, 2.0, 4.0, 1.0]), 0.0001);
        self::assertCount(3 + 1, $this->logger->messages('error'));
        self::assertStringContainsString('3 in a row', $this->logger->messages('error')[2]);
        self::assertStringContainsString('1 in a row', $this->logger->messages('error')[3]);
    }

    /**
     * The waits are sliced (at most 100 ms each so that a stop request is seen quickly): group them back
     * into the expected delays.
     *
     * @param list<float> $expected
     *
     * @return list<float>
     */
    private function groupedSleeps(array $expected): array
    {
        $grouped = [];
        $i = 0;
        foreach ($expected as $delay) {
            $sum = 0.0;
            while ($sum < $delay - 0.0005 && isset($this->sleeps[$i])) {
                self::assertLessThanOrEqual(0.1001, $this->sleeps[$i]);
                $sum += $this->sleeps[$i++];
            }
            $grouped[] = $sum;
        }
        self::assertSame(count($this->sleeps), $i, 'no waits beyond the expected delays');

        return $grouped;
    }

    public function testAStopRequestEndsABackOffWaitWithinASlice(): void
    {
        $slices = 0;
        $client = new ExternalTaskClient(
            new ClientConfig(baseUrl: Tasks::BASE, workerId: 'w', backOff: new BackOff(60, 2, 60, 0)),
            (new FakeTransport())->queue(FakeTransport::unavailable()),
            $this->logger,
            static function (float $seconds) use (&$slices, &$client): void {
                if (++$slices === 3) {
                    $client?->stop();
                }
            },
        );
        $client->subscribe('demo', static fn (): null => null);

        $client->run(false);

        self::assertSame(3, $slices, 'a 60 s back-off is left after the third 100 ms slice');
    }

    public function testAnUnreadableFetchAnswerIsAnEngineErrorNotAnEmptyResult(): void
    {
        $client = $this->client();
        $client->subscribe('demo', static fn (): null => null);

        foreach (['<html>proxy error</html>', '{"a":1}', '[1,2]', ''] as $body) {
            $this->engine->queue(new Response(200, $body));
            try {
                $client->runOnce();
                self::fail("answer '$body' must be refused");
            } catch (EngineException $e) {
                self::assertSame(200, $e->status);
                self::assertStringContainsString('not a JSON array', $e->getMessage());
                self::assertSame($body, $e->body);
            }
        }
    }

    public function testFetchIsNeverRetriedInsideTheApiBecauseTheLoopBacksOff(): void
    {
        $client = $this->client();
        $client->subscribe('demo', static fn (): null => null);
        $this->engine->queue(new Response(503));

        try {
            $client->runOnce();
            self::fail('expected an EngineException');
        } catch (EngineException $e) {
            self::assertSame(503, $e->status);
            self::assertCount(1, $this->engine->requests);
        }
    }

    public function testAFetchedEntryWithoutIdOrTopicIsLoggedWithWhatIsMissingAndNothingIsReported(): void
    {
        $client = $this->client();
        $client->subscribe('demo', static fn (): null => null);
        $this->fetch([['topicName' => 'demo'], ['id' => 't9']]);

        self::assertSame(0, $client->runOnce());

        self::assertSame(['POST /external-task/fetchAndLock'], $this->engine->calls());
        $errors = $this->logger->messages('error');
        self::assertCount(2, $errors);
        self::assertStringContainsString('missing id:', $errors[0]);
        self::assertStringContainsString('missing topicName:', $errors[1]);
    }

    public function testSubscriptionsCanBeAddedAndRemovedAndTopicsAreUnique(): void
    {
        $client = $this->client();
        $sub = $client->subscribe('a', static fn (): null => null);
        $client->subscribe('b', static fn (): null => null);
        self::assertCount(2, $client->subscriptions());

        $sub->unsubscribe();
        self::assertSame(['b'], array_map(static fn ($s): string => $s->topic, $client->subscriptions()));

        $client->subscribe('a', static fn (): null => null); // free again
        $this->expectException(ConfigurationException::class);
        $this->expectExceptionMessage("topic 'a' is already subscribed");
        $client->subscribe('a', static fn (): null => null);
    }

    public function testRunNeedsASubscriptionAndRunsOnce(): void
    {
        $client = $this->client();
        try {
            $client->run(false);
            self::fail('expected a ConfigurationException');
        } catch (ConfigurationException $e) {
            self::assertStringContainsString('no subscription', $e->getMessage());
        }
        $client->subscribe('demo', static fn (): null => null);
        $client->stop();
        $this->expectException(OperatonException::class);
        $client->run(false);
    }

    public function testRunUnderSignalsStopsGracefullyAndRestoresTheHandlers(): void
    {
        self::assertTrue(function_exists('pcntl_signal') && function_exists('posix_kill'), 'ext-pcntl and ext-posix are required: the build guarantees them');
        $before = pcntl_signal_get_handler(SIGTERM);
        $async = pcntl_async_signals();
        $client = $this->client();
        $client->subscribe('demo', static function (ExternalTask $t, TaskService $s): array {
            posix_kill(getmypid(), SIGTERM); // SIGTERM arrives while the handler runs

            return ['done' => 1];
        });
        $this->fetch([Tasks::rest('t1'), Tasks::rest('t2')]);

        $client->run();

        self::assertSame(
            ['POST /external-task/fetchAndLock', 'POST /external-task/t1/complete', 'POST /external-task/t2/unlock'],
            $this->engine->calls(),
            'the running handler finished and was completed, the rest of the batch was unlocked',
        );
        self::assertTrue($client->isStopRequested());
        self::assertSame($before, pcntl_signal_get_handler(SIGTERM));
        self::assertSame($async, pcntl_async_signals());
    }

    public function testSigintStopsToo(): void
    {
        self::assertTrue(function_exists('pcntl_signal') && function_exists('posix_kill'), 'ext-pcntl and ext-posix are required: the build guarantees them');
        $before = pcntl_signal_get_handler(SIGINT);
        $client = $this->client();
        $client->subscribe('demo', static function (): null {
            posix_kill(getmypid(), SIGINT);

            return null;
        });
        $this->fetch([Tasks::rest()]);

        $client->run();

        self::assertTrue($client->isStopRequested());
        self::assertSame($before, pcntl_signal_get_handler(SIGINT));
    }

    public function testRunLoadsNoSignalHandlerWhenToldNotTo(): void
    {
        self::assertTrue(function_exists('pcntl_signal'), 'ext-pcntl is required: the build guarantees it');
        $before = pcntl_signal_get_handler(SIGTERM);
        $client = $this->client();
        $client->subscribe('demo', static function (ExternalTask $t, TaskService $s) use (&$client, $before): null {
            self::assertSame($before, pcntl_signal_get_handler(SIGTERM));
            $client->stop();

            return null;
        });
        $this->fetch([Tasks::rest()]);

        $client->run(false);
    }
}
