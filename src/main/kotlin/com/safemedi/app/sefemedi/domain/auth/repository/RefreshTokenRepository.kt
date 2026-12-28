package com.safemedi.app.sefemedi.domain.auth.repository

import com.safemedi.app.sefemedi.domain.auth.entity.RefreshToken
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface RefreshTokenRepository : JpaRepository<RefreshToken, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findByUser_Id(
        userId: Long
    ): RefreshToken?

    @Query("select rt.user.id from RefreshToken rt where rt.accessTokenId = :accessTokenId and rt.revoked = false")
    fun findActiveUserIdByAccessTokenId(@Param("accessTokenId") accessTokenId: String): Long?

    @Query("select rt.user.id from RefreshToken rt where rt.tokenHash = :tokenHash")
    fun findUserIdByTokenHash(@Param("tokenHash") tokenHash: String): Long?

    @Query("select rt.user.id from RefreshToken rt where rt.sessionId = :sessionId")
    fun findUserIdBySessionId(@Param("sessionId") sessionId: String): Long?

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        """
        delete from RefreshToken rt
        where rt.user.id = :userId
        """
    )
    fun deleteByUserId(
        @Param("userId") userId: Long,
    ): Int
}
