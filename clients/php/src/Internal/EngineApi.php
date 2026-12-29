<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Internal;

use Kthoms\Operaton\ExternalTaskClient\ClientConfig;
use Kthoms\Operaton\ExternalTaskClient\EngineException;
use Kthoms\Operaton\ExternalTaskClient\EngineUnavailableException;
use Kthoms\Operaton\ExternalTaskClient\ExternalTask;
use Kthoms\Operaton\ExternalTaskClient\Http\Request;
use Kthoms\Operaton\ExternalTaskClient\Http\Response;
use Kthoms\Operaton\ExternalTaskClient\Http\Transport;
use Kthoms\Operaton\ExternalTaskClient\Subscription;
use Kthoms\Operaton\ExternalTaskClient\Version;
use Psr\Log\LoggerInterface;

/**
 * HTTP access to the engine REST API: request building, retries of task service calls and the mapping
 * of every answer outside 2xx to an {@see EngineException}.
 *
 * @internal
 */
final class EngineApi
{
    /** The engine stores error messages in a 666 character column. */
    public const MAX_ERROR_MESSAGE = 666;

    private const RETRYABLE_STATUS = [502, 503, 504];
    private const RETRY_BASE_DELAY = 0.25;

    /** @var \Closure(float): void */
    private readonly \Closure $sleeper;

    /** @param \Closure(float): void $sleeper */
    public function __construct(
        private readonly ClientConfig $config,
        private readonly Transport $transport,
        private readonly LoggerInterface $logger,
        \Closure $sleeper,
    ) {
        $this->sleeper = $sleeper;
    }

    /**
     * @param list<Subscription> $subscriptions
     *
     * @return list<ExternalTask>
     */
    public function fetchAndLock(array $subscriptions, int $maxTasks): array
    {
        $body = [
            'workerId' => $this->config->workerId,
            'maxTasks' => $maxTasks,
            'usePriority' => $this->config->usePriority,
            'asyncResponseTimeout' => ClientConfig::millis($this->config->asyncResponseTimeout),
            'topics' => array_map(fn (Subscription $s): array => $s->toRest($this->config), $subscriptions),
        ];
        $timeout = (float) $this->config->asyncResponseTimeout + (float) $this->config->requestTimeout;
        $response = $this->send('POST', '/external-task/fetchAndLock', $body, false, $timeout);
        $tasks = json_decode($response->body, true);
        if (!is_array($tasks) || !array_is_list($tasks)) {
            throw $this->unreadable($response, 'POST', '/external-task/fetchAndLock', 'a JSON array of external tasks');
        }
        $out = [];
        foreach ($tasks as $task) {
            if (!is_array($task)) {
                throw $this->unreadable($response, 'POST', '/external-task/fetchAndLock', 'a JSON array of external tasks');
            }
            $out[] = ExternalTask::fromRest($task);
        }

        return $out;
    }

    /** @param array<string, mixed>|\stdClass $body */
    public function post(string $path, array|\stdClass $body): void
    {
        $this->send('POST', $path, $body, true);
    }

    /** @param array<string, mixed>|\stdClass $body */
    public function put(string $path, array|\stdClass $body): void
    {
        $this->send('PUT', $path, $body, true);
    }

    public function getBytes(string $path): string
    {
        return $this->send('GET', $path, null, true)->body;
    }

    /** @param array<string, mixed>|\stdClass|null $body */
    private function send(string $method, string $path, array|\stdClass|null $body, bool $retry, ?float $timeout = null): Response
    {
        $url = $this->config->root() . $path;
        $headers = ['Accept' => 'application/json', 'User-Agent' => 'operaton-external-task-client-php/' . Version::VERSION];
        $json = null;
        if ($body !== null) {
            $json = json_encode($body, JSON_THROW_ON_ERROR | JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE | JSON_PRESERVE_ZERO_FRACTION);
            $headers['Content-Type'] = 'application/json';
        }
        foreach ($this->config->headers as $name => $value) {
            $headers[$name] = $value;
        }
        $timeout ??= (float) $this->config->requestTimeout;

        $attempts = ($retry ? $this->config->serviceRetries : 0) + 1;
        for ($attempt = 1; $attempt <= $attempts; ++$attempt) {
            // the credentials are read per attempt: a token provider may refresh them
            $h = $headers;
            if ($this->config->auth !== null) {
                $h['Authorization'] = $this->config->auth->headerValue();
            }
            try {
                $response = $this->transport->send(new Request($method, $url, $h, $json, $timeout));
            } catch (EngineUnavailableException $e) {
                if ($attempt < $attempts) {
                    $this->logger->warning('{method} {url} failed ({error}), retrying', ['method' => $method, 'url' => $url, 'error' => $e->getMessage()]);
                    ($this->sleeper)(self::RETRY_BASE_DELAY * (2 ** ($attempt - 1)));
                    continue;
                }
                throw $e;
            }
            if (in_array($response->status, self::RETRYABLE_STATUS, true) && $attempt < $attempts) {
                ($this->sleeper)(self::RETRY_BASE_DELAY * (2 ** ($attempt - 1)));
                continue;
            }
            if ($response->isSuccess()) {
                return $response;
            }
            throw self::engineError($response, $method, $url);
        }
        throw new \LogicException('unreachable'); // @codeCoverageIgnore
    }

    private function unreadable(Response $response, string $method, string $path, string $expected): EngineException
    {
        return new EngineException(
            $response->status,
            'the answer is not ' . $expected . ': ' . self::excerpt($response->body),
            null,
            $method,
            $this->config->root() . $path,
            $response->body,
        );
    }

    /** The exception for an answer outside 2xx. */
    public static function engineError(Response $response, string $method, string $url): EngineException
    {
        $type = null;
        $message = 'no message';
        $decoded = json_decode($response->body, true);
        if ($response->status >= 300 && $response->status < 400) {
            $message = 'redirect not followed';
        } elseif (is_array($decoded)) {
            $type = isset($decoded['type']) && is_string($decoded['type']) ? $decoded['type'] : null;
            if (isset($decoded['message']) && is_string($decoded['message']) && $decoded['message'] !== '') {
                $message = $decoded['message'];
            }
        } elseif (trim($response->body) !== '') {
            $message = self::excerpt($response->body);
        }

        return new EngineException($response->status, $message, $type, $method, $url, $response->body);
    }

    private static function excerpt(string $body): string
    {
        $text = trim($body);

        return strlen($text) > 500 ? substr($text, 0, 500) . '...' : $text;
    }
}
