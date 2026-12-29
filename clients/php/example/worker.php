<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

// Runs the stock reservation worker until Ctrl-C or SIGTERM.
//
//   php worker.php
//
// Environment: OPERATON_URL (default http://localhost:8080/engine-rest), OPERATON_USER and
// OPERATON_PASSWORD for a protected REST API, OPERATON_TOKEN for a bearer token.

use Kthoms\Operaton\ExternalTaskClient\Auth;
use Kthoms\Operaton\ExternalTaskClient\ClientConfig;
use Kthoms\Operaton\ExternalTaskClient\Example\StockReservation;

require __DIR__ . '/vendor/autoload.php';

$user = getenv('OPERATON_USER');
$token = getenv('OPERATON_TOKEN');
$auth = match (true) {
    $token !== false && $token !== '' => Auth::bearer($token),
    $user !== false && $user !== '' => Auth::basic($user, (string) getenv('OPERATON_PASSWORD')),
    default => null,
};
$url = getenv('OPERATON_URL');

$client = StockReservation::client(new ClientConfig(
    baseUrl: $url !== false && $url !== '' ? $url : ClientConfig::DEFAULT_BASE_URL,
    auth: $auth,
    asyncResponseTimeout: 10, // a short long poll: Ctrl-C is honoured within 10 seconds
));

fwrite(STDOUT, "worker for topic reserve-stock started, Ctrl-C to stop\n");
$client->run(); // SIGINT and SIGTERM stop it gracefully (needs ext-pcntl)
fwrite(STDOUT, "worker stopped\n");
