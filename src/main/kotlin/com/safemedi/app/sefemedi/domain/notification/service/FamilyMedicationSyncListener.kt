package com.safemedi.app.sefemedi.domain.notification.service

import com.safemedi.app.sefemedi.domain.family.repository.FamilyRepository
import com.safemedi.app.sefemedi.domain.medication.service.MedicationStatusChangedEvent
import com.safemedi.app.sefemedi.domain.notification.fcm.FirebaseNotificationPushSender
import com.safemedi.app.sefemedi.domain.notification.fcm.NotificationPushStatus
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener

@Component
@ConditionalOnProperty(prefix = "firebase", name = ["enabled"], havingValue = "true")
class FamilyMedicationSyncListener(
    private val familyRepository: FamilyRepository,
    private val sender: FirebaseNotificationPushSender,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Async
    @TransactionalEventListener
    fun onChanged(event: MedicationStatusChangedEvent) {
        familyRepository.findMedicationSyncTargets(event.userId).forEach { target ->
            val data = mapOf("type" to "FAMILY_MEDICATION_CHANGED", "familyId" to target.familyId.toString())
            try {
                val result = sender.sendData(target.token, data)
                if (result.status != NotificationPushStatus.SUCCESS) {
                    log.warn("가족 복약 동기화 전송 실패: {}", result.status)
                }
            } catch (exception: Exception) {
                log.warn("가족 복약 동기화 전송 오류: {}", exception.javaClass.simpleName)
            }
        }
    }
}
