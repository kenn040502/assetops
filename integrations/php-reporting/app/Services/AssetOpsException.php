<?php

namespace App\Services;

use RuntimeException;

/**
 * A failed call to the AssetOps API, classified so the page can say what to do about it.
 * Messages never contain the token.
 */
class AssetOpsException extends RuntimeException
{
    public const NOT_CONFIGURED = 'not_configured';

    public const UNAUTHORIZED = 'unauthorized';

    public const FORBIDDEN = 'forbidden';

    public const INVALID_REQUEST = 'invalid_request';

    public const UNAVAILABLE = 'unavailable';

    public const BAD_RESPONSE = 'bad_response';

    public function __construct(public readonly string $kind, string $message, public readonly ?int $upstreamStatus = null)
    {
        parent::__construct($message);
    }

    /** Status this client answers with: its own configuration problems are 500, upstream trouble 502/503. */
    public function httpStatus(): int
    {
        return match ($this->kind) {
            self::INVALID_REQUEST => 422,
            self::UNAVAILABLE => 503,
            self::NOT_CONFIGURED => 500,
            default => 502,
        };
    }
}
