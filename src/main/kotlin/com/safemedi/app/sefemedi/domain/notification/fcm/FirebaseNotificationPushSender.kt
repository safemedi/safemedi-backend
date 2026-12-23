package com.safemedi.app.sefemedi.domain.notification.fcm

import com.google.firebase.ErrorCode
import com.google.firebase.messaging.ApnsConfig
import com.google.firebase.messaging.Aps
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingException
import com.google.firebase.messaging.Message
import com.google.firebase.messaging.MessagingErrorCode
import com.google.firebase.messaging.Notification
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

@Component
@ConditionalOnProperty(prefix = "firebase", name = ["enabled"], havingValue = "true")
class FirebaseNotificationPushSender(
    private val firebaseMessaging: FirebaseMessaging,
) : NotificationPushSender {

    override fun send(
        request: NotificationPushRequest,
    ): NotificationPushResult {
        if (request.dataOnly) return sendData(request.token, request.data)
        val message = Message.builder()
            .setToken(request.token)
            .setNotification(
                Notification.builder()
                    .setTitle(request.title)
                    .setBody(request.body)
                    .build()
            )
            .putAllData(request.data)
            .build()

        return deliver(message)
    }

    private fun sendData(token: String, data: Map<String, String>): NotificationPushResult {
        val message = Message.builder()
            .setToken(token)
            .putAllData(data)
            .setApnsConfig(
                ApnsConfig.builder()
                    .putHeader("apns-push-type", "background")
                    .putHeader("apns-priority", "5")
                    .setAps(Aps.builder().setContentAvailable(true).build())
                    .build()
            )
            .build()
        return deliver(message)
    }

    private fun deliver(message: Message): NotificationPushResult {
        return try {
            firebaseMessaging.send(message)
            NotificationPushResult(NotificationPushStatus.SUCCESS)
        } catch (exception: FirebaseMessagingException) {
            val errorCode = exception.messagingErrorCode?.name ?: exception.errorCode?.name
            NotificationPushResult(
                status = classify(exception),
                errorCode = errorCode,
            )
        }
    }

    private fun classify(
        exception: FirebaseMessagingException,
    ): NotificationPushStatus {
        return when (exception.messagingErrorCode) {
            MessagingErrorCode.UNREGISTERED -> NotificationPushStatus.INVALID_TOKEN
            MessagingErrorCode.UNAVAILABLE,
            MessagingErrorCode.INTERNAL,
            MessagingErrorCode.QUOTA_EXCEEDED -> NotificationPushStatus.TEMPORARY_FAILURE
            null -> when (exception.errorCode) {
                ErrorCode.DEADLINE_EXCEEDED,
                ErrorCode.UNAVAILABLE,
                ErrorCode.INTERNAL,
                ErrorCode.RESOURCE_EXHAUSTED -> NotificationPushStatus.TEMPORARY_FAILURE
                else -> NotificationPushStatus.PERMANENT_FAILURE
            }
            else -> NotificationPushStatus.PERMANENT_FAILURE
        }
    }
}
