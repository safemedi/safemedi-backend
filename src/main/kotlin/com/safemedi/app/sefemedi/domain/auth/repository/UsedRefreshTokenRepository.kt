package com.safemedi.app.sefemedi.domain.auth.repository

import com.safemedi.app.sefemedi.domain.auth.entity.UsedRefreshToken
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface UsedRefreshTokenRepository : JpaRepository<UsedRefreshToken, String> {
    @Query("select t from UsedRefreshToken t where t.tokenHash = :hash")
    fun findUsed(@Param("hash") hash: String): UsedRefreshToken?

    @Modifying
    @Query("delete from UsedRefreshToken t where t.expiresAt <= :now")
    fun deleteExpired(@Param("now") now: Instant): Int
}
