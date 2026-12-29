<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient\Http;

use Kthoms\Operaton\ExternalTaskClient\ConfigurationException;
use Kthoms\Operaton\ExternalTaskClient\EngineUnavailableException;

/** The default {@see Transport}: ext-curl, one reused handle (keep-alive), no redirects. */
final class CurlTransport implements Transport
{
    private ?\CurlHandle $handle = null;

    public function __construct(
        private readonly bool $verifyTls = true,
        private readonly ?string $caBundle = null,
        private readonly float $connectTimeout = 10.0,
    ) {
        if (!extension_loaded('curl')) {
            throw new ConfigurationException('ext-curl is required by the default transport; install it or pass your own Transport');
        }
        if ($caBundle !== null && !is_file($caBundle)) {
            throw new ConfigurationException('caBundle is not a file: ' . $caBundle);
        }
    }

    public function send(Request $request): Response
    {
        $handle = $this->handle ??= curl_init();
        curl_reset($handle);

        $headers = [];
        foreach ($request->headers as $name => $value) {
            $headers[] = $name . ': ' . $value;
        }
        /** @var array<int, mixed> $options */
        $options = [
            CURLOPT_CUSTOMREQUEST => $request->method,
            CURLOPT_URL => $request->url,
            CURLOPT_HTTPHEADER => $headers,
            CURLOPT_RETURNTRANSFER => true,
            CURLOPT_FOLLOWLOCATION => false,
            CURLOPT_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS,
            CURLOPT_CONNECTTIMEOUT_MS => max(1, (int) round($this->connectTimeout * 1000)),
            CURLOPT_TIMEOUT_MS => max(1, (int) round($request->timeout * 1000)),
            CURLOPT_SSL_VERIFYPEER => $this->verifyTls,
            CURLOPT_SSL_VERIFYHOST => $this->verifyTls ? 2 : 0,
        ];
        if ($request->body !== null) {
            $options[CURLOPT_POSTFIELDS] = $request->body;
        }
        if ($this->caBundle !== null) {
            $options[CURLOPT_CAINFO] = $this->caBundle;
        }
        if (!curl_setopt_array($handle, $options)) {
            throw new ConfigurationException('curl refused an option for ' . $request);
        }

        $body = curl_exec($handle);
        if ($body === false || !is_string($body)) {
            throw new EngineUnavailableException(sprintf('%s: curl error %d: %s', $request, curl_errno($handle), curl_error($handle)));
        }

        return new Response((int) curl_getinfo($handle, CURLINFO_RESPONSE_CODE), $body);
    }
}
