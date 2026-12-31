<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Tests\Unit;

use Kthoms\Operaton\ExternalTaskClient\Auth;
use Kthoms\Operaton\ExternalTaskClient\ClientConfig;
use Kthoms\Operaton\ExternalTaskClient\ConfigurationException;
use Kthoms\Operaton\ExternalTaskClient\EngineException;
use Kthoms\Operaton\ExternalTaskClient\EngineUnavailableException;
use Kthoms\Operaton\ExternalTaskClient\ExternalTaskClient;
use Kthoms\Operaton\ExternalTaskClient\Http\CurlTransport;
use Kthoms\Operaton\ExternalTaskClient\Http\Request;
use Kthoms\Operaton\ExternalTaskClient\Internal\EngineApi;
use Kthoms\Operaton\ExternalTaskClient\Tests\Support\ArrayLogger;
use PHPUnit\Framework\TestCase;

/** The real HTTP transport against a stub engine served by `php -S` (tests/fixtures/stub-router.php). */
final class CurlTransportTest extends TestCase
{
    private static int $port;
    private static string $log;
    /** @var resource|null */
    private static $server = null;

    public static function setUpBeforeClass(): void
    {
        $socket = stream_socket_server('tcp://127.0.0.1:0', $errno, $error);
        self::assertNotFalse($socket, "no free port: $error");
        self::$port = (int) explode(':', (string) stream_socket_get_name($socket, false))[1];
        fclose($socket);

        self::$log = tempnam(sys_get_temp_dir(), 'stub-log') ?: self::fail('no temp file');
        $server = proc_open(
            [PHP_BINARY, '-S', '127.0.0.1:' . self::$port, __DIR__ . '/../fixtures/stub-router.php'],
            [0 => ['file', '/dev/null', 'r'], 1 => ['file', '/dev/null', 'w'], 2 => ['file', '/dev/null', 'w']],
            $pipes,
            null,
            ['STUB_LOG' => self::$log, 'PATH' => (string) getenv('PATH')],
        );
        self::assertIsResource($server);
        self::$server = $server;
        for ($i = 0; $i < 50; ++$i) {
            $probe = @stream_socket_client('tcp://127.0.0.1:' . self::$port, $e, $m, 0.2);
            if ($probe !== false) {
                fclose($probe);

                return;
            }
            usleep(100_000);
        }
        self::fail('the stub engine did not start');
    }

    public static function tearDownAfterClass(): void
    {
        if (self::$server !== null) {
            proc_terminate(self::$server);
            proc_close(self::$server);
        }
        @unlink(self::$log);
    }

    private static function url(string $path = ''): string
    {
        return 'http://127.0.0.1:' . self::$port . $path;
    }

    /** @return array{method: string, path: string, headers: array<string, string>, body: string} */
    private static function lastRequest(): array
    {
        $log = json_decode((string) file_get_contents(self::$log), true, 512, JSON_THROW_ON_ERROR);
        $log['body'] = (string) base64_decode($log['body'], true);

        return $log;
    }

    public function testSendsMethodHeadersAndBodyAndReadsTheAnswer(): void
    {
        $response = (new CurlTransport())->send(new Request('POST', self::url('/echo'), ['X-One' => '1', 'Content-Type' => 'application/json'], '{"a":"é"}'));

        self::assertSame(200, $response->status);
        $seen = self::lastRequest();
        self::assertSame('POST', $seen['method']);
        self::assertSame('1', $seen['headers']['X-One']);
        self::assertSame('{"a":"é"}', $seen['body']);
        self::assertSame('POST', json_decode($response->body, true)['method']);
    }

    public function testBinaryAnswersArriveByteForByte(): void
    {
        $response = (new CurlTransport())->send(new Request('GET', self::url('/binary')));

        self::assertSame("\x00\xFF\x10\r\n\x80binary", $response->body);
    }

    public function testRedirectsAreNotFollowed(): void
    {
        $response = (new CurlTransport())->send(new Request('POST', self::url('/redirect'), [], '{"secret":1}'));

        self::assertSame(302, $response->status);
        self::assertSame('/redirect', self::lastRequest()['path'], 'the redirect target was never requested');
    }

    public function testTheConnectionIsReusedAcrossRequests(): void
    {
        $transport = new CurlTransport();

        self::assertSame(200, $transport->send(new Request('GET', self::url('/echo')))->status);
        self::assertSame(200, $transport->send(new Request('POST', self::url('/echo'), [], 'x'))->status);
    }

    public function testATimeoutIsAnEngineUnavailableErrorWithoutHeaders(): void
    {
        $request = new Request('GET', self::url('/slow'), ['Authorization' => 'Bearer s3cret-token'], null, 0.5);

        try {
            (new CurlTransport())->send($request);
            self::fail('expected a timeout');
        } catch (EngineUnavailableException $e) {
            self::assertFalse($e->requestNotSent, 'after a timeout the engine may have executed the request');
            self::assertStringContainsString('curl error', $e->getMessage());
            self::assertStringContainsString('GET http://127.0.0.1:' . self::$port . '/slow', $e->getMessage());
            self::assertStringNotContainsString('s3cret-token', $e->getMessage());
        }
    }

    public function testAClosedPortIsAnEngineUnavailableErrorThatCertainlyWasNotSent(): void
    {
        try {
            (new CurlTransport(connectTimeout: 1.0))->send(new Request('GET', 'http://127.0.0.1:1/x'));
            self::fail('expected a connection error');
        } catch (EngineUnavailableException $e) {
            self::assertTrue($e->requestNotSent);
        }
    }

    public function testSwitchingTlsVerificationOffIsLoggedOnce(): void
    {
        $logger = new ArrayLogger();

        new CurlTransport(false, null, 10.0, $logger);
        new CurlTransport(true, null, 10.0, $logger);

        self::assertCount(1, $logger->messages('warning'));
        self::assertStringContainsString('tlsVerify=false', $logger->messages('warning')[0]);
    }

    public function testTheClientWarnsAtConstructionWhenTlsVerificationIsOff(): void
    {
        $logger = new ArrayLogger();

        new ExternalTaskClient(new ClientConfig(baseUrl: self::url('/engine-rest'), tlsVerify: false), null, $logger);
        new ExternalTaskClient(new ClientConfig(baseUrl: self::url('/engine-rest')), null, $logger);

        self::assertCount(1, $logger->messages('warning'));
    }

    public function testOnlyHttpAndHttpsAreSpoken(): void
    {
        $this->expectException(EngineUnavailableException::class);

        (new CurlTransport())->send(new Request('GET', 'file:///etc/passwd'));
    }

    public function testACaBundleThatIsNoFileIsRefused(): void
    {
        $this->expectException(ConfigurationException::class);

        new CurlTransport(true, '/does/not/exist.pem');
    }

    private function client(?Auth $auth): ExternalTaskClient
    {
        $config = new ClientConfig(baseUrl: self::url('/engine-rest'), workerId: 'w', auth: $auth, headers: ['X-Env' => 'test'], asyncResponseTimeout: 0, requestTimeout: 5);
        $client = new ExternalTaskClient($config, new CurlTransport(), new ArrayLogger());
        $client->subscribe('demo', static fn (): null => null);

        return $client;
    }

    public function testBasicAuthenticationReachesTheEngine(): void
    {
        $this->client(Auth::basic('demo', 'd3mo'))->runOnce();

        $headers = self::lastRequest()['headers'];
        self::assertSame('Basic ' . base64_encode('demo:d3mo'), $headers['Authorization']);
        self::assertSame('test', $headers['X-Env']);
        self::assertSame('/engine-rest/external-task/fetchAndLock', self::lastRequest()['path']);
    }

    public function testBearerAuthenticationReachesTheEngine(): void
    {
        $this->client(Auth::bearer('tok-123'))->runOnce();

        self::assertSame('Bearer tok-123', self::lastRequest()['headers']['Authorization']);
    }

    public function testNoAuthenticationSendsNoAuthorizationHeader(): void
    {
        $this->client(null)->runOnce();

        self::assertArrayNotHasKey('Authorization', self::lastRequest()['headers']);
    }

    public function testEngineErrorsKeepStatusTypeAndMessageOverTheWire(): void
    {
        $response = (new CurlTransport())->send(new Request('POST', self::url('/engine-error')));
        $error = EngineApi::engineError($response, 'POST', self::url('/engine-error'));

        self::assertInstanceOf(EngineException::class, $error);
        self::assertSame(404, $error->status);
        self::assertSame('InvalidRequestException', $error->errorType);
        self::assertSame('External task 4711 does not exist', $error->engineMessage);

        $text = EngineApi::engineError((new CurlTransport())->send(new Request('GET', self::url('/text-error'))), 'GET', 'u');
        self::assertInstanceOf(EngineException::class, $text);
        self::assertSame('plain failure', $text->engineMessage);
    }
}
