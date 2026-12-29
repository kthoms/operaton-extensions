<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Tests\Integration;

use Kthoms\Operaton\ExternalTaskClient\BackOff;
use Kthoms\Operaton\ExternalTaskClient\BpmnError;
use Kthoms\Operaton\ExternalTaskClient\ClientConfig;
use Kthoms\Operaton\ExternalTaskClient\EngineException;
use Kthoms\Operaton\ExternalTaskClient\ExternalTask;
use Kthoms\Operaton\ExternalTaskClient\ExternalTaskClient;
use Kthoms\Operaton\ExternalTaskClient\Http\CurlTransport;
use Kthoms\Operaton\ExternalTaskClient\Internal\EngineApi;
use Kthoms\Operaton\ExternalTaskClient\TaskFailure;
use Kthoms\Operaton\ExternalTaskClient\TaskService;
use Kthoms\Operaton\ExternalTaskClient\Tests\Support\ArrayLogger;
use Kthoms\Operaton\ExternalTaskClient\Tests\Support\Engine;
use Kthoms\Operaton\ExternalTaskClient\Variable;
use PHPUnit\Framework\TestCase;

/**
 * The client against a real engine (operaton/operaton:$OPERATON_VERSION at $OPERATON_URL). Every test
 * uses its own topic, so the tests can share an engine. The result is read back with plain REST calls.
 */
final class ClientIntegrationTest extends TestCase
{
    private static Engine $engine;
    private ArrayLogger $logger;

    public static function setUpBeforeClass(): void
    {
        self::$engine = new Engine();
        self::$engine->deploy(__DIR__ . '/../fixtures/php-client-it.bpmn');
    }

    protected function setUp(): void
    {
        $this->logger = new ArrayLogger();
    }

    private function client(?ClientConfig $config = null): ExternalTaskClient
    {
        return new ExternalTaskClient($config ?? self::$engine->config(), null, $this->logger);
    }

    public function testTheEngineIsTheDeclaredVersion(): void
    {
        $version = self::$engine->call('GET', '/version');

        self::assertIsArray($version);
        self::assertSame(self::$engine->version, $version['version']);
    }

    public function testCompleteRoundTripsTypedVariablesBothWays(): void
    {
        $topic = self::$engine->uniqueTopic();
        $bytes = "\x00\xFF\x10binary\r\n\x80";
        $id = self::$engine->startIt($topic, [
            'text' => ['value' => 'héllo', 'type' => 'String'],
            'count' => ['value' => 42, 'type' => 'Integer'],
            'big' => ['value' => 9_000_000_000, 'type' => 'Long'],
            'ratio' => ['value' => 0.25, 'type' => 'Double'],
            'flag' => ['value' => true, 'type' => 'Boolean'],
            'when' => ['value' => '2026-03-01T08:30:00.000+0100', 'type' => 'Date'],
            'doc' => ['value' => '{"lines":[{"sku":"A","qty":2}],"empty":{}}', 'type' => 'Json'],
            'nothing' => ['value' => null, 'type' => 'Null'],
            'blob' => ['value' => base64_encode($bytes), 'type' => 'Bytes'],
            'attachment' => ['value' => base64_encode($bytes), 'type' => 'File', 'valueInfo' => ['filename' => 'a.bin', 'mimeType' => 'application/octet-stream']],
        ]);
        $seen = [];
        $client = $this->client();
        $client->subscribe($topic, function (ExternalTask $task, TaskService $service) use (&$seen, $bytes): array {
            $seen = $task->variables();
            self::assertSame($bytes, $service->downloadFile('attachment'), 'File content byte for byte');

            return [
                'echoText' => $task->getVariable('text'),
                'sum' => Variable::long($task->getVariable('big') + $task->getVariable('count')),
                'avg' => 0.5,
                'ok' => false,
                'at' => new \DateTimeImmutable('2026-06-30T23:59:59.987+02:00'),
                'payload' => ['k' => [1, 2], 'f' => 10.0],
                'none' => null,
                'raw' => Variable::bytes($bytes),
                'upload' => Variable::file($bytes, 'out.bin', 'application/octet-stream'),
            ];
        });

        self::assertSame(1, $client->runOnce());

        self::assertSame('héllo', $seen['text']);
        self::assertSame(42, $seen['count']);
        self::assertSame(9_000_000_000, $seen['big']);
        self::assertSame(0.25, $seen['ratio']);
        self::assertTrue($seen['flag']);
        self::assertSame((new \DateTimeImmutable('2026-03-01T08:30:00+01:00'))->getTimestamp(), $seen['when']->getTimestamp(), 'the same instant (the engine answers in UTC)');
        self::assertSame(['lines' => [['sku' => 'A', 'qty' => 2]], 'empty' => []], $seen['doc']);
        self::assertNull($seen['nothing']);
        self::assertSame($bytes, $seen['blob']);

        self::assertSame(['afterTask'], self::$engine->activities($id));
        $vars = self::$engine->variables($id);
        self::assertSame(['héllo', 'String'], [$vars['echoText']['value'], $vars['echoText']['type']]);
        self::assertSame([9_000_000_042, 'Long'], [$vars['sum']['value'], $vars['sum']['type']]);
        self::assertSame([0.5, 'Double'], [$vars['avg']['value'], $vars['avg']['type']]);
        self::assertSame([false, 'Boolean'], [$vars['ok']['value'], $vars['ok']['type']]);
        self::assertSame('Date', $vars['at']['type']);
        self::assertSame('2026-06-30T21:59:59.987', Variable::parseDate($vars['at']['value'])->setTimezone(new \DateTimeZone('UTC'))->format('Y-m-d\TH:i:s.v'), 'the millisecond survived');
        self::assertSame('Json', $vars['payload']['type']);
        self::assertSame('{"k":[1,2],"f":10.0}', $vars['payload']['value']);
        self::assertSame('Null', $vars['none']['type']);
        self::assertSame($bytes, base64_decode($vars['raw']['value'], true));
        self::assertSame('Bytes', $vars['raw']['type']);
        self::assertSame('File', $vars['upload']['type']);
        self::assertSame('out.bin', $vars['upload']['valueInfo']['filename']);
        self::assertSame($bytes, self::$engine->call('GET', "/process-instance/$id/variables/upload/data", null, null, 'application/octet-stream'), 'uploaded File content');
    }

    public function testAFailingHandlerCountsDownRetriesAndOpensAnIncidentAtZero(): void
    {
        $topic = self::$engine->uniqueTopic();
        $id = self::$engine->startIt($topic);
        $client = $this->client();
        $attempt = 0;
        $client->subscribe($topic, static function () use (&$attempt): never {
            ++$attempt;
            if ($attempt < 3) {
                throw new \DomainException("boom $attempt");
            }
            throw new TaskFailure('giving up', 'last details', 0, 0);
        });

        $client->runOnce();
        $task = self::$engine->externalTask($id);
        self::assertNotNull($task);
        self::assertSame(3, $task['retries'], 'defaultRetries on the first failure');
        self::assertSame('DomainException: boom 1', $task['errorMessage']);

        $client->runOnce();
        self::assertSame(2, self::$engine->externalTask($id)['retries'] ?? null, 'the engine value minus one');

        $client->runOnce();
        $task = self::$engine->externalTask($id);
        self::assertSame(0, $task['retries'] ?? null);
        self::assertSame('giving up', $task['errorMessage'] ?? null);
        $incidents = self::$engine->incidents($id);
        self::assertCount(1, $incidents);
        self::assertSame('failedExternalTask', $incidents[0]['incidentType']);
        self::assertSame('last details', self::$engine->call('GET', '/external-task/' . $task['id'] . '/errorDetails', null, null, 'text/plain'));
        self::assertSame(0, $client->runOnce(), 'a task without retries is not fetched again');
    }

    public function testARetryTimeoutKeepsTheTaskLockedOutOfTheNextFetch(): void
    {
        $topic = self::$engine->uniqueTopic();
        self::$engine->startIt($topic);
        $client = $this->client();
        $client->subscribe($topic, static function (): never {
            throw new TaskFailure('later', null, 2, 60);
        });

        self::assertSame(1, $client->runOnce());
        self::assertSame(0, $client->runOnce(), 'the retry timeout of 60 s has not passed');
    }

    public function testABpmnErrorIsCaughtByTheProcessAndCarriesVariables(): void
    {
        $topic = self::$engine->uniqueTopic();
        $id = self::$engine->startIt($topic);
        $client = $this->client();
        $client->subscribe($topic, static function (): never {
            throw new BpmnError('IT_ERROR', 'nope', ['reason' => 'limit', 'n' => 3]);
        });

        $client->runOnce();

        self::assertSame(['afterError'], self::$engine->activities($id));
        $vars = self::$engine->variables($id);
        self::assertSame('limit', $vars['reason']['value']);
        self::assertSame(3, $vars['n']['value']);
        self::assertNull(self::$engine->externalTask($id));
    }

    public function testExtendLockAndUnlock(): void
    {
        $topic = self::$engine->uniqueTopic();
        $id = self::$engine->startIt($topic);
        $client = $this->client(self::$engine->config(lockDuration: 30));
        $before = null;
        $client->subscribe($topic, function (ExternalTask $task, TaskService $service) use (&$before, $id): void {
            $before = self::$engine->externalTask($id)['lockExpirationTime'] ?? null;
            $service->extendLock(600);
            $after = self::$engine->externalTask($id)['lockExpirationTime'] ?? null;
            self::assertNotNull($before);
            self::assertNotNull($after);
            self::assertGreaterThan(
                Variable::parseDate((string) $before)->getTimestamp() + 400,
                Variable::parseDate((string) $after)->getTimestamp(),
                'the lock now expires about 600 s from now, not 30 s',
            );
            self::assertFalse($service->isFinished());
            $service->unlock();
            $task = self::$engine->externalTask($id);
            self::assertNull($task['lockExpirationTime'] ?? null, 'unlocked');
            self::assertNull($task['workerId'] ?? null);
        });

        $client->runOnce();

        self::assertNotNull(self::$engine->externalTask($id), 'an unlocked task is still there');
        self::assertSame(1, $client->runOnce(), 'and can be fetched again');
    }

    public function testObjectXmlAndShortVariablesRoundTripUnchanged(): void
    {
        $topic = self::$engine->uniqueTopic();
        $id = self::$engine->startIt($topic, [
            'items' => ['value' => '[1,2,3]', 'type' => 'Object', 'valueInfo' => ['objectTypeName' => 'java.util.ArrayList', 'serializationDataFormat' => 'application/json']],
            'markup' => ['value' => '<order id="1"><line sku="A"/></order>', 'type' => 'Xml'],
            'small' => ['value' => 12, 'type' => 'Short'],
        ]);
        $seen = [];
        $client = $this->client();
        $client->subscribe($topic, function (ExternalTask $task) use (&$seen): array {
            foreach (['items', 'markup', 'small'] as $name) {
                $variable = $task->getTypedVariable($name);
                self::assertNotNull($variable, $name);
                $seen[$name] = [$variable->type, $variable->value, $variable->valueInfo];
            }

            return [
                'itemsOut' => Variable::object('[4,5]', 'java.util.ArrayList'),
                'markupOut' => new Variable('<done/>', 'Xml'),
                'smallOut' => new Variable(7, 'Short'),
            ];
        });

        self::assertSame(1, $client->runOnce());

        self::assertSame('Object', $seen['items'][0]);
        self::assertSame('[1,2,3]', $seen['items'][1], 'the serialised form, not deserialised');
        self::assertSame('java.util.ArrayList', $seen['items'][2]['objectTypeName']);
        self::assertSame('application/json', $seen['items'][2]['serializationDataFormat']);
        self::assertSame(['Xml', '<order id="1"><line sku="A"/></order>'], [$seen['markup'][0], $seen['markup'][1]]);
        self::assertSame(['Short', 12], [$seen['small'][0], $seen['small'][1]]);

        self::assertSame(['afterTask'], self::$engine->activities($id));
        $vars = self::$engine->variables($id);
        self::assertSame('Object', $vars['itemsOut']['type']);
        self::assertSame('[4,5]', $vars['itemsOut']['value']);
        self::assertSame('java.util.ArrayList', $vars['itemsOut']['valueInfo']['objectTypeName']);
        self::assertSame(['Xml', '<done/>'], [$vars['markupOut']['type'], $vars['markupOut']['value']]);
        self::assertSame(['Short', 7], [$vars['smallOut']['type'], $vars['smallOut']['value']]);
    }

    public function testSetVariablesWritesProcessVariablesAndSetVariablesLocalWritesTheTasksExecution(): void
    {
        $topic = self::$engine->uniqueTopic();
        $id = self::$engine->start('php-client-it-scope', ['topic' => ['value' => $topic, 'type' => 'String']]);
        $client = $this->client();
        $client->subscribe($topic, static function (ExternalTask $task, TaskService $service): array {
            $service->setVariables(['shared' => 'p-value', 'n' => 7]);
            $service->setVariables(['mine' => 'l-value', 'flag' => true], local: true);

            return ['done' => 1];
        });

        self::assertSame(1, $client->runOnce());

        $vars = self::$engine->variables($id);
        self::assertSame('p-value', $vars['shared']['value']);
        self::assertSame('String', $vars['shared']['type']);
        self::assertSame(7, $vars['n']['value']);
        self::assertSame('Integer', $vars['n']['type']);
        self::assertArrayNotHasKey('mine', $vars, 'a local variable is not a process variable');
        self::assertArrayNotHasKey('flag', $vars);
        self::assertArrayHasKey('done', $vars, 'complete() variables are process variables');
    }

    public function testSetVariablesLocalIsReadableOnTheTasksExecutionWhileTheTaskIsLocked(): void
    {
        $topic = self::$engine->uniqueTopic();
        $id = self::$engine->start('php-client-it-scope', ['topic' => ['value' => $topic, 'type' => 'String']]);
        $client = $this->client();
        $local = null;
        $client->subscribe($topic, static function (ExternalTask $task, TaskService $service) use (&$local): void {
            $service->setVariables(['mine' => 'l-value'], local: true);
            $local = self::$engine->call('GET', '/execution/' . $task->executionId . '/localVariables/mine');
            $service->unlock();
        });

        $client->runOnce();

        self::assertIsArray($local);
        self::assertSame('l-value', $local['value']);
        self::assertArrayNotHasKey('mine', self::$engine->variables($id));
    }

    public function testSetRetriesIsStoredByTheEngineWithoutFailingTheTask(): void
    {
        $topic = self::$engine->uniqueTopic();
        $id = self::$engine->startIt($topic);
        $client = $this->client();
        $client->subscribe($topic, static function (ExternalTask $task, TaskService $service): void {
            $service->setRetries(5);
            $service->unlock();
        });

        $client->runOnce();

        $task = self::$engine->externalTask($id);
        self::assertNotNull($task);
        self::assertSame(5, $task['retries']);
        self::assertNull($task['errorMessage'] ?? null, 'setRetries does not fail the task');
        self::assertSame([], self::$engine->incidents($id));
    }

    public function testHandleFailureStoresRetriesRetryTimeoutMessageAndDetails(): void
    {
        $topic = self::$engine->uniqueTopic();
        $id = self::$engine->startIt($topic);
        $client = $this->client();
        $client->subscribe($topic, static function (ExternalTask $t, TaskService $service): void {
            $service->handleFailure('partner unreachable', 'HTTP 503 from partner', 4, 600);
        });

        $before = time();
        self::assertSame(1, $client->runOnce());
        $after = time();

        $task = self::$engine->externalTask($id);
        self::assertNotNull($task);
        self::assertSame(4, $task['retries']);
        self::assertSame('partner unreachable', $task['errorMessage']);
        self::assertSame('HTTP 503 from partner', self::$engine->call('GET', '/external-task/' . $task['id'] . '/errorDetails', null, null, 'text/plain'));
        // a failed task is locked for the retry timeout: its lock expires retryTimeout (600 s) after the failure
        $expires = Variable::parseDate((string) $task['lockExpirationTime'])->getTimestamp();
        self::assertGreaterThanOrEqual($before + 600 - 5, $expires);
        self::assertLessThanOrEqual($after + 600 + 5, $expires);
        self::assertSame([], self::$engine->incidents($id), 'retries are left: no incident yet');
    }

    public function testACompleteByAnotherWorkerIsRefusedWithHttp400(): void
    {
        $topic = self::$engine->uniqueTopic();
        $id = self::$engine->startIt($topic);
        $error = null;
        $client = $this->client();
        $client->subscribe($topic, function (ExternalTask $task) use (&$error, $id): void {
            $other = new ClientConfig(baseUrl: self::$engine->url, workerId: 'not-the-lock-owner', requestTimeout: 15);
            $service = new TaskService(new EngineApi($other, new CurlTransport(), $this->logger, static function (float $s): void {
            }), $task, $other);
            try {
                $service->complete();
            } catch (EngineException $e) {
                $error = $e;
            }
            self::assertNotNull(self::$engine->externalTask($id), 'the refused complete left the task open');
        });

        self::assertSame(1, $client->runOnce());

        self::assertInstanceOf(EngineException::class, $error, 'the engine refused the complete');
        self::assertSame(400, $error->status);
        self::assertSame(400, $error->getCode());
        self::assertStringContainsString('not-the-lock-owner', $error->engineMessage);
        self::assertSame(['afterTask'], self::$engine->activities($id), 'the rightful owner completed it afterwards');
    }

    public function testATaskWhoseLockExpiredCanBeFetchedByAnotherWorker(): void
    {
        $topic = self::$engine->uniqueTopic();
        $id = self::$engine->startIt($topic);
        $locked = self::$engine->call('POST', '/external-task/fetchAndLock', [
            'workerId' => 'worker-that-vanishes',
            'maxTasks' => 1,
            'topics' => [['topicName' => $topic, 'lockDuration' => 2000]],
        ]);
        self::assertIsArray($locked);
        self::assertCount(1, $locked, 'the first worker holds the task');

        $owner = null;
        $client = $this->client();
        $client->subscribe($topic, static function (ExternalTask $task) use (&$owner): null {
            $owner = $task->workerId;

            return null;
        });
        self::assertSame(0, $client->runOnce(), 'while the lock holds, another worker gets nothing');

        $handled = 0;
        self::$engine->await(static function () use ($client, &$handled): bool {
            $handled += $client->runOnce();

            return $handled > 0;
        }, 'the lock to expire', 30.0);

        self::assertSame($client->config()->workerId, $owner, 'the task now belongs to the second worker');
        self::assertSame(['afterTask'], self::$engine->activities($id));
    }

    public function testFiltersSelectByBusinessKeyProcessVariableAndDefinitionKey(): void
    {
        $topic = self::$engine->uniqueTopic();
        $a = self::$engine->startIt($topic, ['region' => ['value' => 'EU', 'type' => 'String']], 'bk-a');
        $b = self::$engine->startIt($topic, ['region' => ['value' => 'US', 'type' => 'String']], 'bk-b');
        $handled = [];
        $handler = static function (ExternalTask $t) use (&$handled): null {
            $handled[] = $t->businessKey;

            return null;
        };

        $none = $this->client();
        $none->subscribe($topic, $handler, processDefinitionKey: 'no-such-process');
        self::assertSame(0, $none->runOnce());

        $byKey = $this->client();
        $byKey->subscribe($topic, $handler, businessKey: 'bk-a', variables: []);
        self::assertSame(1, $byKey->runOnce());
        self::assertSame(['bk-a'], $handled);
        self::assertSame(['afterTask'], self::$engine->activities($a));

        $byVariable = $this->client();
        $byVariable->subscribe($topic, $handler, processDefinitionKey: 'php-client-it', processVariables: ['region' => 'US'], variables: ['region']);
        self::assertSame(1, $byVariable->runOnce());
        self::assertSame(['bk-a', 'bk-b'], $handled);
        self::assertSame(['afterTask'], self::$engine->activities($b));
    }

    public function testVariablesOptionLimitsWhatIsFetched(): void
    {
        $topic = self::$engine->uniqueTopic();
        self::$engine->startIt($topic, ['a' => ['value' => 1, 'type' => 'Integer'], 'b' => ['value' => 2, 'type' => 'Integer']]);
        $seen = null;
        $client = $this->client();
        $client->subscribe($topic, function (ExternalTask $t) use (&$seen): null {
            $seen = array_keys($t->variables());

            return null;
        }, variables: ['a']);

        $client->runOnce();

        self::assertSame(['a'], $seen);
    }

    public function testLongPollingAnswersAsSoonAsATaskAppears(): void
    {
        $topic = self::$engine->uniqueTopic();
        $client = $this->client(self::$engine->config(asyncResponseTimeout: 25));
        $client->subscribe($topic, static fn (): null => null);
        $starter = proc_open(
            [PHP_BINARY, __DIR__ . '/../fixtures/start-later.php', '1.5', self::$engine->url, $topic],
            [0 => ['file', '/dev/null', 'r'], 1 => STDOUT, 2 => STDERR],
            $pipes,
        );
        self::assertIsResource($starter);

        $started = microtime(true);
        $handled = $client->runOnce();
        $elapsed = microtime(true) - $started;

        self::assertSame(0, proc_close($starter), 'the delayed start worked');
        self::assertSame(1, $handled);
        self::assertGreaterThan(1.0, $elapsed, 'the request was held open until the task existed');
        self::assertLessThan(15.0, $elapsed, 'and answered long before asyncResponseTimeout (25 s)');
    }

    public function testRunStopsGracefullyOnSigtermAndUnlocksTheRestOfTheBatch(): void
    {
        if (!function_exists('pcntl_signal') || !function_exists('posix_kill')) {
            self::fail('the integration tests need ext-pcntl and ext-posix (docker php images: docker-php-ext-install pcntl)');
        }
        $topic = self::$engine->uniqueTopic();
        $ids = [self::$engine->startIt($topic), self::$engine->startIt($topic), self::$engine->startIt($topic)];
        $client = $this->client(self::$engine->config(maxTasks: 3));
        $client->subscribe($topic, static function (ExternalTask $t): array {
            posix_kill(getmypid(), SIGTERM);

            return ['handled' => true];
        });

        $client->run();

        $completed = array_filter($ids, static fn (string $id): bool => self::$engine->activities($id) === ['afterTask']);
        $open = array_filter($ids, static fn (string $id): bool => self::$engine->externalTask($id) !== null);
        self::assertCount(1, $completed, 'the running handler finished');
        self::assertCount(2, $open);
        foreach ($open as $id) {
            self::assertNull(self::$engine->externalTask($id)['lockExpirationTime'] ?? null, 'the tasks that did not start were unlocked');
        }
        self::assertContains($client->isStopRequested(), [true]);
    }

    public function testACompleteOfATaskThatIsGoneIsAnEngineError(): void
    {
        $topic = self::$engine->uniqueTopic();
        $id = self::$engine->startIt($topic);
        $error = null;
        $client = $this->client();
        $client->subscribe($topic, function (ExternalTask $t, TaskService $service) use ($id, &$error): void {
            self::$engine->deleteInstance($id);
            try {
                $service->complete();
            } catch (EngineException $e) {
                $error = $e;
                throw $e;
            }
        });

        $client->runOnce();

        self::assertInstanceOf(EngineException::class, $error);
        self::assertSame(404, $error->status);
        self::assertNotSame('', $error->engineMessage);
        self::assertNotSame([], $this->logger->messages('error'), 'the unreportable outcome is logged, not swallowed');
    }

    public function testAnUnreachableEngineBacksOffInsteadOfSpinning(): void
    {
        $sleeps = [];
        $client = null;
        $client = new ExternalTaskClient(
            new ClientConfig(baseUrl: 'http://127.0.0.1:1/engine-rest', backOff: new BackOff(0.2, 2, 1, 0), requestTimeout: 2),
            null,
            $this->logger,
            function (float $s) use (&$sleeps, &$client): void {
                $sleeps[] = $s;
                if (count($this->logger->messages('error')) >= 2) {
                    $client?->stop(); // during the first slice of the second wait: no real waiting, no clock
                }
            },
        );
        $client->subscribe('anything', static fn (): null => null);

        $client->run(false);

        $errors = $this->logger->messages('error');
        self::assertCount(2, $errors);
        self::assertStringContainsString('1 in a row', $errors[0]);
        self::assertStringContainsString('retrying in 0.2s', $errors[0]);
        self::assertStringContainsString('2 in a row', $errors[1]);
        self::assertStringContainsString('retrying in 0.4s', $errors[1], 'the delay doubled');
        self::assertEqualsWithDelta(0.1, $sleeps[0], 1e-9, 'a wait is sliced so that a stop request ends it quickly');
        self::assertCount(3, $sleeps, 'two slices of the first delay, one of the second before the stop');
    }

    public function testBadCredentialsAreRefusedBeforeAnyRequest(): void
    {
        $this->expectException(\Kthoms\Operaton\ExternalTaskClient\ConfigurationException::class);

        new ClientConfig(baseUrl: self::$engine->url, auth: \Kthoms\Operaton\ExternalTaskClient\Auth::basic('demo', ''));
    }
}
