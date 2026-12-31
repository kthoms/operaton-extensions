<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Tests\Unit;

use Kthoms\Operaton\ExternalTaskClient\ClientConfig;
use Kthoms\Operaton\ExternalTaskClient\ConfigurationException;
use Kthoms\Operaton\ExternalTaskClient\Subscription;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\TestCase;

final class SubscriptionTest extends TestCase
{
    private static function config(): ClientConfig
    {
        return new ClientConfig(workerId: 'w', lockDuration: 60, includeExtensionProperties: true);
    }

    /** @param array<string, mixed> $options */
    private static function rest(array $options = []): array
    {
        return (new Subscription('t', static fn (): null => null, ...$options))->toRest(self::config());
    }

    public function testDefaultsFetchAllVariablesWithoutDeserialisationAndSendNoFilters(): void
    {
        self::assertSame([
            'topicName' => 't',
            'lockDuration' => 60000,
            'deserializeValues' => false,
            'localVariables' => false,
            'includeExtensionProperties' => true,
        ], self::rest());
    }

    public function testVariablesNullFetchesAllAndEmptyListFetchesNone(): void
    {
        self::assertArrayNotHasKey('variables', self::rest(['variables' => null]));
        self::assertSame([], self::rest(['variables' => []])['variables']);
        self::assertSame(['a', 'b'], self::rest(['variables' => ['a', 'b']])['variables']);
    }

    public function testLockDurationOfASubscriptionOverridesTheDefault(): void
    {
        self::assertSame(1500, self::rest(['lockDuration' => 1.5])['lockDuration']);
    }

    public function testFiltersAreSentAsSingleOrInForm(): void
    {
        $one = self::rest(['processDefinitionKey' => 'k', 'processDefinitionId' => 'i', 'businessKey' => 'bk', 'processDefinitionVersionTag' => 'v1']);
        self::assertSame('k', $one['processDefinitionKey']);
        self::assertSame('i', $one['processDefinitionId']);
        self::assertSame('bk', $one['businessKey']);
        self::assertSame('v1', $one['processDefinitionVersionTag']);
        self::assertArrayNotHasKey('processDefinitionKeyIn', $one);

        $many = self::rest(['processDefinitionKey' => 'a', 'processDefinitionKeys' => ['a', 'b'], 'processDefinitionIds' => ['x', 'y'], 'tenantId' => 't1', 'tenantIds' => ['t2']]);
        self::assertSame(['a', 'b'], $many['processDefinitionKeyIn']);
        self::assertSame(['x', 'y'], $many['processDefinitionIdIn']);
        self::assertSame(['t1', 't2'], $many['tenantIdIn']);
        self::assertArrayNotHasKey('processDefinitionKey', $many);
    }

    public function testProcessVariablesAreAnObjectAndWithoutTenantIsAFlag(): void
    {
        $rest = self::rest(['processVariables' => ['region' => 'EU', 'vip' => true], 'withoutTenantId' => true]);

        self::assertSame('{"region":"EU","vip":true}', json_encode($rest['processVariables']));
        self::assertTrue($rest['withoutTenantId']);
    }

    public function testPerSubscriptionExtensionPropertiesOverrideTheConfig(): void
    {
        self::assertFalse(self::rest(['includeExtensionProperties' => false])['includeExtensionProperties']);
    }

    /** @return iterable<string, array{array<string, mixed>, string}> */
    public static function invalid(): iterable
    {
        yield 'zero lock' => [['lockDuration' => 0], 'must be positive'];
        yield 'negative lock' => [['lockDuration' => -5], 'must not be negative'];
        yield 'empty variable name' => [['variables' => ['']], 'variables'];
        yield 'tenant and without tenant' => [['tenantId' => 'a', 'withoutTenantId' => true], 'withoutTenantId'];
        yield 'nested process variable' => [['processVariables' => ['a' => [1]]], 'plain scalar'];
        yield 'empty key in list' => [['processDefinitionKeys' => ['a', '']], 'processDefinitionKeys'];
    }

    /** @param array<string, mixed> $options */
    #[DataProvider('invalid')]
    public function testInvalidSubscriptionsAreRefused(array $options, string $message): void
    {
        $this->expectException(ConfigurationException::class);
        $this->expectExceptionMessage($message);

        new Subscription('t', static fn (): null => null, ...$options);
    }

    public function testAnEmptyTopicIsRefused(): void
    {
        $this->expectException(ConfigurationException::class);

        new Subscription('', static fn (): null => null);
    }

    public function testUnsubscribeNeedsAClient(): void
    {
        $this->expectException(ConfigurationException::class);

        (new Subscription('t', static fn (): null => null))->unsubscribe();
    }
}
