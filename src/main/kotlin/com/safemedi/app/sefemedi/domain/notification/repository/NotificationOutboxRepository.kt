package com.safemedi.app.sefemedi.domain.notification.repository

import com.safemedi.app.sefemedi.domain.notification.entity.NotificationOutbox
import com.safemedi.app.sefemedi.domain.notification.entity.NotificationOutboxStatus
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

interface NotificationOutboxRepository : JpaRepository<NotificationOutbox, Long> {

    @Query(
        """
        select o.id
        from NotificationOutbox o
        where (o.status = :pendingStatus and o.scheduledAt <= :now)
           or (o.status in :retryableStatuses and o.nextRetryAt <= :now)
        order by o.scheduledAt asc, o.id asc
        """
    )
    @Transactional(readOnly = true)
    fun findDueOutboxIds(
        @Param("pendingStatus") pendingStatus: NotificationOutboxStatus,
        @Param("retryableStatuses") retryableStatuses: Collection<NotificationOutboxStatus>,
        @Param("now") now: LocalDateTime,
        pageable: Pageable,
    ): List<Long>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from NotificationOutbox o where o.id = :id")
    fun findForUpdate(@Param("id") id: Long): NotificationOutbox?

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        """
        delete from NotificationOutbox o
        where o.user.id = :userId
        """
    )
    fun deleteAllByUserId(
        @Param("userId") userId: Long,
    ): Int
}
