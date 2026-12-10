package com.portfolio.assetops.user;

/**
 * Published when a user's role, enabled flag or password changes. The security layer
 * listens and expires that user's active sessions.
 */
public record UserAccessChangedEvent(long userId) {
}
