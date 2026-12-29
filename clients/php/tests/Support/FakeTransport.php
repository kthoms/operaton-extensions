<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Tests\Support;

use Kthoms\Operaton\ExternalTaskClient\EngineUnavailableException;
use Kthoms\Operaton\ExternalTaskClient\Http\Request;
use Kthoms\Operaton\ExternalTaskClient\Http\Response;
use Kthoms\Operaton\ExternalTaskClient\Http\Transport;

/**
 * An in-process engine: answers are queued per call (a Response, an exception, or a closure taking the
 * Request), and every request is recorded. An empty queue fails the test loudly.
 */
final class FakeTransport implements Transport
{
    /** @var list<Request> */
    public array $requests = [];
    /** @var list<Response|\Throwable|\Closure(Request): Response> */
    private array $queue = [];
    private ?\Closure $fallback = null;

    /** @param Response|\Throwable|\Closure(Request): Response ...$answers */
    public function queue(Response|\Throwable|\Closure ...$answers): self
    {
        foreach ($answers as $answer) {
            $this->queue[] = $answer;
        }

        return $this;
    }

    /** Answers every request once the queue is empty. @param \Closure(Request): Response $fallback */
    public function fallback(\Closure $fallback): self
    {
        $this->fallback = $fallback;

        return $this;
    }

    /** @param array<mixed>|list<array<mixed>> $body */
    public static function json(array $body, int $status = 200): Response
    {
        return new Response($status, json_encode($body, JSON_THROW_ON_ERROR));
    }

    public function send(Request $request): Response
    {
        $this->requests[] = $request;
        $answer = array_shift($this->queue) ?? $this->fallback;
        if ($answer === null) {
            throw new \LogicException("no answer queued for $request");
        }
        if ($answer instanceof \Throwable) {
            throw $answer;
        }

        return $answer instanceof Response ? $answer : $answer($request);
    }

    /** @return array<string, mixed> the decoded JSON body of request `$index` (negative: from the end) */
    public function body(int $index): array
    {
        $request = $this->requests[$index < 0 ? count($this->requests) + $index : $index];
        $decoded = json_decode((string) $request->body, true, 512, JSON_THROW_ON_ERROR);
        \assert(is_array($decoded));

        return $decoded;
    }

    /** @return list<string> "METHOD path" of every request, the engine root removed */
    public function calls(): array
    {
        return array_map(static fn (Request $r): string => $r->method . ' ' . substr($r->url, strlen('http://engine.test/engine-rest')), $this->requests);
    }

    /** @param bool $requestNotSent true: the connection failed, the request never left; false: a timeout, the outcome is unknown */
    public static function unavailable(bool $requestNotSent = false): EngineUnavailableException
    {
        return new EngineUnavailableException($requestNotSent ? 'connection refused' : 'timeout', $requestNotSent);
    }
}
