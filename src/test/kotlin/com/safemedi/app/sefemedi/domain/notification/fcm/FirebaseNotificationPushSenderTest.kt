package com.safemedi.app.sefemedi.domain.notification.fcm

import com.google.firebase.ErrorCode
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingException
import com.google.firebase.messaging.Message
import com.google.firebase.messaging.MessagingErrorCode
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.ArgumentMatchers.any
import org.mockito.BDDMockito.given
import org.mockito.Mockito.mock
import kotlin.test.assertEquals

class FirebaseNotificationPushSenderTest {
    private val messaging = mock(FirebaseMessaging::class.java)
    private val sender = FirebaseNotificationPushSender(messaging)
    private val request = NotificationPushRequest(
        token = "test-token",
        title = "",
        body = "",
        data = mapOf("type" to "FAMILY_MEDICATION_CHANGED", "familyId" to "12"),
        dataOnly = true,
    )

    @ParameterizedTest
    @EnumSource(ErrorCode::class, names = ["DEADLINE_EXCEEDED", "UNAVAILABLE", "INTERNAL", "RESOURCE_EXHAUSTED"])
    fun `FCM 상세 코드가 없어도 일시적인 공통 오류는 재시도 대상으로 분류한다`(errorCode: ErrorCode) {
        givenSendFailure(errorCode)

        assertEquals(NotificationPushResult(NotificationPushStatus.TEMPORARY_FAILURE, errorCode.name), sender.send(request))
    }

    @Test
    fun `FCM 상세 코드가 있으면 공통 오류 코드보다 우선한다`() {
        givenSendFailure(ErrorCode.UNAVAILABLE, MessagingErrorCode.UNREGISTERED)

        assertEquals(NotificationPushResult(NotificationPushStatus.INVALID_TOKEN, "UNREGISTERED"), sender.send(request))
    }

    @Test
    fun `권한 거부는 영구 실패로 분류한다`() {
        givenSendFailure(ErrorCode.PERMISSION_DENIED)

        assertEquals(NotificationPushResult(NotificationPushStatus.PERMANENT_FAILURE, "PERMISSION_DENIED"), sender.send(request))
    }

    private fun givenSendFailure(errorCode: ErrorCode, messagingErrorCode: MessagingErrorCode? = null) {
        val exception = mock(FirebaseMessagingException::class.java)
        given(exception.errorCode).willReturn(errorCode)
        given(exception.messagingErrorCode).willReturn(messagingErrorCode)
        given(messaging.send(any(Message::class.java))).willAnswer { throw exception }
    }
}
