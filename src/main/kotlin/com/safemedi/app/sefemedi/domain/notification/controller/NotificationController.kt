package com.safemedi.app.sefemedi.domain.notification.controller

import com.safemedi.app.sefemedi.domain.notification.dto.NotificationListResponse
import com.safemedi.app.sefemedi.domain.notification.dto.NotificationReadAllResponse
import com.safemedi.app.sefemedi.domain.notification.dto.NotificationReadResponse
import com.safemedi.app.sefemedi.domain.notification.dto.NotificationUnreadCountResponse
import com.safemedi.app.sefemedi.domain.notification.service.NotificationQueryService
import com.safemedi.app.sefemedi.domain.notification.service.NotificationReadService
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/notifications")
class NotificationController(
    private val notificationQueryService: NotificationQueryService,
    private val notificationReadService: NotificationReadService,
) {

    @GetMapping
    fun findNotifications(
        @AuthenticationPrincipal authenticatedUserId: Long?,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): NotificationListResponse {
        return notificationQueryService.findNotifications(
            authenticatedUserId = authenticatedUserId ?: throw BusinessException(ErrorCode.INVALID_TOKEN),
            page = page,
            size = size,
        )
    }

    @GetMapping("/unread-count")
    fun countUnreadNotifications(
        @AuthenticationPrincipal authenticatedUserId: Long?,
    ): NotificationUnreadCountResponse {
        return notificationQueryService.countUnreadNotifications(
            authenticatedUserId = authenticatedUserId ?: throw BusinessException(ErrorCode.INVALID_TOKEN),
        )
    }

    @PatchMapping("/{notificationId}/read")
    fun markNotificationAsRead(
        @AuthenticationPrincipal authenticatedUserId: Long?,
        @PathVariable notificationId: Long,
    ): NotificationReadResponse {
        return notificationReadService.markAsRead(
            authenticatedUserId = authenticatedUserId ?: throw BusinessException(ErrorCode.INVALID_TOKEN),
            notificationId = notificationId,
        )
    }

    @PatchMapping("/read-all")
    fun markAllNotificationsAsRead(
        @AuthenticationPrincipal authenticatedUserId: Long?,
    ): NotificationReadAllResponse {
        return notificationReadService.markAllAsRead(
            authenticatedUserId = authenticatedUserId ?: throw BusinessException(ErrorCode.INVALID_TOKEN),
        )
    }
}
