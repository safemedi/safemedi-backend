package com.safemedi.app.sefemedi.domain.user.controller

import com.safemedi.app.sefemedi.domain.user.dto.TutorialRequest
import com.safemedi.app.sefemedi.domain.user.dto.TutorialResponse
import com.safemedi.app.sefemedi.domain.user.dto.UserNotificationSettingsResponse
import com.safemedi.app.sefemedi.domain.user.dto.UserProfileResponse
import com.safemedi.app.sefemedi.domain.user.dto.UserWithdrawalResponse
import com.safemedi.app.sefemedi.domain.user.service.UserService
import com.safemedi.app.sefemedi.domain.user.service.UserWithdrawalService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.springframework.security.core.Authentication

class UserControllerTest {

    private val userService = mock(UserService::class.java)
    private val userWithdrawalService = mock(UserWithdrawalService::class.java)
    private val userController = UserController(userService, userWithdrawalService)

    @Test
    fun `completeTutorial passes authenticated user ID to service`() {
        val authentication = mock(Authentication::class.java)
        val request = TutorialRequest(
            birthDate = "1985-03-15",
            gender = "MALE",
        )
        val response = TutorialResponse(
            isTutorialCompleted = true,
        )

        given(authentication.principal).willReturn(1L)
        given(authentication.isAuthenticated).willReturn(true)
        given(userService.completeTutorial(1L, request)).willReturn(response)

        val result = userController.completeTutorial(authentication, request)

        assertEquals(response, result)
        verify(userService).completeTutorial(1L, request)
    }

    @Test
    fun `getMyProfile passes authenticated user ID to service`() {
        val authentication = mock(Authentication::class.java)
        val response = UserProfileResponse(
            nickname = "홍길동",
            inviteCode = "A8F9K2",
            birthDate = "1985-03-15",
            gender = null,
            height = 180,
            weight = 75,
            bloodType = null,
            rhType = null,
            isTutorialCompleted = true,
            diseases = emptyList(),
            allergies = emptyList(),
            families = emptyList(),
            settings = UserNotificationSettingsResponse(
                isMyReminderOn = true,
                isFamilyReminderOn = true,
                isMissedAlertOn = true,
            ),
        )

        given(authentication.principal).willReturn(1L)
        given(authentication.isAuthenticated).willReturn(true)
        given(userService.getMyProfile(1L)).willReturn(response)

        val result = userController.getMyProfile(authentication)

        assertEquals(response, result)
        verify(userService).getMyProfile(1L)
    }

    @Test
    fun `getNotificationSettings passes authenticated user ID to service`() {
        val authentication = mock(Authentication::class.java)
        val response = UserNotificationSettingsResponse(
            isMyReminderOn = true,
            isFamilyReminderOn = false,
            isMissedAlertOn = true,
        )

        given(authentication.principal).willReturn(1L)
        given(authentication.isAuthenticated).willReturn(true)
        given(userService.getNotificationSettings(1L)).willReturn(response)

        val result = userController.getNotificationSettings(authentication)

        assertEquals(response, result)
        verify(userService).getNotificationSettings(1L)
    }

    @Test
    fun `withdrawMyAccount passes authenticated user ID to withdrawal service`() {
        val authentication = mock(Authentication::class.java)
        val response = UserWithdrawalResponse()

        given(authentication.principal).willReturn(1L)
        given(authentication.isAuthenticated).willReturn(true)
        given(userWithdrawalService.withdrawMyAccount(1L)).willReturn(response)

        val result = userController.withdrawMyAccount(authentication)

        assertEquals(response, result)
        verify(userWithdrawalService).withdrawMyAccount(1L)
    }
}
