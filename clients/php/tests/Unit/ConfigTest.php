<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Tests\Unit;

use Kthoms\Operaton\ExternalTaskClient\Auth;
use Kthoms\Operaton\ExternalTaskClient\BackOff;
use Kthoms\Operaton\ExternalTaskClient\ClientConfig;
use Kthoms\Operaton\ExternalTaskClient\ConfigurationException;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\TestCase;

final class ConfigTest extends TestCase
{
    public function testDefaults(): void
    {
        $config = new ClientConfig();

        self::assertSame('http://localhost:8080/engine-rest', $config->baseUrl);
        self::assertSame(10, $config->maxTasks);
        self::assertSame(30, $config->asyncResponseTimeout);
        self::assertSame(60, $config->lockDuration);
        self::assertSame(3, $config->defaultRetries);
        self::assertSame(2, $config->serviceRetries);
        self::assertMatchesRegularExpression('/^operaton-php-.+-\d+-[0-9a-f]{8}$/', $config->workerId);
        self::assertNotSame($config->workerId, (new ClientConfig())->workerId);
    }

    public function testRootDropsTrailingSlashes(): void
    {
        self::assertSame('https://e.test/engine-rest', (new ClientConfig(baseUrl: 'https://e.test/engine-rest//'))->root());
    }

    /** @return iterable<string, array{array<string, mixed>, string}> */
    public static function invalid(): iterable
    {
        yield 'not http' => [['baseUrl' => 'ftp://e.test'], 'http(s) URL'];
        yield 'no host' => [['baseUrl' => 'http:///x'], 'http(s) URL'];
        yield 'user info' => [['baseUrl' => 'http://user:secret@e.test/engine-rest'], 'user info'];
        yield 'query' => [['baseUrl' => 'http://e.test/engine-rest?x=1'], 'query'];
        yield 'fragment' => [['baseUrl' => 'http://e.test/engine-rest#f'], 'fragment'];
        yield 'empty worker id' => [['workerId' => ''], 'workerId'];
        yield 'max tasks 0' => [['maxTasks' => 0], 'maxTasks'];
        yield 'negative retries' => [['defaultRetries' => -1], 'defaultRetries'];
        yield 'negative timeout' => [['asyncResponseTimeout' => -1], 'must not be negative'];
        yield 'zero lock' => [['lockDuration' => 0], 'lockDuration must be positive'];
        yield 'nan' => [['idleInterval' => NAN], 'number of seconds'];
        yield 'zero request timeout' => [['requestTimeout' => 0], 'requestTimeout must be positive'];
        yield 'bad header name' => [['headers' => ['X Bad' => 'v']], 'header name'];
        yield 'header injection' => [['headers' => ['X-Ok' => "v\r\nX-Evil: 1"]], 'line break'];
    }

    /** @param array<string, mixed> $arguments */
    #[DataProvider('invalid')]
    public function testInvalidValuesAreRefused(array $arguments, string $message): void
    {
        $this->expectException(ConfigurationException::class);
        $this->expectExceptionMessage($message);

        new ClientConfig(...$arguments);
    }

    public function testNoSecretInTheTextFormOfTheConfig(): void
    {
        $config = new ClientConfig(workerId: 'w', auth: Auth::basic('demo', 'topsecret'));

        foreach ([(string) $config, print_r($config, true), var_export((string) $config, true)] as $text) {
            self::assertStringNotContainsString('topsecret', $text);
            self::assertStringNotContainsString(base64_encode('demo:topsecret'), $text);
        }
        self::assertStringContainsString('password=***', (string) $config);
    }

    public function testSecretsAreMissingFromStackTraces(): void
    {
        $previous = ini_set('zend.exception_ignore_args', '0');
        try {
            $traces = [];
            foreach ([
                static fn () => Auth::basic('demo', ''),
                static fn () => Auth::bearer('tok en-SECRET1'),
                static fn () => Auth::bearer(static fn (): string => "bad\nSECRET2")->headerValue(),
            ] as $attempt) {
                try {
                    $attempt();
                    self::fail('expected a ConfigurationException');
                } catch (ConfigurationException $e) {
                    $traces[] = $e->getTraceAsString();
                }
            }
        } finally {
            ini_set('zend.exception_ignore_args', (string) $previous);
        }
        foreach ($traces as $trace) {
            self::assertStringNotContainsString('SECRET', $trace);
        }
        self::assertCount(3, $traces);
    }

    public function testBasicAuthHeader(): void
    {
        self::assertSame('Basic ' . base64_encode('demo:d3mo'), Auth::basic('demo', 'd3mo')->headerValue());
    }

    public function testBearerAuthHeaderStringAndRefreshingProvider(): void
    {
        self::assertSame('Bearer abc.def', Auth::bearer('abc.def')->headerValue());

        $n = 0;
        $auth = Auth::bearer(static function () use (&$n): string {
            return 'token-' . ++$n;
        });
        self::assertSame('Bearer token-1', $auth->headerValue());
        self::assertSame('Bearer token-2', $auth->headerValue());
    }

    /** @return iterable<string, array{\Closure(): Auth, string}> */
    public static function incompleteCredentials(): iterable
    {
        yield 'user without password' => [static fn (): Auth => Auth::basic('demo', ''), 'needs a password'];
        yield 'empty user' => [static fn (): Auth => Auth::basic('', 'x'), 'user name'];
        yield 'user with colon' => [static fn (): Auth => Auth::basic('a:b', 'x'), 'colon'];
        yield 'empty token' => [static fn (): Auth => Auth::bearer(''), 'empty'];
        yield 'token with line break' => [static fn (): Auth => Auth::bearer("abc\r\nX-Evil: 1"), 'control character'];
        yield 'token with space' => [static fn (): Auth => Auth::bearer('abc def'), 'space'];
        yield 'provider returns a line break' => [static fn (): Auth => tap(Auth::bearer(static fn (): string => "a\nb")), 'control character'];
    }

    /** @param \Closure(): Auth $make */
    #[DataProvider('incompleteCredentials')]
    public function testIncompleteCredentialsAreRefusedNotSentAsNoAuthentication(\Closure $make, string $message): void
    {
        $this->expectException(ConfigurationException::class);
        $this->expectExceptionMessage($message);

        $make();
    }

    public function testRefusalNeverRepeatsTheSecret(): void
    {
        try {
            Auth::bearer("s3cret\nX-Evil: 1");
            self::fail('expected a ConfigurationException');
        } catch (ConfigurationException $e) {
            self::assertStringNotContainsString('s3cret', $e->getMessage());
        }
    }

    public function testBackOffGrowsExponentiallyAndIsCapped(): void
    {
        $backOff = new BackOff(initial: 1, factor: 2, maximum: 10, jitter: 0);

        self::assertSame([1.0, 2.0, 4.0, 8.0, 10.0, 10.0], array_map($backOff->delay(...), [1, 2, 3, 4, 5, 6]));
    }

    public function testBackOffJitterStaysInItsBand(): void
    {
        $backOff = new BackOff(initial: 10, factor: 1, maximum: 10, jitter: 0.25);

        for ($i = 0; $i < 200; ++$i) {
            $delay = $backOff->delay(1);
            self::assertGreaterThanOrEqual(7.5, $delay);
            self::assertLessThanOrEqual(12.5, $delay);
        }
    }

    /** @return iterable<string, array{array<string, float>}> */
    public static function invalidBackOff(): iterable
    {
        yield 'zero initial' => [['initial' => 0.0]];
        yield 'maximum below initial' => [['initial' => 5.0, 'maximum' => 1.0]];
        yield 'factor below one' => [['factor' => 0.5]];
        yield 'jitter one' => [['jitter' => 1.0]];
        yield 'negative jitter' => [['jitter' => -0.1]];
    }

    /** @param array<string, float> $arguments */
    #[DataProvider('invalidBackOff')]
    public function testInvalidBackOffIsRefused(array $arguments): void
    {
        $this->expectException(ConfigurationException::class);

        new BackOff(...$arguments);
    }
}

/** Calls the provider the way a request would, so that a bad token surfaces. */
function tap(Auth $auth): Auth
{
    $auth->headerValue();

    return $auth;
}
