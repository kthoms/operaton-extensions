<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

// Starts a process instance after a delay, from another process: `php start-later.php <delay seconds>
// <engine url> <topic>`. The long-polling test runs a fetch that is already waiting when the task appears.

[, $delay, $url, $topic] = $argv;
usleep((int) round((float) $delay * 1_000_000));
$curl = curl_init(rtrim($url, '/') . '/process-definition/key/php-client-it/start');
curl_setopt_array($curl, [
    CURLOPT_POST => true,
    CURLOPT_RETURNTRANSFER => true,
    CURLOPT_HTTPHEADER => ['Content-Type: application/json'],
    CURLOPT_POSTFIELDS => json_encode(['variables' => ['topic' => ['value' => $topic, 'type' => 'String']]], JSON_THROW_ON_ERROR),
]);
$body = curl_exec($curl);
if (curl_getinfo($curl, CURLINFO_RESPONSE_CODE) !== 200) {
    fwrite(STDERR, 'start-later failed: ' . (string) $body . "\n");
    exit(1);
}
