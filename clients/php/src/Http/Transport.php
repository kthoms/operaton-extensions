<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Http;

/**
 * Sends one HTTP request. The default is {@see CurlTransport}; implement this interface to use another
 * HTTP stack (a proxy, mTLS, a fake in a test).
 *
 * An implementation returns every answer, whatever its status, and does not follow redirects. It throws
 * {@see \Kthoms\Operaton\ExternalTaskClient\EngineUnavailableException} when no answer arrives
 * (connection refused, timeout, TLS error); the message must not contain headers.
 */
interface Transport
{
    public function send(Request $request): Response;
}
