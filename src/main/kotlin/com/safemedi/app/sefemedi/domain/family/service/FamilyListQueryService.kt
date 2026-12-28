package com.safemedi.app.sefemedi.domain.family.service

import com.safemedi.app.sefemedi.domain.family.dto.FamilyListItemResponse
import com.safemedi.app.sefemedi.domain.family.dto.FamilyListResponse
import com.safemedi.app.sefemedi.domain.family.repository.FamilyRepository
import com.safemedi.app.sefemedi.domain.user.repository.UserRepository
import com.safemedi.app.sefemedi.domain.user.repository.UserHealthProfileRepository
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class FamilyListQueryService(
    private val userRepository: UserRepository,
    private val familyRepository: FamilyRepository,
    private val userHealthProfileRepository: UserHealthProfileRepository,
) {

    @Transactional(readOnly = true)
    fun getFamilies(authenticatedUserId: Long): FamilyListResponse {
        val currentUser = userRepository.findActiveById(authenticatedUserId)
            ?: throw BusinessException(ErrorCode.INVALID_ACCESS_TOKEN)
        val currentUserId = currentUser.id
            ?: throw BusinessException(ErrorCode.INTERNAL_SERVER_ERROR)
        val connectedFamilies = familyRepository.findAllByUser_IdOrderByCreatedAtAsc(currentUserId)
        val connectedUserIds = connectedFamilies.mapNotNull { it.connectedUser.id }.distinct()
        val sharingUserIds = if (connectedUserIds.isEmpty()) {
            emptySet()
        } else {
            familyRepository.findUserIdsSharingInfoWith(connectedUserIds, currentUserId).toSet()
        }
        val pregnancyByUserId = userHealthProfileRepository.findAllById(
            sharingUserIds.toList() + currentUserId
        ).associate { it.userId to it.isPregnant }
        val familyItems = connectedFamilies
            .map { family ->
                FamilyListItemResponse(
                    familyId = family.id
                        ?: throw BusinessException(ErrorCode.INTERNAL_SERVER_ERROR),
                    name = family.connectedUser.nickname,
                    relation = family.relation,
                    isPregnant = if (family.connectedUser.id in sharingUserIds) {
                        pregnancyByUserId[family.connectedUser.id] ?: false
                    } else {
                        false
                    },
                )
            }

        val families = buildList(familyItems.size + 1) {
            add(
                FamilyListItemResponse(
                    familyId = null,
                    name = currentUser.nickname,
                    relation = SELF_RELATION,
                    isPregnant = pregnancyByUserId[currentUserId] ?: false,
                )
            )
            addAll(familyItems)
        }

        return FamilyListResponse(families = families)
    }

    private companion object {
        const val SELF_RELATION = "본인"
    }
}
