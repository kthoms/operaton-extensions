<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Tests\Support;

use Kthoms\Operaton\ExternalTaskClient\ClientConfig;

/**
 * A minimal REST helper of the integration tests: it talks to the engine with plain curl, never through
 * the client under test, so that what the client did is read back independently.
 */
final class Engine
{
    public readonly string $url;
    public readonly string $version;

    public function __construct()
    {
        $url = getenv('OPERATON_URL');
        $version = getenv('OPERATON_VERSION');
        if ($url === false || $url === '' || $version === false || $version === '') {
            throw new \RuntimeException('OPERATON_URL and OPERATON_VERSION must name a running engine (operaton/operaton:<version>): the integration tests never skip');
        }
        $this->url = rtrim($url, '/');
        $this->version = $version;
    }

    public function config(int|float $asyncResponseTimeout = 1, int $maxTasks = 10, int|float $lockDuration = 30): ClientConfig
    {
        return new ClientConfig(
            baseUrl: $this->url,
            asyncResponseTimeout: $asyncResponseTimeout,
            maxTasks: $maxTasks,
            lockDuration: $lockDuration,
            defaultRetryTimeout: 0,
            requestTimeout: 15,
        );
    }

    public function uniqueTopic(string $prefix = 'php-it'): string
    {
        return $prefix . '-' . bin2hex(random_bytes(6));
    }

    /** Deploys a BPMN file (unchanged deployments are not repeated). */
    public function deploy(string $file): void
    {
        $this->call('POST', '/deployment/create', null, [
            'deployment-name' => basename($file),
            'enable-duplicate-filtering' => 'true',
            'data' => new \CURLFile($file, 'text/xml', basename($file)),
        ]);
    }

    /**
     * Starts an instance of the process `$key` and returns its id.
     *
     * @param array<string, mixed> $variables REST typed variables, by name
     */
    public function start(string $key, array $variables = [], ?string $businessKey = null): string
    {
        $body = ['variables' => (object) $variables];
        if ($businessKey !== null) {
            $body['businessKey'] = $businessKey;
        }
        $instance = $this->call('POST', "/process-definition/key/$key/start", $body);
        \assert(is_array($instance) && is_string($instance['id']));

        return $instance['id'];
    }

    /** Starts a `php-client-it` instance that waits on `$topic`. @param array<string, mixed> $variables */
    public function startIt(string $topic, array $variables = [], ?string $businessKey = null): string
    {
        return $this->start('php-client-it', ['topic' => ['value' => $topic, 'type' => 'String']] + $variables, $businessKey);
    }

    /** @return array<string, mixed>|null the external task of an instance, null if it has none */
    public function externalTask(string $instanceId): ?array
    {
        $tasks = $this->call('GET', '/external-task?processInstanceId=' . $instanceId);
        \assert(is_array($tasks));

        return $tasks[0] ?? null;
    }

    /** @return list<string> the ids of the activities the instance currently waits in */
    public function activities(string $instanceId): array
    {
        $tree = $this->call('GET', "/process-instance/$instanceId/activity-instances");
        \assert(is_array($tree));

        return array_values(array_map(static fn (array $a): string => $a['activityId'], $tree['childActivityInstances'] ?? []));
    }

    /** @return array<string, array<string, mixed>> the variables, undeserialised */
    public function variables(string $instanceId): array
    {
        $variables = $this->call('GET', "/process-instance/$instanceId/variables?deserializeValues=false");
        \assert(is_array($variables));

        return $variables;
    }

    /** @return list<array<string, mixed>> */
    public function incidents(string $instanceId): array
    {
        $incidents = $this->call('GET', '/incident?processInstanceId=' . $instanceId);
        \assert(is_array($incidents));

        return array_values($incidents);
    }

    public function deleteInstance(string $instanceId): void
    {
        $this->call('DELETE', "/process-instance/$instanceId?skipCustomListeners=true");
    }

    /** Polls until `$condition` holds (never a fixed sleep); fails the test after `$timeout` seconds. */
    public function await(\Closure $condition, string $what, float $timeout = 30.0): void
    {
        $deadline = microtime(true) + $timeout;
        while (!$condition()) {
            if (microtime(true) > $deadline) {
                throw new \RuntimeException("timed out waiting for $what");
            }
            usleep(100_000);
        }
    }

    /**
     * @param array<string, mixed>|null $json
     * @param array<string, mixed>|null $multipart
     */
    public function call(string $method, string $path, ?array $json = null, ?array $multipart = null, string $accept = 'application/json'): mixed
    {
        $curl = curl_init($this->url . $path);
        $headers = ['Accept: ' . $accept];
        /** @var array<int, mixed> $options */
        $options = [CURLOPT_CUSTOMREQUEST => $method, CURLOPT_RETURNTRANSFER => true, CURLOPT_FOLLOWLOCATION => false, CURLOPT_TIMEOUT => 30];
        if ($json !== null) {
            $options[CURLOPT_POSTFIELDS] = json_encode($json, JSON_THROW_ON_ERROR);
            $headers[] = 'Content-Type: application/json';
        }
        if ($multipart !== null) {
            $options[CURLOPT_POSTFIELDS] = $multipart;
        }
        $options[CURLOPT_HTTPHEADER] = $headers;
        curl_setopt_array($curl, $options);
        $body = curl_exec($curl);
        $status = curl_getinfo($curl, CURLINFO_RESPONSE_CODE);
        if (!is_string($body) || $status < 200 || $status >= 300) {
            throw new \RuntimeException("$method $path failed: " . (is_string($body) ? "HTTP $status $body" : curl_error($curl)));
        }

        if ($accept !== 'application/json') {
            return $body;
        }

        return $body === '' ? null : json_decode($body, true, 512, JSON_THROW_ON_ERROR);
    }

    /** @return string the id of the end event the finished instance ended in */
    public function endEvent(string $instanceId): string
    {
        $activities = $this->call('GET', "/history/activity-instance?processInstanceId=$instanceId&activityType=noneEndEvent");
        \assert(is_array($activities) && count($activities) === 1, 'the instance ended in exactly one end event');

        return $activities[0]['activityId'];
    }
}
