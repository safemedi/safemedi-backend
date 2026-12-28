package com.safemedi.app.sefemedi.domain.auth.repository

import com.safemedi.app.sefemedi.domain.auth.entity.AppleTokenRevocation
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.LocalDateTime

interface AppleTokenRevocationRepository : JpaRepository<AppleTokenRevocation, Long> {
    @Query("select r.userId from AppleTokenRevocation r where r.nextAttemptAt <= :now order by r.nextAttemptAt, r.userId")
    fun findDueIds(now: LocalDateTime, pageable: Pageable): List<Long>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from AppleTokenRevocation r where r.userId = :userId")
    fun findForUpdate(userId: Long): AppleTokenRevocation?
}
