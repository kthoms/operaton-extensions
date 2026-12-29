<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Tests\Unit;

use Kthoms\Operaton\ExternalTaskClient\ClientConfig;
use Kthoms\Operaton\ExternalTaskClient\ConfigurationException;
use Kthoms\Operaton\ExternalTaskClient\EngineException;
use Kthoms\Operaton\ExternalTaskClient\EngineUnavailableException;
use Kthoms\Operaton\ExternalTaskClient\Http\Response;
use Kthoms\Operaton\ExternalTaskClient\TaskService;
use Kthoms\Operaton\ExternalTaskClient\TaskServiceException;
use Kthoms\Operaton\ExternalTaskClient\Tests\Support\FakeTransport;
use Kthoms\Operaton\ExternalTaskClient\Tests\Support\Tasks;
use Kthoms\Operaton\ExternalTaskClient\Variable;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\TestCase;

final class TaskServiceTest extends TestCase
{
    private FakeTransport $engine;

    protected function setUp(): void
    {
        $this->engine = (new FakeTransport())->fallback(static fn (): Response => new Response(204));
    }

    public function testCompleteSendsTypedVariablesAndLocalVariables(): void
    {
        $service = Tasks::service($this->engine);

        $service->complete(['total' => 12.5, 'big' => 3_000_000_000, 'meta' => ['a' => 1], 'when' => Variable::date(new \DateTimeImmutable('2026-01-31T12:00:00Z'))], ['scratch' => true]);

        self::assertSame(['POST /external-task/t1/complete'], $this->engine->calls());
        self::assertSame([
            'workerId' => 'worker-1',
            'variables' => [
                'total' => ['value' => 12.5, 'type' => 'Double'],
                'big' => ['value' => 3_000_000_000, 'type' => 'Long'],
                'meta' => ['value' => '{"a":1}', 'type' => 'Json'],
                'when' => ['value' => '2026-01-31T12:00:00.000+0000', 'type' => 'Date'],
            ],
            'localVariables' => ['scratch' => ['value' => true, 'type' => 'Boolean']],
        ], $this->engine->body(0));
        self::assertTrue($service->isFinished());
    }

    public function testCompleteWithoutVariablesSendsEmptyObjects(): void
    {
        Tasks::service($this->engine)->complete();

        $request = $this->engine->requests[0];
        self::assertSame('{"workerId":"worker-1","variables":{},"localVariables":{}}', $request->body);
        self::assertSame('application/json', $request->headers['Content-Type']);
    }

    /** @return iterable<string, array{?int, ?int, int}> */
    public static function retryRules(): iterable
    {
        yield 'first failure uses the default' => [null, null, 3];
        yield 'later failure decrements the engine value' => [null, 3, 2];
        yield 'down to zero' => [null, 1, 0];
        yield 'never below zero' => [null, 0, 0];
        yield 'explicit retries win' => [5, 1, 5];
        yield 'explicit zero opens an incident' => [0, 4, 0];
    }

    #[DataProvider('retryRules')]
    public function testFailureRetries(?int $explicit, ?int $current, int $expected): void
    {
        $service = Tasks::service($this->engine, Tasks::task('t1', 'demo', ['retries' => $current]));

        $service->handleFailure('boom', 'trace', $explicit);

        $body = $this->engine->body(0);
        self::assertSame($expected, $body['retries']);
        self::assertSame('boom', $body['errorMessage']);
        self::assertSame('trace', $body['errorDetails']);
        self::assertSame(10000, $body['retryTimeout']);
        self::assertSame('POST /external-task/t1/failure', $this->engine->calls()[0]);
    }

    public function testFailureRetryTimeoutAndLongMessages(): void
    {
        $service = Tasks::service($this->engine);

        $service->handleFailure(str_repeat('é', 700), null, 2, 2.5);

        $body = $this->engine->body(0);
        self::assertSame(2500, $body['retryTimeout']);
        self::assertSame(666, mb_strlen($body['errorMessage']));
        self::assertArrayNotHasKey('errorDetails', $body);
    }

    public function testNegativeRetriesAreRefusedBeforeAnythingIsSent(): void
    {
        $service = Tasks::service($this->engine);

        try {
            $service->handleFailure('x', null, -1);
            self::fail('expected a ConfigurationException');
        } catch (ConfigurationException) {
            self::assertSame([], $this->engine->requests);
            self::assertFalse($service->isFinished());
        }
    }

    public function testBpmnError(): void
    {
        Tasks::service($this->engine)->handleBpmnError('OUT_OF_STOCK', 'none left', ['missing' => 3]);

        self::assertSame('POST /external-task/t1/bpmnError', $this->engine->calls()[0]);
        self::assertSame([
            'workerId' => 'worker-1',
            'errorCode' => 'OUT_OF_STOCK',
            'variables' => ['missing' => ['value' => 3, 'type' => 'Integer']],
            'errorMessage' => 'none left',
        ], $this->engine->body(0));
    }

    public function testBpmnErrorNeedsACode(): void
    {
        $this->expectException(ConfigurationException::class);

        Tasks::service($this->engine)->handleBpmnError('');
    }

    public function testExtendLockSetsTheNewDurationInMilliseconds(): void
    {
        $service = Tasks::service($this->engine);

        $service->extendLock(120);

        self::assertSame('POST /external-task/t1/extendLock', $this->engine->calls()[0]);
        self::assertSame(['workerId' => 'worker-1', 'newDuration' => 120000], $this->engine->body(0));
        self::assertFalse($service->isFinished(), 'extending the lock does not finish the task');
        $service->extendLock(30);
        self::assertCount(2, $this->engine->requests);
    }

    public function testUnlock(): void
    {
        $service = Tasks::service($this->engine);

        $service->unlock();

        self::assertSame('POST /external-task/t1/unlock', $this->engine->calls()[0]);
        self::assertSame('{}', $this->engine->requests[0]->body);
        self::assertTrue($service->isFinished());
    }

    public function testSetRetriesAndSetVariables(): void
    {
        $service = Tasks::service($this->engine);

        $service->setRetries(4);
        $service->setVariables(['a' => 1]);
        $service->setVariables(['b' => 'x'], true);

        self::assertSame(
            ['PUT /external-task/t1/retries', 'POST /process-instance/pi-1/variables', 'POST /execution/ex-1/localVariables'],
            $this->engine->calls(),
        );
        self::assertSame(['retries' => 4], $this->engine->body(0));
        self::assertSame(['modifications' => ['a' => ['value' => 1, 'type' => 'Integer']]], $this->engine->body(1));
    }

    public function testDownloadFileReadsTheBytesAsTheyAre(): void
    {
        $this->engine = (new FakeTransport())->queue(new Response(200, "\x00\xFFraw"));

        $content = Tasks::service($this->engine)->downloadFile('my file.pdf');

        self::assertSame("\x00\xFFraw", $content);
        self::assertSame('GET /process-instance/pi-1/variables/my%20file.pdf/data', $this->engine->calls()[0]);
    }

    /** @return iterable<string, array{string}> */
    public static function terminalCalls(): iterable
    {
        yield 'complete' => ['complete'];
        yield 'failure' => ['handleFailure'];
        yield 'bpmn error' => ['handleBpmnError'];
        yield 'unlock' => ['unlock'];
    }

    #[DataProvider('terminalCalls')]
    public function testATaskIsFinishedOnce(string $first): void
    {
        $service = Tasks::service($this->engine);
        $call = static function (TaskService $s, string $name): void {
            match ($name) {
                'complete' => $s->complete(),
                'handleFailure' => $s->handleFailure('x'),
                'handleBpmnError' => $s->handleBpmnError('E'),
                'unlock' => $s->unlock(),
            };
        };
        $call($service, $first);

        foreach (['complete', 'handleFailure', 'handleBpmnError', 'unlock'] as $second) {
            try {
                $call($service, $second);
                self::fail("$second after $first must raise");
            } catch (TaskServiceException $e) {
                self::assertStringContainsString('already', $e->getMessage());
            }
        }
        try {
            $service->extendLock(5);
            self::fail('extendLock after finishing must raise');
        } catch (TaskServiceException) {
        }
        self::assertCount(1, $this->engine->requests, 'nothing was sent after the task was finished');
    }

    public function testAFailedCallDoesNotFinishTheTask(): void
    {
        $this->engine = (new FakeTransport())->queue(FakeTransport::json(['type' => 'RestException', 'message' => 'gone'], 404), new Response(204));
        $service = Tasks::service($this->engine);

        try {
            $service->complete();
            self::fail('expected an EngineException');
        } catch (EngineException) {
            self::assertFalse($service->isFinished());
        }
        $service->handleFailure('x');
        self::assertTrue($service->isFinished());
    }

    /** @return iterable<string, array{string}> */
    public static function badIds(): iterable
    {
        yield 'empty' => [''];
        yield 'dot' => ['.'];
        yield 'dot dot' => ['..'];
    }

    #[DataProvider('badIds')]
    public function testAnIdThatCouldAddressAnotherResourceIsRefusedBeforeASend(string $id): void
    {
        $service = Tasks::service($this->engine, Tasks::task('t1', 'demo', ['processInstanceId' => $id, 'executionId' => $id]));

        foreach ([
            static fn (TaskService $s) => $s->setVariables(['a' => 1]),
            static fn (TaskService $s) => $s->setVariables(['a' => 1], true),
            static fn (TaskService $s) => $s->downloadFile('file'),
            static fn (TaskService $s) => $s->downloadFile('..'),
        ] as $call) {
            try {
                $call($service);
                self::fail('a path parameter of "' . $id . '" must be refused');
            } catch (ConfigurationException) {
                self::assertSame([], $this->engine->requests);
            }
        }
    }

    public function testATaskIdThatIsADotSegmentIsRefusedBeforeASend(): void
    {
        foreach (['.', '..'] as $id) {
            try {
                Tasks::service($this->engine, Tasks::task($id))->unlock();
                self::fail("task id '$id' must be refused");
            } catch (ConfigurationException) {
                self::assertSame([], $this->engine->requests);
            }
        }
    }

    public function testIdsAndNamesAreOnePercentEncodedPathSegment(): void
    {
        $service = Tasks::service($this->engine, Tasks::task('a/b?c#d e%f', 'demo', ['processInstanceId' => 'p/../q']));

        $service->unlock();
        $service->setVariables(['a' => 1]);

        self::assertSame(
            ['POST /external-task/a%2Fb%3Fc%23d%20e%25f/unlock', 'POST /process-instance/p%2F..%2Fq/variables'],
            $this->engine->calls(),
        );
    }

    public function testRedirectsAreAnErrorAndNotFollowed(): void
    {
        $this->engine = (new FakeTransport())->queue(new Response(302, '<html>login</html>'));

        try {
            Tasks::service($this->engine)->complete(['secret' => 'x']);
            self::fail('expected an EngineException');
        } catch (EngineException $e) {
            self::assertSame(302, $e->status);
            self::assertStringContainsString('redirect not followed', $e->getMessage());
            self::assertCount(1, $this->engine->requests);
        }
    }

    public function testEngineErrorCarriesStatusTypeMessageAndBody(): void
    {
        $body = '{"type":"InvalidRequestException","message":"Task 4711 not found"}';
        $this->engine = (new FakeTransport())->queue(new Response(404, $body));

        try {
            Tasks::service($this->engine)->unlock();
            self::fail('expected an EngineException');
        } catch (EngineException $e) {
            self::assertSame(404, $e->status);
            self::assertSame('InvalidRequestException', $e->errorType);
            self::assertSame('Task 4711 not found', $e->engineMessage);
            self::assertSame($body, $e->body);
            self::assertSame('POST', $e->method);
            self::assertSame('http://engine.test/engine-rest/external-task/t1/unlock', $e->url);
            self::assertStringContainsString('engine answered 404 InvalidRequestException: Task 4711 not found', $e->getMessage());
            self::assertCount(1, $this->engine->requests, 'a 4xx is not retried');
        }
    }

    public function testEngineErrorWithoutJsonKeepsTheText(): void
    {
        $this->engine = (new FakeTransport())->queue(new Response(500, 'Internal error text'));

        try {
            Tasks::service($this->engine, null, new ClientConfig(baseUrl: Tasks::BASE, workerId: 'w', serviceRetries: 0))->unlock();
            self::fail('expected an EngineException');
        } catch (EngineException $e) {
            self::assertSame(500, $e->status);
            self::assertNull($e->errorType);
            self::assertSame('Internal error text', $e->engineMessage);
        }
    }

    public function testWritesAreRetriedOnlyWhenTheRequestCertainlyWasNotSent(): void
    {
        $this->engine = (new FakeTransport())->queue(new Response(503), FakeTransport::unavailable(true), new Response(204));

        Tasks::service($this->engine)->complete();

        self::assertCount(3, $this->engine->requests);
    }

    public function testAWriteIsNeverRepeatedAfterATimeoutBecauseItsOutcomeIsUnknown(): void
    {
        foreach (['complete', 'handleFailure', 'handleBpmnError', 'unlock'] as $call) {
            $this->engine = (new FakeTransport())->queue(FakeTransport::unavailable(false), new Response(204));
            $service = Tasks::service($this->engine);

            try {
                match ($call) {
                    'complete' => $service->complete(),
                    'handleFailure' => $service->handleFailure('x'),
                    'handleBpmnError' => $service->handleBpmnError('E'),
                    'unlock' => $service->unlock(),
                };
                self::fail("$call: expected an EngineUnavailableException");
            } catch (EngineUnavailableException $e) {
                self::assertFalse($e->requestNotSent);
                self::assertCount(1, $this->engine->requests, "$call was sent again after a timeout");
            }
        }
    }

    public function testA502Or504AnswerToAWriteIsNotRepeated(): void
    {
        foreach ([502, 504] as $status) {
            $this->engine = (new FakeTransport())->queue(new Response($status), new Response(204));
            try {
                Tasks::service($this->engine)->complete();
                self::fail("expected an EngineException for $status");
            } catch (EngineException $e) {
                self::assertSame($status, $e->status);
                self::assertCount(1, $this->engine->requests);
            }
        }
    }

    public function testReadsAreRetriedAfterATimeoutAndOnGatewayErrors(): void
    {
        $this->engine = (new FakeTransport())->queue(FakeTransport::unavailable(false), new Response(504), new Response(200, 'bytes'));

        self::assertSame('bytes', Tasks::service($this->engine)->downloadFile('doc'));
        self::assertCount(3, $this->engine->requests);
    }

    public function testServiceRetriesAreBoundedAndTheLastErrorIsRaised(): void
    {
        $this->engine = (new FakeTransport())->queue(new Response(503), new Response(503), new Response(503));

        try {
            Tasks::service($this->engine)->complete();
            self::fail('expected an EngineException');
        } catch (EngineException $e) {
            self::assertSame(503, $e->status);
            self::assertCount(3, $this->engine->requests);
        }

        $this->engine = (new FakeTransport())->queue(FakeTransport::unavailable(true), FakeTransport::unavailable(true), FakeTransport::unavailable(true));
        $this->expectException(EngineUnavailableException::class);
        Tasks::service($this->engine)->complete();
    }

    public function testRequestsCarryAuthenticationAndExtraHeaders(): void
    {
        $config = new ClientConfig(baseUrl: Tasks::BASE, workerId: 'w', auth: \Kthoms\Operaton\ExternalTaskClient\Auth::bearer('tok'), headers: ['X-Trace' => 'abc']);

        Tasks::service($this->engine, null, $config)->unlock();

        $headers = $this->engine->requests[0]->headers;
        self::assertSame('Bearer tok', $headers['Authorization']);
        self::assertSame('abc', $headers['X-Trace']);
        self::assertSame('application/json', $headers['Accept']);
        self::assertMatchesRegularExpression('#^operaton-external-task-client-php/\d+\.\d+\.\d+#', $headers['User-Agent']);
        self::assertStringNotContainsString('tok', (string) $this->engine->requests[0]);
    }
}
