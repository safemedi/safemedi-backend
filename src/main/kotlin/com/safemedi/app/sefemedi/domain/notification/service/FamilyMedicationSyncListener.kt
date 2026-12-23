package com.safemedi.app.sefemedi.domain.notification.service

import com.safemedi.app.sefemedi.domain.family.repository.FamilyRepository
import com.safemedi.app.sefemedi.domain.medication.service.MedicationStatusChangedEvent
import com.safemedi.app.sefemedi.domain.notification.entity.NotificationOutbox
import com.safemedi.app.sefemedi.domain.notification.repository.NotificationOutboxRepository
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.ApplicationEventPublisher
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

@Component
@ConditionalOnProperty(prefix = "firebase", name = ["enabled"], havingValue = "true")
class FamilyMedicationSyncListener(
    private val familyRepository: FamilyRepository,
    private val outboxRepository: NotificationOutboxRepository,
    private val publisher: ApplicationEventPublisher,
    private val worker: NotificationOutboxWorkerService,
    private val clock: Clock,
) {
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    fun onChanged(event: MedicationStatusChangedEvent) {
        val targets = familyRepository.findMedicationSyncTargets(event.userId)
        if (targets.isEmpty()) return

        val eventId = UUID.randomUUID()
        val scheduledAt = LocalDateTime.ofInstant(clock.instant(), SERVICE_ZONE_ID).withNano(0)
        val jobs = outboxRepository.saveAll(targets.map { target ->
            NotificationOutbox(
                user = target.recipient,
                eventKey = "FAMILY_MEDICATION_CHANGED:$eventId:${target.familyId}:${target.deviceId}",
                scheduledAt = scheduledAt,
                syncFamilyId = target.familyId,
                syncDeviceId = target.deviceId,
            )
        })
        publisher.publishEvent(FamilyMedicationSyncQueuedEvent(jobs.map { requireNotNull(it.id) }))
    }

    @Async
    @TransactionalEventListener
    fun onQueued(event: FamilyMedicationSyncQueuedEvent) {
        worker.processOutboxes(event.outboxIds)
    }

    private companion object {
        val SERVICE_ZONE_ID: ZoneId = ZoneId.of("Asia/Seoul")
    }
}

data class FamilyMedicationSyncQueuedEvent(val outboxIds: List<Long>)
