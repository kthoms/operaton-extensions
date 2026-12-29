<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

// Deploys order-fulfilment.bpmn and starts three orders: one that can be reserved, one that is out of
// stock and one with an unknown product (which ends in an incident).
//
//   php deploy_and_start.php
//
// Environment: OPERATON_URL (default http://localhost:8080/engine-rest), OPERATON_USER and
// OPERATON_PASSWORD for a protected REST API.

$base = rtrim((string) (getenv('OPERATON_URL') ?: 'http://localhost:8080/engine-rest'), '/');

/**
 * @param array<string, mixed>|null $json
 * @param array<string, mixed>|null $multipart
 */
function call(string $method, string $url, ?array $json = null, ?array $multipart = null): mixed
{
    $user = (string) getenv('OPERATON_USER');
    $curl = curl_init($url);
    $headers = ['Accept: application/json'];
    /** @var array<int, mixed> $options */
    $options = [CURLOPT_CUSTOMREQUEST => $method, CURLOPT_RETURNTRANSFER => true, CURLOPT_FOLLOWLOCATION => false];
    if ($json !== null) {
        $options[CURLOPT_POSTFIELDS] = json_encode($json, JSON_THROW_ON_ERROR);
        $headers[] = 'Content-Type: application/json';
    }
    if ($multipart !== null) {
        $options[CURLOPT_POSTFIELDS] = $multipart;
    }
    if ($user !== '') {
        $password = getenv('OPERATON_PASSWORD');
        if ($password === false || $password === '') {
            fwrite(STDERR, "OPERATON_USER is set but OPERATON_PASSWORD is not: set both\n");
            exit(2);
        }
        $options[CURLOPT_USERPWD] = $user . ':' . $password;
    }
    $options[CURLOPT_HTTPHEADER] = $headers;
    curl_setopt_array($curl, $options);
    $body = curl_exec($curl);
    $status = curl_getinfo($curl, CURLINFO_RESPONSE_CODE);
    if (!is_string($body) || $status < 200 || $status >= 300) {
        fwrite(STDERR, "$method $url failed: " . ($body === false ? curl_error($curl) : "HTTP $status $body") . "\n");
        exit(1);
    }

    return $body === '' ? null : json_decode($body, true, 512, JSON_THROW_ON_ERROR);
}

$file = new CURLFile(__DIR__ . '/order-fulfilment.bpmn', 'text/xml', 'order-fulfilment.bpmn');
call('POST', "$base/deployment/create", null, ['deployment-name' => 'order-fulfilment', 'deploy-changed-only' => 'true', 'data' => $file]);

$orders = [
    'ORD-1001' => [['sku' => 'KEYBOARD-1', 'quantity' => 2], ['sku' => 'MONITOR-4K', 'quantity' => 1]],
    'ORD-1002' => [['sku' => 'WEBCAM-HD', 'quantity' => 3]],
    'ORD-1003' => [['sku' => 'TYPEWRITER-X', 'quantity' => 1]],
];
foreach ($orders as $businessKey => $lines) {
    /** @var array{id: string} $instance */
    $instance = call('POST', "$base/process-definition/key/order-fulfilment/start", [
        'businessKey' => $businessKey,
        'variables' => ['order' => ['type' => 'Json', 'value' => json_encode(['customer' => 'ACME GmbH', 'lines' => $lines], JSON_THROW_ON_ERROR)]],
    ]);
    echo "started $businessKey: process instance {$instance['id']}\n";
}
