<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

/**
 * What a worker fetches for one topic, and the handler that processes it. Created by
 * {@see ExternalTaskClient::subscribe()}; {@see Subscription::unsubscribe()} removes it again. Unset
 * (`null`, empty) filters are not sent to the engine. `$variables = null` fetches all process variables,
 * `[]` fetches none.
 */
final class Subscription
{
    /** @var \Closure(Subscription): void|null */
    private ?\Closure $detach = null;

    /**
     * @param \Closure                                                           $handler `fn(ExternalTask, TaskService): array|null`
     * @param list<string>|null                                                  $variables
     * @param list<string>                                                       $processDefinitionIds
     * @param list<string>                                                       $processDefinitionKeys
     * @param list<string>                                                       $tenantIds
     * @param array<string, scalar|null>                                         $processVariables
     */
    public function __construct(
        public readonly string $topic,
        public readonly \Closure $handler,
        public readonly int|float|null $lockDuration = null,
        public readonly ?array $variables = null,
        public readonly bool $localVariables = false,
        public readonly ?string $businessKey = null,
        public readonly ?string $processDefinitionId = null,
        public readonly array $processDefinitionIds = [],
        public readonly ?string $processDefinitionKey = null,
        public readonly array $processDefinitionKeys = [],
        public readonly ?string $processDefinitionVersionTag = null,
        public readonly ?string $tenantId = null,
        public readonly array $tenantIds = [],
        public readonly bool $withoutTenantId = false,
        public readonly array $processVariables = [],
        public readonly ?bool $includeExtensionProperties = null,
    ) {
        if ($topic === '') {
            throw new ConfigurationException('topic must be a non-empty string');
        }
        if ($lockDuration !== null) {
            ClientConfig::checkDuration($lockDuration, 'lockDuration');
            if (ClientConfig::millis($lockDuration) < 1) {
                throw new ConfigurationException("lockDuration of topic '$topic' must be positive");
            }
        }
        foreach (['variables' => $variables ?? [], 'processDefinitionIds' => $processDefinitionIds,
            'processDefinitionKeys' => $processDefinitionKeys, 'tenantIds' => $tenantIds] as $name => $list) {
            foreach ($list as $item) {
                if (!is_string($item) || $item === '') {
                    throw new ConfigurationException("$name must be a list of non-empty strings");
                }
            }
        }
        if ($withoutTenantId && ($tenantId !== null || $tenantIds !== [])) {
            throw new ConfigurationException('withoutTenantId cannot be combined with tenant ids');
        }
        foreach ($processVariables as $name => $value) {
            if (!is_string($name) || $name === '' || !(is_scalar($value) || $value === null)) {
                throw new ConfigurationException('processVariables maps names to plain scalar values');
            }
        }
    }

    /** Stops fetching this topic. Tasks already fetched are still processed. */
    public function unsubscribe(): void
    {
        if ($this->detach === null) {
            throw new ConfigurationException('the subscription is not attached to a client');
        }
        ($this->detach)($this);
    }

    /** @internal Called by the client that created the subscription. */
    public function attach(\Closure $detach): void
    {
        $this->detach = $detach;
    }

    /**
     * The `topics` element of the `fetchAndLock` request.
     *
     * @internal
     *
     * @return array<string, mixed>
     */
    public function toRest(ClientConfig $config): array
    {
        $body = [
            'topicName' => $this->topic,
            'lockDuration' => ClientConfig::millis($this->lockDuration ?? $config->lockDuration),
            'deserializeValues' => false,
            'localVariables' => $this->localVariables,
            'includeExtensionProperties' => $this->includeExtensionProperties ?? $config->includeExtensionProperties,
        ];
        if ($this->variables !== null) {
            $body['variables'] = array_values($this->variables);
        }
        if ($this->businessKey !== null && $this->businessKey !== '') {
            $body['businessKey'] = $this->businessKey;
        }
        $ids = self::merge($this->processDefinitionId, $this->processDefinitionIds);
        if (count($ids) === 1) {
            $body['processDefinitionId'] = $ids[0];
        } elseif ($ids !== []) {
            $body['processDefinitionIdIn'] = $ids;
        }
        $keys = self::merge($this->processDefinitionKey, $this->processDefinitionKeys);
        if (count($keys) === 1) {
            $body['processDefinitionKey'] = $keys[0];
        } elseif ($keys !== []) {
            $body['processDefinitionKeyIn'] = $keys;
        }
        if ($this->processDefinitionVersionTag !== null && $this->processDefinitionVersionTag !== '') {
            $body['processDefinitionVersionTag'] = $this->processDefinitionVersionTag;
        }
        $tenants = self::merge($this->tenantId, $this->tenantIds);
        if ($tenants !== []) {
            $body['tenantIdIn'] = $tenants;
        }
        if ($this->withoutTenantId) {
            $body['withoutTenantId'] = true;
        }
        if ($this->processVariables !== []) {
            $body['processVariables'] = (object) $this->processVariables;
        }

        return $body;
    }

    /**
     * @param list<string> $many
     *
     * @return list<string>
     */
    private static function merge(?string $single, array $many): array
    {
        $merged = $single !== null && $single !== '' ? [$single] : [];
        foreach ($many as $item) {
            if (!in_array($item, $merged, true)) {
                $merged[] = $item;
            }
        }

        return $merged;
    }
}
