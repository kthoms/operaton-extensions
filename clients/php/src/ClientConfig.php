<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

/**
 * Configuration of an {@see ExternalTaskClient}. All durations are seconds (int or float).
 *
 * - `baseUrl`: REST root of the engine, e.g. `http://localhost:8080/engine-rest` (no user info, query
 *   or fragment).
 * - `workerId`: identifies this worker as the lock owner; unique per worker process. Generated when null.
 * - `maxTasks`: maximum number of tasks fetched (and locked) per request.
 * - `asyncResponseTimeout`: long-polling timeout; the engine holds a fetch request this long when there
 *   is no task. `0` disables long polling (the client then waits `idleInterval` between empty polls).
 * - `lockDuration`: default lock duration of subscriptions.
 * - `usePriority`: fetch tasks in priority order.
 * - `includeExtensionProperties`: fetch the BPMN `operaton:properties` of the task.
 * - `defaultRetries`: retries set on the first failure of a task that has no retries yet; later failures
 *   decrement the engine's value (at `0` the engine creates an incident).
 * - `defaultRetryTimeout`: delay before a failed task is fetched again.
 * - `backOff`: delay between polls after errors.
 * - `idleInterval`: wait between empty polls when long polling is off.
 * - `auth`: {@see Auth::basic()} or {@see Auth::bearer()}.
 * - `headers`: extra headers sent with every request.
 * - `requestTimeout`: timeout of ordinary requests (the long poll gets `asyncResponseTimeout` plus this value).
 * - `tlsVerify`, `caBundle`: TLS verification and an optional CA bundle file.
 * - `serviceRetries`: how often task service calls are retried; `0` disables. A write (complete, failure,
 *   BPMN error, extend lock, unlock) is retried only when the request certainly never reached the engine (the
 *   connection could not be established) or on a 503 answer, never after a timeout: its outcome is then
 *   unknown. Reads and `setRetries` are also retried on timeouts and 502/503/504.
 */
final class ClientConfig
{
    public const DEFAULT_BASE_URL = 'http://localhost:8080/engine-rest';

    public readonly string $workerId;

    /**
     * @param array<string, string> $headers
     */
    public function __construct(
        public readonly string $baseUrl = self::DEFAULT_BASE_URL,
        ?string $workerId = null,
        public readonly int $maxTasks = 10,
        public readonly int|float $asyncResponseTimeout = 30,
        public readonly int|float $lockDuration = 60,
        public readonly bool $usePriority = true,
        public readonly bool $includeExtensionProperties = true,
        public readonly int $defaultRetries = 3,
        public readonly int|float $defaultRetryTimeout = 10,
        public readonly BackOff $backOff = new BackOff(),
        public readonly int|float $idleInterval = 1,
        public readonly ?Auth $auth = null,
        #[\SensitiveParameter] public readonly array $headers = [],
        public readonly int|float $requestTimeout = 30,
        public readonly bool $tlsVerify = true,
        public readonly ?string $caBundle = null,
        public readonly int $serviceRetries = 2,
    ) {
        self::checkBaseUrl($baseUrl);
        if ($workerId === '') {
            throw new ConfigurationException('workerId must not be empty');
        }
        $this->workerId = $workerId ?? self::generateWorkerId();
        if ($maxTasks < 1) {
            throw new ConfigurationException('maxTasks must be >= 1');
        }
        if ($defaultRetries < 0 || $serviceRetries < 0) {
            throw new ConfigurationException('defaultRetries and serviceRetries must be >= 0');
        }
        foreach (['asyncResponseTimeout' => $asyncResponseTimeout, 'lockDuration' => $lockDuration,
            'defaultRetryTimeout' => $defaultRetryTimeout, 'idleInterval' => $idleInterval,
            'requestTimeout' => $requestTimeout] as $name => $value) {
            self::checkDuration($value, $name);
        }
        if (self::millis($lockDuration) < 1) {
            throw new ConfigurationException('lockDuration must be positive');
        }
        if (self::millis($requestTimeout) < 1) {
            throw new ConfigurationException('requestTimeout must be positive');
        }
        foreach ($headers as $name => $value) {
            if (preg_match('/^[A-Za-z0-9!#$%&\'*+.^_`|~-]+$/', (string) $name) !== 1) {
                throw new ConfigurationException('invalid header name ' . json_encode((string) $name));
            }
            if (preg_match('/[\r\n\x00]/', $value) === 1) {
                throw new ConfigurationException("the value of header $name contains a line break");
            }
        }
    }

    /** `baseUrl` without a trailing slash. */
    public function root(): string
    {
        return rtrim($this->baseUrl, '/');
    }

    /** A duration in whole milliseconds. */
    public static function millis(int|float $seconds): int
    {
        return (int) round($seconds * 1000);
    }

    /** Fail unless `$value` is a finite, non-negative number. */
    public static function checkDuration(mixed $value, string $name): void
    {
        if (!(is_int($value) || is_float($value)) || is_nan((float) $value) || is_infinite((float) $value)) {
            throw new ConfigurationException("$name must be a number of seconds");
        }
        if ($value < 0) {
            throw new ConfigurationException("$name must not be negative, got $value");
        }
    }

    public function __toString(): string
    {
        return "ClientConfig(baseUrl={$this->baseUrl}, workerId={$this->workerId}, maxTasks={$this->maxTasks}, auth="
            . ($this->auth === null ? 'none' : (string) $this->auth) . ')';
    }

    /** @return array<string, string> */
    public function __debugInfo(): array
    {
        return ['config' => (string) $this];
    }

    private static function checkBaseUrl(string $baseUrl): void
    {
        $parts = parse_url($baseUrl);
        if ($parts === false || !isset($parts['scheme'], $parts['host']) || !in_array($parts['scheme'], ['http', 'https'], true)) {
            throw new ConfigurationException('baseUrl must be an http(s) URL');
        }
        if (isset($parts['user']) || isset($parts['pass'])) {
            throw new ConfigurationException('baseUrl must not contain user info: use the auth option');
        }
        if (isset($parts['query']) || isset($parts['fragment']) || str_contains($baseUrl, '?') || str_contains($baseUrl, '#')) {
            throw new ConfigurationException('baseUrl must not contain a query or a fragment');
        }
    }

    private static function generateWorkerId(): string
    {
        $host = gethostname();

        return sprintf('operaton-php-%s-%d-%s', $host === false ? 'unknown' : $host, getmypid(), bin2hex(random_bytes(4)));
    }
}
