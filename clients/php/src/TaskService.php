<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

use Kthoms\Operaton\ExternalTaskClient\Internal\EngineApi;

/**
 * The task service handed to handlers: complete, fail, BPMN error, extend lock, unlock and more.
 *
 * One instance per task. `complete`, `handleFailure`, `handleBpmnError` and `unlock` finish the task: a
 * second one raises {@see TaskServiceException}.
 */
final class TaskService
{
    private ?string $finished = null;

    /** @internal Created by the client. */
    public function __construct(
        private readonly EngineApi $api,
        private readonly ExternalTask $task,
        private readonly ClientConfig $config,
    ) {
    }

    public function task(): ExternalTask
    {
        return $this->task;
    }

    /** True once the task was completed, failed, ended with a BPMN error or unlocked. */
    public function isFinished(): bool
    {
        return $this->finished !== null;
    }

    /**
     * Completes the task. `$variables` become process variables, `$localVariables` are local to the task's
     * execution. Values are plain PHP values or {@see Variable} objects.
     *
     * @param array<string, mixed>|null $variables
     * @param array<string, mixed>|null $localVariables
     */
    public function complete(?array $variables = null, ?array $localVariables = null): void
    {
        $this->checkOpen('complete');
        $this->api->post($this->path('complete'), [
            'workerId' => $this->config->workerId,
            'variables' => Variable::encodeAll($variables),
            'localVariables' => Variable::encodeAll($localVariables),
        ]);
        $this->finished = 'completed';
    }

    /**
     * Reports a failure. `$retries` defaults to the task's retries minus one (or `defaultRetries` on the first
     * failure); at 0 the engine opens an incident. The task is fetched again after `$retryTimeout` seconds
     * (default `defaultRetryTimeout`).
     */
    public function handleFailure(string $message, ?string $details = null, ?int $retries = null, int|float|null $retryTimeout = null): void
    {
        $this->checkOpen('report a failure for');
        $retries ??= $this->nextRetries();
        if ($retries < 0) {
            throw new ConfigurationException("retries must be >= 0, got $retries");
        }
        $retryTimeout ??= $this->config->defaultRetryTimeout;
        ClientConfig::checkDuration($retryTimeout, 'retryTimeout');
        $body = [
            'workerId' => $this->config->workerId,
            'errorMessage' => self::truncate($message),
            'retries' => $retries,
            'retryTimeout' => ClientConfig::millis($retryTimeout),
        ];
        if ($details !== null && $details !== '') {
            $body['errorDetails'] = $details;
        }
        $this->api->post($this->path('failure'), $body);
        $this->finished = 'failed';
    }

    /**
     * Throws a BPMN error with `$code` into the process.
     *
     * @param array<string, mixed>|null $variables
     */
    public function handleBpmnError(string $code, ?string $message = null, ?array $variables = null): void
    {
        $this->checkOpen('throw a BPMN error for');
        if ($code === '') {
            throw new ConfigurationException('a BPMN error needs an error code');
        }
        $body = [
            'workerId' => $this->config->workerId,
            'errorCode' => $code,
            'variables' => Variable::encodeAll($variables),
        ];
        if ($message !== null && $message !== '') {
            $body['errorMessage'] = self::truncate($message);
        }
        $this->api->post($this->path('bpmnError'), $body);
        $this->finished = 'ended with a BPMN error';
    }

    /** Sets the lock to expire `$newDuration` seconds from now (it is not added to the old one). */
    public function extendLock(int|float $newDuration): void
    {
        $this->checkOpen('extend the lock of');
        ClientConfig::checkDuration($newDuration, 'newDuration');
        if (ClientConfig::millis($newDuration) < 1) {
            throw new ConfigurationException('newDuration must be positive');
        }
        $this->api->post($this->path('extendLock'), [
            'workerId' => $this->config->workerId,
            'newDuration' => ClientConfig::millis($newDuration),
        ]);
    }

    /** Gives the task back so any worker can fetch it again. */
    public function unlock(): void
    {
        $this->checkOpen('unlock');
        $this->api->post($this->path('unlock'), new \stdClass());
        $this->finished = 'unlocked';
    }

    /** Sets the remaining retries without failing the task. */
    public function setRetries(int $retries): void
    {
        $this->checkOpen('set retries of');
        if ($retries < 0) {
            throw new ConfigurationException("retries must be >= 0, got $retries");
        }
        $this->api->put($this->path('retries'), ['retries' => $retries]);
    }

    /**
     * Sets process variables (with `$local`, variables of the task's execution) now, without completing
     * the task.
     *
     * @param array<string, mixed> $variables
     */
    public function setVariables(array $variables, bool $local = false): void
    {
        $this->api->post($this->variablesTarget($local), ['modifications' => Variable::encodeAll($variables)]);
    }

    /** The content of the File or Bytes variable `$name` of this task's process instance (or execution). */
    public function downloadFile(string $name, bool $local = false): string
    {
        return $this->api->getBytes($this->variablesTarget($local) . '/' . self::segment($name) . '/data');
    }

    /**
     * One path segment, percent-encoded. An empty value, `.` and `..` are refused: URL parsers resolve dot
     * segments, so an id of `..` would address the parent resource.
     */
    public static function segment(string $value): string
    {
        if ($value === '' || $value === '.' || $value === '..') {
            throw new ConfigurationException('a path parameter must not be empty, "." or ".."');
        }

        return rawurlencode($value);
    }

    private function checkOpen(string $action): void
    {
        if ($this->finished !== null) {
            throw new TaskServiceException("cannot $action task {$this->task->id}: it was already {$this->finished}");
        }
    }

    private function path(string $suffix): string
    {
        return '/external-task/' . self::segment($this->task->id) . '/' . $suffix;
    }

    private function nextRetries(): int
    {
        $current = $this->task->retries;

        return $current === null ? $this->config->defaultRetries : max($current - 1, 0);
    }

    private function variablesTarget(bool $local): string
    {
        if ($local) {
            if ($this->task->executionId === null) {
                throw new ConfigurationException("task {$this->task->id} has no execution id");
            }

            return '/execution/' . self::segment($this->task->executionId) . '/localVariables';
        }
        if ($this->task->processInstanceId === null) {
            throw new ConfigurationException("task {$this->task->id} has no process instance id");
        }

        return '/process-instance/' . self::segment($this->task->processInstanceId) . '/variables';
    }

    private static function truncate(string $message): string
    {
        return mb_strlen($message) > EngineApi::MAX_ERROR_MESSAGE ? mb_substr($message, 0, EngineApi::MAX_ERROR_MESSAGE) : $message;
    }
}
