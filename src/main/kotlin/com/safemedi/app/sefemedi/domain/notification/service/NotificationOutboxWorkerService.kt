package com.safemedi.app.sefemedi.domain.notification.service

import com.safemedi.app.sefemedi.domain.family.repository.FamilyRepository
import com.safemedi.app.sefemedi.domain.notification.entity.NotificationLog
import com.safemedi.app.sefemedi.domain.notification.entity.NotificationOutbox
import com.safemedi.app.sefemedi.domain.notification.entity.NotificationOutboxStatus
import com.safemedi.app.sefemedi.domain.notification.entity.NotificationType
import com.safemedi.app.sefemedi.domain.notification.fcm.NotificationPushRequest
import com.safemedi.app.sefemedi.domain.notification.fcm.NotificationPushResult
import com.safemedi.app.sefemedi.domain.notification.fcm.NotificationPushSender
import com.safemedi.app.sefemedi.domain.notification.fcm.NotificationPushStatus
import com.safemedi.app.sefemedi.domain.notification.repository.NotificationOutboxRepository
import com.safemedi.app.sefemedi.domain.user.entity.UserDevice
import com.safemedi.app.sefemedi.domain.user.repository.UserDeviceRepository
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId

@Service
@ConditionalOnProperty(prefix = "firebase", name = ["enabled"], havingValue = "true")
class NotificationOutboxWorkerService(
    private val notificationOutboxRepository: NotificationOutboxRepository,
    private val userDeviceRepository: UserDeviceRepository,
    private val familyRepository: FamilyRepository,
    private val notificationPushSender: NotificationPushSender,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    fun processDueOutboxes(batchSize: Int): Int =
        processOutboxes(
            notificationOutboxRepository.findDueOutboxIds(
                pendingStatus = NotificationOutboxStatus.PENDING,
                retryableStatuses = listOf(NotificationOutboxStatus.FAILED, NotificationOutboxStatus.PROCESSING),
                now = now(),
                pageable = PageRequest.of(0, batchSize),
            )
        )

    fun processOutboxes(ids: List<Long>): Int = ids.count { processOutbox(it) }

    private fun processOutbox(id: Long): Boolean {
        val target = transactionTemplate.execute {
            val outbox = notificationOutboxRepository.findForUpdate(id) ?: return@execute null
            val now = now()
            if (!outbox.isDue(now)) return@execute null
            val leaseUntil = now.withNano(0).plusMinutes(PROCESSING_LEASE_MINUTES)
            val target = createTarget(outbox, leaseUntil)
            if (target == null) outbox.markDead() else outbox.markProcessing(leaseUntil)
            target
        } ?: return false

        val request = transactionTemplate.execute {
            val outbox = findClaim(target) ?: return@execute null
            if (now() >= target.leaseUntil) return@execute null
            val request = currentRequest(target)
            if (request == null) outbox.markDead()
            request
        } ?: return true

        val result = try {
            notificationPushSender.send(request)
        } catch (exception: Exception) {
            NotificationPushResult(NotificationPushStatus.TEMPORARY_FAILURE, exception.javaClass.simpleName)
        }
        complete(target, request.token, result)
        return true
    }

    private fun createTarget(outbox: NotificationOutbox, leaseUntil: LocalDateTime): OutboxSendTarget? {
        val id = requireNotNull(outbox.id)
        val userId = requireNotNull(outbox.user.id)
        val familyId = outbox.syncFamilyId
        if (familyId != null) {
            val deviceId = outbox.syncDeviceId ?: return null
            return OutboxSendTarget(id, userId, deviceId, leaseUntil, familyId = familyId)
        }

        val notification = outbox.notificationLog ?: return null
        if (notification.type == NotificationType.MEDICATION_COMPLETED) return null
        val device = userDeviceRepository.findFirstByUser_IdAndIsActiveTrueOrderByCreatedAtDesc(userId) ?: return null
        val deviceId = device.id ?: return null
        val isReminder = notification.type == NotificationType.MEDICATION_REMINDER
        val request = NotificationPushRequest(
            token = device.deviceToken,
            title = if (isReminder) "복약 알림" else notification.title,
            body = if (isReminder) "약을 복용할 시간이에요." else notification.message,
            data = createData(notification),
        )
        return OutboxSendTarget(
            id, userId, deviceId, leaseUntil,
            request = request,
            type = notification.type,
            familyId = notification.targetId,
        )
    }

    private fun currentRequest(target: OutboxSendTarget): NotificationPushRequest? {
        val request = target.request
        if (request == null) {
            val familyId = requireNotNull(target.familyId)
            val token = familyRepository.findMedicationSyncToken(familyId, target.userId, target.deviceId) ?: return null
            return NotificationPushRequest(
                token = token,
                title = "",
                body = "",
                data = mapOf("type" to "FAMILY_MEDICATION_CHANGED", "familyId" to familyId.toString()),
                dataOnly = true,
            )
        }
        val device = userDeviceRepository.findById(target.deviceId).orElse(null) ?: return null
        return request.takeIf {
            device.isActive && device.user.id == target.userId && device.deviceToken == request.token &&
                isDeliveryAllowed(target, device)
        }
    }

    private fun isDeliveryAllowed(target: OutboxSendTarget, device: UserDevice): Boolean {
        if (target.type == NotificationType.WEEKLY_MEDICATION_SUMMARY) return device.isMyReminderOn
        if (target.type != NotificationType.FAMILY_MEDICATION_MISSED) return true
        if (!device.isFamilyReminderOn || !device.isMissedAlertOn) return false
        val familyId = target.familyId ?: return false
        val family = familyRepository.findByIdAndUser_Id(familyId, target.userId) ?: return false
        if (!family.isReceiveAlert) return false
        val memberId = family.connectedUser.id ?: return false
        return familyRepository.findByUser_IdAndConnectedUser_Id(memberId, target.userId)?.isAllowMyInfo == true
    }

    private fun complete(target: OutboxSendTarget, token: String, result: NotificationPushResult) {
        transactionTemplate.executeWithoutResult {
            val outbox = findClaim(target) ?: return@executeWithoutResult
            if (result.status != NotificationPushStatus.SUCCESS) {
                log.warn("FCM 발송 실패. outboxId={}, status={}, errorCode={}", target.outboxId, result.status, result.errorCode)
            }
            when (result.status) {
                NotificationPushStatus.SUCCESS -> outbox.markSent()
                NotificationPushStatus.INVALID_TOKEN -> {
                    val device = userDeviceRepository.findByDeviceToken(token)
                    if (device?.id == target.deviceId && device.user.id == target.userId) device.deactivate()
                    outbox.markDead()
                }
                NotificationPushStatus.TEMPORARY_FAILURE -> scheduleRetryOrDead(outbox)
                NotificationPushStatus.PERMANENT_FAILURE -> outbox.markDead()
            }
        }
    }

    private fun findClaim(target: OutboxSendTarget): NotificationOutbox? =
        notificationOutboxRepository.findForUpdate(target.outboxId)?.takeIf {
            it.status == NotificationOutboxStatus.PROCESSING && it.nextRetryAt == target.leaseUntil
        }

    private fun createData(notification: NotificationLog): Map<String, String> {
        val data = mutableMapOf(
            "notificationId" to requireNotNull(notification.id).toString(),
            "type" to notification.type.name,
        )
        notification.targetType?.let { data["targetType"] = it.name }
        notification.targetId?.let { data["targetId"] = it.toString() }
        return data
    }

    private fun scheduleRetryOrDead(outbox: NotificationOutbox) {
        val delay = RETRY_DELAYS_MINUTES.getOrNull(outbox.retryCount)
        if (delay == null) outbox.markDead() else outbox.markRetryScheduled(now().plusMinutes(delay))
    }

    private fun now(): LocalDateTime = LocalDateTime.ofInstant(clock.instant(), SERVICE_ZONE_ID)

    private companion object {
        val log = LoggerFactory.getLogger(NotificationOutboxWorkerService::class.java)
        val SERVICE_ZONE_ID: ZoneId = ZoneId.of("Asia/Seoul")
        const val PROCESSING_LEASE_MINUTES = 10L
        val RETRY_DELAYS_MINUTES = listOf(1L, 5L, 30L)
    }

    private data class OutboxSendTarget(
        val outboxId: Long,
        val userId: Long,
        val deviceId: Long,
        val leaseUntil: LocalDateTime,
        val request: NotificationPushRequest? = null,
        val type: NotificationType? = null,
        val familyId: Long? = null,
    )
}
