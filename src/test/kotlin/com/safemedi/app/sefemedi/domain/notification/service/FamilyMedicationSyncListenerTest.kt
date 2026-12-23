package com.safemedi.app.sefemedi.domain.notification.service

import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.safemedi.app.sefemedi.domain.family.entity.Family
import com.safemedi.app.sefemedi.domain.family.repository.FamilyRepository
import com.safemedi.app.sefemedi.domain.medication.service.MedicationStatusChangedEvent
import com.safemedi.app.sefemedi.domain.notification.fcm.NotificationPushRequest
import com.safemedi.app.sefemedi.domain.notification.fcm.NotificationPushResult
import com.safemedi.app.sefemedi.domain.notification.fcm.NotificationPushSender
import com.safemedi.app.sefemedi.domain.notification.fcm.NotificationPushStatus
import com.safemedi.app.sefemedi.domain.notification.repository.NotificationOutboxRepository
import com.safemedi.app.sefemedi.domain.notification.scheduler.NotificationOutboxScheduler
import com.safemedi.app.sefemedi.domain.user.entity.User
import com.safemedi.app.sefemedi.domain.user.entity.UserDevice
import com.safemedi.app.sefemedi.domain.user.repository.UserDeviceRepository
import com.safemedi.app.sefemedi.domain.user.repository.UserRepository
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.Mockito.timeout
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationEventPublisher
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.support.TransactionTemplate
import kotlin.test.assertEquals
import kotlin.test.assertNull

@SpringBootTest(properties = [
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "spring.datasource.url=jdbc:h2:mem:family-medication-sync;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=false;NON_KEYWORDS=USER",
    "firebase.enabled=true",
])
@ActiveProfiles("test")
class FamilyMedicationSyncListenerTest @Autowired constructor(
    private val publisher: ApplicationEventPublisher,
    private val transactions: TransactionTemplate,
    private val users: UserRepository,
    private val families: FamilyRepository,
    private val devices: UserDeviceRepository,
    private val outboxes: NotificationOutboxRepository,
) {
    @MockitoBean
    private lateinit var firebaseApp: FirebaseApp

    @MockitoBean
    private lateinit var firebaseMessaging: FirebaseMessaging

    @MockitoBean
    private lateinit var sender: NotificationPushSender

    @MockitoBean
    private lateinit var scheduler: NotificationOutboxScheduler

    @Test
    fun `롤백하면 작업이 남지 않고 커밋하면 활성 기기별 작업을 저장한 뒤 처리한다`() {
        val (ownerId, familyId) = requireNotNull(transactions.execute {
            val owner = users.save(User(socialId = "sync-owner"))
            val viewer = users.save(User(socialId = "sync-viewer"))
            families.save(Family(user = owner, connectedUser = viewer, relation = "가족"))
            val link = families.save(Family(user = viewer, connectedUser = owner, relation = "가족", isReceiveAlert = false))
            devices.save(UserDevice(user = viewer, deviceToken = "sync-ios", deviceType = "IOS"))
            devices.save(UserDevice(user = viewer, deviceToken = "sync-android", deviceType = "ANDROID"))
            devices.save(UserDevice(user = viewer, deviceToken = "sync-old", deviceType = "ANDROID", isActive = false))
            requireNotNull(owner.id) to requireNotNull(link.id)
        })
        val requests = listOf("sync-ios", "sync-android").map { token ->
            NotificationPushRequest(
                token = token,
                title = "",
                body = "",
                data = mapOf("type" to "FAMILY_MEDICATION_CHANGED", "familyId" to familyId.toString()),
                dataOnly = true,
            )
        }
        requests.forEach { given(sender.send(it)).willReturn(NotificationPushResult(NotificationPushStatus.SUCCESS)) }

        transactions.executeWithoutResult {
            publisher.publishEvent(MedicationStatusChangedEvent(ownerId))
            it.setRollbackOnly()
        }

        assertEquals(0L, outboxes.count())
        verifyNoInteractions(sender)

        transactions.executeWithoutResult {
            publisher.publishEvent(MedicationStatusChangedEvent(ownerId))
            verifyNoInteractions(sender)
        }

        val jobs = outboxes.findAll().sortedBy { it.id }
        assertEquals(2, jobs.size)
        assertEquals(2, jobs.map { it.syncDeviceId }.distinct().size)
        jobs.forEach {
            assertEquals(familyId, it.syncFamilyId)
            assertNull(it.notificationLog)
        }
        requests.forEach { verify(sender, timeout(5000)).send(it) }
    }
}
