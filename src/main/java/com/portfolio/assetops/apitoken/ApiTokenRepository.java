package com.portfolio.assetops.apitoken;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ApiTokenRepository extends JpaRepository<ApiToken, Long> {

    /** The owner is fetched with the token so authentication sees the user's current role and status. */
    @Query("select t from ApiToken t join fetch t.user where t.tokenHash = :hash")
    Optional<ApiToken> findByTokenHash(@Param("hash") String hash);

    @Query("select t from ApiToken t join fetch t.user left join fetch t.revokedBy order by t.createdAt desc, t.id desc")
    List<ApiToken> findAllWithOwners();

    @Query("""
            select t from ApiToken t join fetch t.user left join fetch t.revokedBy
            where t.user.id = :userId order by t.createdAt desc, t.id desc""")
    List<ApiToken> findByOwner(@Param("userId") long userId);

    @Query("select count(t) from ApiToken t where t.user.id = :userId and t.revokedAt is null and t.expiresAt > :now")
    long countActive(@Param("userId") long userId, @Param("now") Instant now);

    /**
     * Records use at most once per interval, so a busy client does not write on every request. A bulk
     * update leaves the version alone and therefore never conflicts with a concurrent revocation.
     */
    @Modifying
    @Query("""
            update ApiToken t set t.lastUsedAt = :now
            where t.id = :id and (t.lastUsedAt is null or t.lastUsedAt < :staleBefore)""")
    int touch(@Param("id") long id, @Param("now") Instant now, @Param("staleBefore") Instant staleBefore);
}
