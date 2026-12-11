<?php

return [
    // Root URL of AssetOps, including any context path (e.g. http://host:8080/assetops).
    'base_url' => rtrim((string) env('ASSETOPS_BASE_URL', 'http://localhost:8080'), '/'),

    // Personal API token with the scopes reports:read and assets:read. Read from the environment only.
    'token' => env('ASSETOPS_API_TOKEN'),

    // Seconds to wait for each API request.
    'timeout' => (int) env('ASSETOPS_TIMEOUT', 10),

    // Extra attempts after a connection failure or a 502/503/504 answer. Only GET requests are made.
    'retries' => 2,

    'basic_auth' => [
        'user' => env('REPORTING_BASIC_AUTH_USER'),
        'password' => env('REPORTING_BASIC_AUTH_PASSWORD'),
    ],
];
