package com.safemedi.app.sefemedi.domain.family.repository

import com.safemedi.app.sefemedi.domain.family.entity.Family
import com.safemedi.app.sefemedi.domain.family.service.FamilyMedicalAccessService
import com.safemedi.app.sefemedi.domain.user.entity.User
import com.safemedi.app.sefemedi.domain.user.entity.UserDevice
import com.safemedi.app.sefemedi.domain.user.repository.UserDeviceRepository
import com.safemedi.app.sefemedi.domain.user.repository.UserRepository
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@SpringBootTest(properties = [
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "spring.datasource.url=jdbc:h2:mem:family-sharing-test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=false;NON_KEYWORDS=USER",
])
@ActiveProfiles("test")
@Transactional
class FamilySharingRepositoryTest @Autowired constructor(
    private val familyRepository: FamilyRepository,
    private val userRepository: UserRepository,
    private val devices: UserDeviceRepository,
    private val familyMedicalAccessService: FamilyMedicalAccessService,
) {
    @Test
    fun `공유를 허용받아도 다른 요청자 소유의 가족 연결 ID는 사용할 수 없다`() {
        val owner = userRepository.save(User(socialId = "medical-owner"))
        val requester = userRepository.save(User(socialId = "medical-requester"))
        val otherViewer = userRepository.save(User(socialId = "medical-other-viewer"))
        val requesterConnection = familyRepository.save(
            Family(user = requester, connectedUser = owner, relation = "부모", isAllowMyInfo = false),
        )
        val otherConnection = familyRepository.save(
            Family(user = otherViewer, connectedUser = owner, relation = "가족"),
        )
        familyRepository.saveAndFlush(Family(user = owner, connectedUser = requester, relation = "자녀"))
        val requesterId = requireNotNull(requester.id)

        val target = familyMedicalAccessService.requireTarget(requesterId, requireNotNull(requesterConnection.id))
        assertEquals(owner.id, target.userId)
        assertEquals("부모", target.relation)

        val exception = assertFailsWith<BusinessException> {
            familyMedicalAccessService.requireTarget(requesterId, requireNotNull(otherConnection.id))
        }
        assertEquals(ErrorCode.FAMILY_ACCESS_DENIED, exception.errorCode)
    }

    @Test
    fun `복약 동기화는 알림 설정과 무관하게 공유받은 가족의 활성 기기와 수신자 기준 연결 ID를 반환한다`() {
        val owner = userRepository.save(User(socialId = "owner"))
        val viewer = userRepository.save(User(socialId = "viewer"))
        val ownerId = requireNotNull(owner.id)
        val link = familyRepository.save(
            Family(user = viewer, connectedUser = owner, relation = "가족", isReceiveAlert = false)
        )
        val active = devices.save(UserDevice(user = viewer, deviceToken = "active", deviceType = "IOS"))
        devices.save(UserDevice(user = viewer, deviceToken = "old", deviceType = "IOS", isActive = false))
        assertEquals(0, familyRepository.findMedicationSyncTargets(ownerId).size)

        val permission = familyRepository.save(Family(user = owner, connectedUser = viewer, relation = "가족"))
        val target = familyRepository.findMedicationSyncTargets(ownerId).single()
        assertEquals(link.id, target.familyId)
        assertEquals(viewer.id, target.recipient.id)
        assertEquals(active.id, target.deviceId)
        val familyId = requireNotNull(link.id)
        val viewerId = requireNotNull(viewer.id)
        val deviceId = target.deviceId
        assertEquals("active", familyRepository.findMedicationSyncToken(familyId, viewerId, deviceId))

        active.deactivate()
        assertNull(familyRepository.findMedicationSyncToken(familyId, viewerId, deviceId))
        active.register(owner, "IOS")
        assertNull(familyRepository.findMedicationSyncToken(familyId, viewerId, deviceId))
        active.register(viewer, "IOS")

        permission.isAllowMyInfo = false
        assertNull(familyRepository.findMedicationSyncToken(familyId, viewerId, deviceId))
        assertEquals(0, familyRepository.findMedicationSyncTargets(ownerId).size)
    }

    @Test
    fun `공개 설정은 정보를 소유한 사용자의 방향으로 조회한다`() {
        val requester = userRepository.save(User(socialId = "sharing-requester"))
        val target = userRepository.save(User(socialId = "sharing-target"))
        val requesterId = requireNotNull(requester.id)
        val targetId = requireNotNull(target.id)
        familyRepository.saveAllAndFlush(
            listOf(
                Family(user = requester, connectedUser = target, relation = "가족", isAllowMyInfo = true),
                Family(user = target, connectedUser = requester, relation = "가족", isAllowMyInfo = false),
            ),
        )

        val reverse = familyRepository.findByUser_IdAndConnectedUser_Id(targetId, requesterId)
        assertNotNull(reverse)
        assertEquals(targetId, reverse.user.id)
        assertEquals(false, reverse.isAllowMyInfo)
        assertEquals(true, familyRepository.findByUser_IdAndConnectedUser_Id(requesterId, targetId)?.isAllowMyInfo)
    }

    @Test
    fun `정방향 연결만 있으면 역방향 연결은 조회되지 않는다`() {
        val requester = userRepository.save(User(socialId = "one-way-requester"))
        val target = userRepository.save(User(socialId = "one-way-target"))
        familyRepository.saveAndFlush(Family(user = requester, connectedUser = target, relation = "가족"))

        assertNull(
            familyRepository.findByUser_IdAndConnectedUser_Id(requireNotNull(target.id), requireNotNull(requester.id)),
        )
    }

    @Test
    fun `목록 조회에서는 상대 가족이 요청자에게 공유를 허용한 경우만 반환한다`() {
        val requester = userRepository.save(User(socialId = "list-requester"))
        val sharing = userRepository.save(User(socialId = "list-sharing"))
        val private = userRepository.save(User(socialId = "list-private"))
        val requesterId = requireNotNull(requester.id)
        val sharingId = requireNotNull(sharing.id)
        val privateId = requireNotNull(private.id)
        familyRepository.saveAllAndFlush(
            listOf(
                Family(user = sharing, connectedUser = requester, relation = "가족", isAllowMyInfo = true),
                Family(user = private, connectedUser = requester, relation = "가족", isAllowMyInfo = false),
            ),
        )

        assertEquals(
            listOf(sharingId),
            familyRepository.findUserIdsSharingInfoWith(listOf(sharingId, privateId), requesterId),
        )
    }
}
