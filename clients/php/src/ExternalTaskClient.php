<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

use Kthoms\Operaton\ExternalTaskClient\Http\CurlTransport;
use Kthoms\Operaton\ExternalTaskClient\Http\Transport;
use Kthoms\Operaton\ExternalTaskClient\Internal\EngineApi;
use Kthoms\Operaton\ExternalTaskClient\Internal\MalformedTask;
use Kthoms\Operaton\ExternalTaskClient\Internal\StderrLogger;
use Kthoms\Operaton\ExternalTaskClient\Internal\UndecodableTask;
use Psr\Log\LoggerInterface;

/**
 * Fetches and locks external tasks with long polling and runs one handler per task, in this process.
 *
 * ```php
 * $client = new ExternalTaskClient(new ClientConfig(baseUrl: 'http://localhost:8080/engine-rest'));
 * $client->subscribe('process-invoice', function (ExternalTask $task, TaskService $service): ?array {
 *     return ['approved' => true];
 * });
 * $client->run(); // blocks; SIGINT and SIGTERM stop it gracefully (ext-pcntl)
 * ```
 *
 * PHP runs one thread: the handlers of a fetched batch run one after the other, so the lock duration
 * must cover the whole batch (lower `maxTasks`, or raise `lockDuration`, or call
 * {@see TaskService::extendLock()}). Errors while polling back off exponentially. {@see stop()} stops
 * fetching, lets the running handler finish, unlocks the fetched tasks that did not start and returns.
 */
final class ExternalTaskClient
{
    /** The longest uninterrupted wait: the stop flag is looked at this often while sleeping. */
    private const SLEEP_SLICE = 0.1;

    private readonly ClientConfig $config;
    private readonly LoggerInterface $logger;
    private readonly EngineApi $api;
    /** @var \Closure(float): void */
    private readonly \Closure $sleeper;
    /** @var array<string, Subscription> */
    private array $subscriptions = [];
    private bool $stopRequested = false;
    private bool $running = false;

    /**
     * @param \Closure(float): void|null $sleeper how to wait `n` seconds (default `usleep`); a test replaces it
     */
    public function __construct(
        ?ClientConfig $config = null,
        ?Transport $transport = null,
        ?LoggerInterface $logger = null,
        ?\Closure $sleeper = null,
    ) {
        $this->config = $config ?? new ClientConfig();
        $this->logger = $logger ?? new StderrLogger();
        $this->sleeper = $sleeper ?? static function (float $seconds): void {
            if ($seconds > 0) {
                usleep((int) round($seconds * 1_000_000));
            }
        };
        $transport ??= new CurlTransport($this->config->tlsVerify, $this->config->caBundle, logger: $this->logger);
        $this->api = new EngineApi($this->config, $transport, $this->logger, $this->sleeper);
    }

    public function config(): ClientConfig
    {
        return $this->config;
    }

    /**
     * Subscribes `$handler` to `$topic`.
     *
     * The handler is `fn(ExternalTask $task, TaskService $service): ?array`: return `null` or an array of
     * variables to complete the task, use `$service` for anything else, or throw ({@see BpmnError},
     * {@see TaskFailure} or any exception). `$variables` limits the fetched variables (`null`: all, `[]`:
     * none); `$processVariables` filters on process variable values; `$lockDuration` (seconds) overrides the
     * configured default for this topic. Can be called while running.
     *
     * @param list<string>|null          $variables
     * @param list<string>               $processDefinitionIds
     * @param list<string>               $processDefinitionKeys
     * @param list<string>               $tenantIds
     * @param array<string, scalar|null> $processVariables
     */
    public function subscribe(
        string $topic,
        callable $handler,
        int|float|null $lockDuration = null,
        ?array $variables = null,
        bool $localVariables = false,
        ?string $businessKey = null,
        ?string $processDefinitionId = null,
        array $processDefinitionIds = [],
        ?string $processDefinitionKey = null,
        array $processDefinitionKeys = [],
        ?string $processDefinitionVersionTag = null,
        ?string $tenantId = null,
        array $tenantIds = [],
        bool $withoutTenantId = false,
        array $processVariables = [],
        ?bool $includeExtensionProperties = null,
    ): Subscription {
        $subscription = new Subscription(
            $topic,
            \Closure::fromCallable($handler),
            $lockDuration,
            $variables,
            $localVariables,
            $businessKey,
            $processDefinitionId,
            $processDefinitionIds,
            $processDefinitionKey,
            $processDefinitionKeys,
            $processDefinitionVersionTag,
            $tenantId,
            $tenantIds,
            $withoutTenantId,
            $processVariables,
            $includeExtensionProperties,
        );
        if (isset($this->subscriptions[$topic])) {
            throw new ConfigurationException("topic '$topic' is already subscribed");
        }
        $this->subscriptions[$topic] = $subscription;
        $subscription->attach(function (Subscription $s): void {
            if (($this->subscriptions[$s->topic] ?? null) === $s) {
                unset($this->subscriptions[$s->topic]);
            }
        });

        return $subscription;
    }

    /** @return list<Subscription> */
    public function subscriptions(): array
    {
        return array_values($this->subscriptions);
    }

    /** True from the start of {@see run()} until it returns. */
    public function isRunning(): bool
    {
        return $this->running;
    }

    public function isStopRequested(): bool
    {
        return $this->stopRequested;
    }

    /**
     * Asks {@see run()} to stop. Safe to call from a signal handler or from a handler: the running handler
     * finishes, the loop ends after it.
     */
    public function stop(): void
    {
        $this->stopRequested = true;
    }

    /**
     * Polls until {@see stop()} is called (or SIGINT or SIGTERM arrives), then returns. A client runs once.
     *
     * With `$installSignalHandlers` (the default) the method installs handlers for SIGINT and SIGTERM with
     * ext-pcntl (asynchronous signals) and restores the previous ones when it returns. Without ext-pcntl
     * (Windows, or the extension is not built) it raises {@see ConfigurationException}: pass `false` and
     * call {@see stop()} from your own handler.
     */
    public function run(bool $installSignalHandlers = true): void
    {
        if ($this->subscriptions === []) {
            throw new ConfigurationException('no subscription: call subscribe() before run()');
        }
        if ($this->running || $this->stopRequested) {
            throw new OperatonException('the client was already run or stopped; create a new one');
        }
        $restore = $installSignalHandlers ? $this->installSignalHandlers() : static function (): void {
        };
        $this->running = true;
        $this->logger->info('worker {worker} started for topics {topics}', [
            'worker' => $this->config->workerId,
            'topics' => implode(', ', array_keys($this->subscriptions)),
        ]);
        try {
            $errors = 0;
            while (!$this->stopRequested) {
                try {
                    $handled = $this->poll();
                } catch (OperatonException $e) {
                    ++$errors;
                    $delay = $this->config->backOff->delay($errors);
                    $this->logger->error('fetchAndLock failed ({count} in a row), retrying in {delay}s: {error}', [
                        'count' => $errors,
                        'delay' => round($delay, 1),
                        'error' => $e->getMessage(),
                        'exception' => $e,
                    ]);
                    $this->sleep($delay);
                    continue;
                }
                $errors = 0;
                if ($handled === 0 && ClientConfig::millis($this->config->asyncResponseTimeout) === 0) {
                    $this->sleep((float) $this->config->idleInterval);
                }
            }
        } finally {
            $this->running = false;
            $restore();
            $this->logger->info('worker {worker} stopped', ['worker' => $this->config->workerId]);
        }
    }

    /**
     * One fetch-and-lock request and the handlers of the tasks it returned; returns how many tasks were
     * handled (unlocked tasks are not counted). Errors of the engine are thrown to the caller (no back-off):
     * for tests, a cron job or your own loop.
     */
    public function runOnce(): int
    {
        if ($this->subscriptions === []) {
            throw new ConfigurationException('no subscription: call subscribe() before runOnce()');
        }

        return $this->poll();
    }

    private function poll(): int
    {
        $subscriptions = $this->subscriptions();
        $tasks = $this->api->fetchAndLock($subscriptions, $this->config->maxTasks);
        $handled = 0;
        foreach ($tasks as $task) {
            if ($task instanceof MalformedTask) {
                $this->logger->error('a fetched task cannot be handled and cannot be reported to the engine, it has no id or topic name ({problem}); its lock expires by itself and it is fetched again then', [
                    'problem' => $task->problem,
                ]);
                continue;
            }
            if ($task instanceof UndecodableTask) {
                $this->failUndecodable($task);
                ++$handled;
                continue;
            }
            $subscription = $this->subscriptions[$task->topicName] ?? null;
            if ($this->stopRequested || $subscription === null) {
                $this->logger->warning('unlocking task {task} ({topic}): {reason}', [
                    'task' => $task->id,
                    'topic' => $task->topicName,
                    'reason' => $this->stopRequested ? 'shutting down' : 'no subscription',
                ]);
                $this->unlockQuietly($task);
                continue;
            }
            $this->process($task, $subscription);
            ++$handled;
        }

        return $handled;
    }

    /** The engine locked the task, but its variables cannot be decoded: fail it (as a throwing handler would) and go on. */
    private function failUndecodable(UndecodableTask $undecodable): void
    {
        $this->logger->error('task {task}: its variables cannot be decoded, failing it: {error}', [
            'task' => $undecodable->task->id,
            'error' => $undecodable->cause->getMessage(),
        ]);
        $this->report($undecodable->task, new TaskService($this->api, $undecodable->task, $this->config), $undecodable->cause);
    }

    private function process(ExternalTask $task, Subscription $subscription): void
    {
        $service = new TaskService($this->api, $task, $this->config);
        $this->logger->debug('task {task} ({topic}) started', ['task' => $task->id, 'topic' => $task->topicName]);
        try {
            $result = ($subscription->handler)($task, $service);
            if (!$service->isFinished()) {
                $service->complete(self::resultVariables($result));
            }
        } catch (\Throwable $e) {
            $this->report($task, $service, $e);
        }
    }

    private function report(ExternalTask $task, TaskService $service, \Throwable $e): void
    {
        if ($service->isFinished()) {
            $this->logger->error('task {task}: the handler threw after the task was finished: {error}', [
                'task' => $task->id,
                'error' => $e->getMessage(),
                'exception' => $e,
            ]);

            return;
        }
        try {
            if ($e instanceof BpmnError) {
                $this->logger->info('task {task}: BPMN error {code}', ['task' => $task->id, 'code' => $e->errorCode]);
                $service->handleBpmnError($e->errorCode, $e->getMessage(), $e->variables);

                return;
            }
            if ($e instanceof TaskFailure) {
                $this->logger->error('task {task} failed: {error}', ['task' => $task->id, 'error' => $e->getMessage()]);
                $service->handleFailure($e->getMessage(), $e->details, $e->retries, $e->retryTimeout);

                return;
            }
            $message = $e->getMessage() === '' ? $e::class : $e::class . ': ' . $e->getMessage();
            $this->logger->error('task {task} failed: {error}', ['task' => $task->id, 'error' => $message, 'exception' => $e]);
            $service->handleFailure($message, (string) $e);
        } catch (\Throwable $reporting) {
            $this->logger->error('task {task}: could not report the outcome to the engine, its lock expires on its own: {error}', [
                'task' => $task->id,
                'error' => $reporting->getMessage(),
                'exception' => $reporting,
            ]);
        }
    }

    /**
     * @return array<string, mixed>|null
     */
    private static function resultVariables(mixed $result): ?array
    {
        if ($result === null) {
            return null;
        }
        if (is_array($result)) {
            /** @var array<string, mixed> $result */
            return $result;
        }
        throw new \UnexpectedValueException(
            'a handler must return null or an array of variables (or complete the task through the task service), got '
            . get_debug_type($result),
        );
    }

    private function unlockQuietly(ExternalTask $task): void
    {
        try {
            (new TaskService($this->api, $task, $this->config))->unlock();
        } catch (\Throwable $e) {
            $this->logger->error('could not unlock task {task}, its lock expires on its own: {error}', [
                'task' => $task->id,
                'error' => $e->getMessage(),
                'exception' => $e,
            ]);
        }
    }

    /** Waits `$seconds`, in slices, so that a stop request ends the wait within a tenth of a second. */
    private function sleep(float $seconds): void
    {
        for ($left = $seconds; !$this->stopRequested && $left > 1e-9; $left -= self::SLEEP_SLICE) {
            ($this->sleeper)(min($left, self::SLEEP_SLICE));
        }
    }

    /**
     * @return \Closure(): void restores the previous signal handlers
     */
    private function installSignalHandlers(): \Closure
    {
        if (!function_exists('pcntl_signal') || !function_exists('pcntl_async_signals')) {
            throw new ConfigurationException(
                'ext-pcntl is not available, so SIGINT and SIGTERM cannot be handled: pass installSignalHandlers: false to run() and call stop() from your own handler',
            );
        }
        $previousAsync = pcntl_async_signals(true);
        $previous = [];
        foreach ([SIGINT, SIGTERM] as $signal) {
            $previous[$signal] = pcntl_signal_get_handler($signal);
            if (!pcntl_signal($signal, function (): void {
                $this->stopRequested = true;
            })) {
                throw new OperatonException("could not install the handler of signal $signal");
            }
        }

        return static function () use ($previous, $previousAsync): void {
            foreach ($previous as $signal => $handler) {
                pcntl_signal($signal, $handler);
            }
            pcntl_async_signals($previousAsync);
        };
    }
}
