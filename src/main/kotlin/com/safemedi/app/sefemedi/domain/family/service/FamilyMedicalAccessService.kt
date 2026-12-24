package com.safemedi.app.sefemedi.domain.family.service

import com.safemedi.app.sefemedi.domain.family.repository.FamilyRepository
import com.safemedi.app.sefemedi.domain.user.entity.User
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class FamilyMedicalAccessService(
    private val familyRepository: FamilyRepository,
) {
    @Transactional(readOnly = true)
    fun requireTarget(
        requesterId: Long,
        familyId: Long,
        missingConnectionError: ErrorCode = ErrorCode.FAMILY_ACCESS_DENIED,
        sharingDeniedError: ErrorCode = ErrorCode.FAMILY_ACCESS_DENIED,
    ): FamilyMedicalTarget {
        val connection = familyRepository.findByIdAndUser_Id(id = familyId, userId = requesterId)
            ?: throw BusinessException(missingConnectionError)
        val targetUser = connection.connectedUser
        val targetUserId = targetUser.id ?: throw BusinessException(ErrorCode.INTERNAL_SERVER_ERROR)

        val sharingConnection = familyRepository.findByUser_IdAndConnectedUser_Id(
            userId = targetUserId,
            connectedUserId = requesterId,
        )
        if (sharingConnection?.isAllowMyInfo != true) {
            throw BusinessException(sharingDeniedError)
        }

        return FamilyMedicalTarget(user = targetUser, userId = targetUserId, relation = connection.relation)
    }

    data class FamilyMedicalTarget(
        val user: User,
        val userId: Long,
        val relation: String,
    )
}
