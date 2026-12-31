package com.safemedi.app.sefemedi.domain.auth.client

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.safemedi.app.sefemedi.domain.auth.dto.SocialLoginRequest
import com.safemedi.app.sefemedi.domain.user.entity.SocialProvider
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import java.io.IOException
import java.security.GeneralSecurityException
import java.time.Clock
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

@Component
class GoogleSocialLoginVerifier internal constructor(
    private val verifier: GoogleIdTokenVerifier?,
) : SocialLoginVerifier {
    override val provider = "google"
    override val socialProvider = SocialProvider.GOOGLE

    @Autowired
    constructor(
        @Value("\${app.auth.google.client-id}") clientId: String,
        clock: Clock,
    ) : this(
        clientId.trim().takeIf(String::isNotEmpty)?.let { audience ->
            GoogleIdTokenVerifier.Builder(NetHttpTransport(), GsonFactory.getDefaultInstance())
                .setAudience(listOf(audience))
                .setClock { clock.millis() }
                .setAcceptableTimeSkewSeconds(0)
                .build()
        },
    )

    init {
        if (verifier == null) log.warn("Google login is unavailable: OAuth client ID is missing")
    }

    override fun verify(request: SocialLoginRequest): VerifiedSocialLogin {
        // 공통 로그인 호출의 accessToken 필드에도 Google ID Token을 전달할 수 있다.
        val idToken = (request.idToken ?: request.accessToken)?.trim()?.takeIf(String::isNotEmpty)
            ?: throw BusinessException(ErrorCode.INVALID_REQUEST)
        val configuredVerifier = verifier ?: throw BusinessException(ErrorCode.GOOGLE_LOGIN_UNAVAILABLE)
        val token = try {
            GoogleIdToken.parse(configuredVerifier.jsonFactory, idToken)
        } catch (_: IllegalArgumentException) {
            throw BusinessException(ErrorCode.INVALID_TOKEN)
        } catch (_: IOException) {
            throw BusinessException(ErrorCode.INVALID_TOKEN)
        }

        val payload = token.payload
        val subject = payload.subject?.takeIf { it.isNotBlank() && it.length <= MAX_SUBJECT_LENGTH }
            ?: throw BusinessException(ErrorCode.INVALID_TOKEN)
        if (token.header.algorithm != "RS256" || payload.audience !is String ||
            payload.expirationTimeSeconds == null || payload.issuedAtTimeSeconds == null
        ) {
            throw BusinessException(ErrorCode.INVALID_TOKEN)
        }

        val verified = try {
            configuredVerifier.verify(token)
        } catch (_: IllegalArgumentException) {
            throw BusinessException(ErrorCode.INVALID_TOKEN)
        } catch (_: IOException) {
            log.warn("Google login verification failed: could not load public signing keys")
            throw BusinessException(ErrorCode.GOOGLE_LOGIN_UNAVAILABLE)
        } catch (_: GeneralSecurityException) {
            log.warn("Google login verification failed: signature verification error")
            throw BusinessException(ErrorCode.GOOGLE_LOGIN_UNAVAILABLE)
        }
        if (!verified) {
            throw BusinessException(ErrorCode.INVALID_TOKEN)
        }

        return VerifiedSocialLogin(subject)
    }

    private companion object {
        val log = LoggerFactory.getLogger(GoogleSocialLoginVerifier::class.java)
        const val MAX_SUBJECT_LENGTH = 255
    }
}
