<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

// A stub engine for the transport tests, served by `php -S`. It records the last request in the file
// named by STUB_LOG (method, path, headers, body as base64) and answers by path.

$path = parse_url($_SERVER['REQUEST_URI'], PHP_URL_PATH);
$body = file_get_contents('php://input');
$log = [
    'method' => $_SERVER['REQUEST_METHOD'],
    'path' => $path,
    'headers' => getallheaders(),
    'body' => base64_encode($body === false ? '' : $body),
];
file_put_contents((string) getenv('STUB_LOG'), json_encode($log));

switch (true) {
    case $path === '/echo':
        header('Content-Type: application/json');
        echo json_encode($log);
        break;
    case $path === '/redirect':
        http_response_code(302);
        header('Location: /echo');
        echo 'moved';
        break;
    case $path === '/binary':
        header('Content-Type: application/octet-stream');
        echo "\x00\xFF\x10\r\n\x80binary";
        break;
    case $path === '/slow':
        sleep(3);
        echo '[]';
        break;
    case $path === '/engine-error':
        http_response_code(404);
        header('Content-Type: application/json');
        echo '{"type":"InvalidRequestException","message":"External task 4711 does not exist"}';
        break;
    case $path === '/text-error':
        http_response_code(500);
        echo 'plain failure';
        break;
    case str_ends_with($path, '/external-task/fetchAndLock'):
        header('Content-Type: application/json');
        echo '[]';
        break;
    default:
        http_response_code(404);
}
