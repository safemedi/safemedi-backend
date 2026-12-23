package com.safemedi.app.sefemedi.domain.notification.service

import com.safemedi.app.sefemedi.domain.family.repository.FamilyRepository
import com.safemedi.app.sefemedi.domain.family.repository.FamilySyncTarget
import com.safemedi.app.sefemedi.domain.medication.service.MedicationStatusChangedEvent
import com.safemedi.app.sefemedi.domain.notification.fcm.FirebaseNotificationPushSender
import com.safemedi.app.sefemedi.domain.notification.fcm.NotificationPushResult
import com.safemedi.app.sefemedi.domain.notification.fcm.NotificationPushStatus
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify

class FamilyMedicationSyncListenerTest {
    @Test
    fun `한 기기 전송이 실패해도 다음 기기에 수신자 기준 가족 ID와 이벤트 종류만 전송한다`() {
        val repository = mock(FamilyRepository::class.java)
        val sender = mock(FirebaseNotificationPushSender::class.java)
        val first = target(12L, "first")
        val second = target(34L, "second")
        given(repository.findMedicationSyncTargets(1L)).willReturn(listOf(first, second))
        val data = mapOf("type" to "FAMILY_MEDICATION_CHANGED", "familyId" to "34")
        given(sender.sendData("first", data + ("familyId" to "12"))).willThrow(IllegalStateException())
        given(sender.sendData("second", data)).willReturn(NotificationPushResult(NotificationPushStatus.SUCCESS))

        FamilyMedicationSyncListener(repository, sender).onChanged(MedicationStatusChangedEvent(1L))

        verify(sender).sendData("first", data + ("familyId" to "12"))
        verify(sender).sendData("second", data)
    }

    private fun target(id: Long, deviceToken: String) = object : FamilySyncTarget {
        override val familyId = id
        override val token = deviceToken
    }
}
