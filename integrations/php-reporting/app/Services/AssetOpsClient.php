<?php

namespace App\Services;

use Illuminate\Http\Client\ConnectionException;
use Illuminate\Http\Client\PendingRequest;
use Illuminate\Http\Client\Response;
use Illuminate\Support\Facades\Http;
use Illuminate\Support\Facades\Log;

/**
 * Read-only client for the AssetOps REST API.
 *
 * It only ever sends GET requests, authenticated with a bearer token whose scopes (reports:read,
 * assets:read) the server enforces, so this client could not change data even if it tried. It never
 * connects to the AssetOps database.
 */
class AssetOpsClient
{
    /** Upper bound for the CSV export kept in memory before it is passed on. */
    private const MAX_CSV_BYTES = 20 * 1024 * 1024;

    public function __construct(
        private readonly string $baseUrl,
        private readonly ?string $token,
        private readonly int $timeout = 10,
        private readonly int $retries = 2,
    ) {}

    public static function fromConfig(): self
    {
        return new self(
            (string) config('assetops.base_url'),
            config('assetops.token'),
            (int) config('assetops.timeout'),
            (int) config('assetops.retries'),
        );
    }

    /** Dashboard figures: GET /api/v1/reports/summary. */
    public function summary(?int $siteId, ?string $from, ?string $to): array
    {
        return $this->json('/api/v1/reports/summary', array_filter(
            ['siteId' => $siteId, 'from' => $from, 'to' => $to],
            fn ($value) => $value !== null && $value !== '',
        ));
    }

    /** Sites for the filter: GET /api/v1/sites. Each item has id, code and name. */
    public function sites(): array
    {
        return $this->json('/api/v1/sites');
    }

    /** The work order CSV export, as returned by AssetOps (its cells are already formula-safe). */
    public function workOrdersCsv(array $filters): string
    {
        $response = $this->get('/api/v1/reports/work-orders.csv', $filters, 'text/csv');
        $body = $response->body();
        if (strlen($body) > self::MAX_CSV_BYTES) {
            throw new AssetOpsException(AssetOpsException::BAD_RESPONSE, 'The export is larger than this client accepts; narrow the filters.');
        }

        return $body;
    }

    private function json(string $path, array $query = []): array
    {
        $data = $this->get($path, $query, 'application/json')->json();
        if (! is_array($data)) {
            throw new AssetOpsException(AssetOpsException::BAD_RESPONSE, 'AssetOps returned something other than JSON.');
        }

        return $data;
    }

    private function get(string $path, array $query, string $accept): Response
    {
        if (blank($this->token)) {
            throw new AssetOpsException(AssetOpsException::NOT_CONFIGURED, 'No API token is configured. Set ASSETOPS_API_TOKEN.');
        }

        try {
            $response = $this->request($accept)->get($this->baseUrl.$path, $query);
        } catch (ConnectionException $e) {
            Log::warning('AssetOps API unreachable', ['path' => $path, 'error' => $e->getMessage()]);
            throw new AssetOpsException(AssetOpsException::UNAVAILABLE, 'AssetOps cannot be reached at the moment. Try again shortly.');
        }

        if ($response->successful()) {
            return $response;
        }

        $status = $response->status();
        Log::warning('AssetOps API error', ['path' => $path, 'status' => $status]);

        throw match (true) {
            $status === 401 => new AssetOpsException(AssetOpsException::UNAUTHORIZED,
                'AssetOps refused the API token: it is wrong, expired or revoked, or its owner is disabled.', $status),
            $status === 403 => new AssetOpsException(AssetOpsException::FORBIDDEN,
                'The API token is not allowed to read this. It needs the scopes reports:read and assets:read, and its owner must be an admin or supervisor.', $status),
            $status === 400 => new AssetOpsException(AssetOpsException::INVALID_REQUEST, self::problemText($response), $status),
            in_array($status, [502, 503, 504], true) => new AssetOpsException(AssetOpsException::UNAVAILABLE,
                'AssetOps is temporarily unavailable. Try again shortly.', $status),
            default => new AssetOpsException(AssetOpsException::BAD_RESPONSE, "AssetOps answered with HTTP {$status}.", $status),
        };
    }

    private function request(string $accept): PendingRequest
    {
        return Http::withToken((string) $this->token)
            ->accept($accept)
            ->withUserAgent('assetops-php-reporting/1.0')
            ->timeout($this->timeout)
            ->connectTimeout(min($this->timeout, 5))
            // GET is safe to repeat; retry only when the server or the network failed, never on 4xx.
            ->retry($this->retries + 1, 300, function (\Throwable $e) {
                return $e instanceof ConnectionException
                    || (method_exists($e, 'getCode') && in_array($e->getCode(), [502, 503, 504], true));
            }, throw: false);
    }

    /** One line from an RFC 9457 problem body, including field errors. */
    private static function problemText(Response $response): string
    {
        $problem = $response->json();
        if (! is_array($problem)) {
            return 'AssetOps rejected the request.';
        }
        $text = (string) ($problem['detail'] ?? $problem['title'] ?? 'AssetOps rejected the request.');
        if (is_array($problem['errors'] ?? null) && $problem['errors'] !== []) {
            $text .= ' ('.collect($problem['errors'])->map(fn ($v, $k) => "{$k}: {$v}")->implode('; ').')';
        }

        return $text;
    }
}
