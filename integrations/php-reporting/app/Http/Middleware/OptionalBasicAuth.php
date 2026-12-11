<?php

namespace App\Http\Middleware;

use Closure;
use Illuminate\Http\Request;
use Symfony\Component\HttpFoundation\Response;

/**
 * HTTP basic auth in front of the whole client when REPORTING_BASIC_AUTH_USER and _PASSWORD are set.
 * The reports contain manager-level figures, so anything reachable by other people should set them.
 * Credentials are compared in constant time. Without TLS, basic auth is readable on the wire.
 */
class OptionalBasicAuth
{
    public function handle(Request $request, Closure $next): Response
    {
        $user = (string) config('assetops.basic_auth.user');
        $password = (string) config('assetops.basic_auth.password');
        if ($user === '' && $password === '') {
            return $next($request);
        }

        $givenUser = (string) $request->getUser();
        $givenPassword = (string) $request->getPassword();
        // Evaluate both comparisons so the response time does not reveal which one failed.
        $userOk = hash_equals($user, $givenUser);
        $passwordOk = hash_equals($password, $givenPassword);
        if ($userOk && $passwordOk) {
            return $next($request);
        }

        return response('Authentication required.', 401, [
            'WWW-Authenticate' => 'Basic realm="AssetOps reporting", charset="UTF-8"',
        ]);
    }
}
