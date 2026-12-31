package com.safemedi.app.sefemedi.domain.auth.client

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier
import com.google.api.client.googleapis.auth.oauth2.GooglePublicKeysManager
import com.google.api.client.json.gson.GsonFactory
import com.google.api.client.json.webtoken.JsonWebSignature
import com.safemedi.app.sefemedi.domain.auth.dto.SocialLoginRequest
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.Mockito.mock

class GoogleSocialLoginVerifierTest {
    private val jsonFactory = GsonFactory.getDefaultInstance()
    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val now = Instant.parse("2026-01-01T00:00:00Z")
    private val audience = "test.apps.googleusercontent.com"
    private val publicKeysManager = mock(GooglePublicKeysManager::class.java).also {
        given(it.jsonFactory).willReturn(jsonFactory)
        given(it.publicKeys).willReturn(listOf(keys.public))
    }
    private val verifier = GoogleSocialLoginVerifier(
        GoogleIdTokenVerifier.Builder(publicKeysManager)
            .setAudience(listOf(audience))
            .setClock { now.toEpochMilli() }
            .setAcceptableTimeSkewSeconds(0)
            .build(),
    )

    @Test
    fun `유효한 토큰에서 Google 계정의 소셜 ID를 반환한다`() {
        val token = signedToken()
        assertEquals("123456", verifier.verify(SocialLoginRequest(idToken = token)).socialId)
        assertEquals("123456", verifier.verify(SocialLoginRequest(accessToken = token)).socialId)
    }

    @Test
    fun `다른 앱의 토큰과 만료되거나 변조된 토큰을 거부한다`() {
        val valid = signedToken()
        val invalid = listOf(
            signedToken(audience = "other.apps.googleusercontent.com"),
            signedToken(issuer = "https://example.com"),
            signedToken(expiresAt = now.minusSeconds(1)),
            signedToken(subject = ""),
            valid.substringBeforeLast('.') + "." + signedToken(subject = "999").substringAfterLast('.'),
            "invalid",
        )

        for (token in invalid) {
            val failure = assertThrows(BusinessException::class.java) {
                verifier.verify(SocialLoginRequest(idToken = token))
            }
            assertEquals(ErrorCode.INVALID_TOKEN, failure.errorCode)
        }
    }

    @Test
    fun `Google 로그인에서 ID 토큰이 빠지면 요청 오류를 반환한다`() {
        val failure = assertThrows(BusinessException::class.java) {
            verifier.verify(SocialLoginRequest())
        }
        assertEquals(ErrorCode.INVALID_REQUEST, failure.errorCode)
    }

    @Test
    fun `Client ID가 비어 있으면 토큰 파싱 전 503을 반환한다`() {
        val unconfigured = GoogleSocialLoginVerifier(null)
        val missing = assertThrows(BusinessException::class.java) {
            unconfigured.verify(SocialLoginRequest(idToken = "token"))
        }
        assertEquals(ErrorCode.GOOGLE_LOGIN_UNAVAILABLE, missing.errorCode)
    }

    @Test
    fun `Google 공개키를 가져올 수 없으면 503을 반환한다`() {
        given(publicKeysManager.publicKeys).willThrow(IOException())
        val unavailable = assertThrows(BusinessException::class.java) {
            verifier.verify(SocialLoginRequest(idToken = signedToken()))
        }
        assertEquals(ErrorCode.GOOGLE_LOGIN_UNAVAILABLE, unavailable.errorCode)
    }

    @Test
    fun `Google 서명 검증 중 보안 예외가 발생하면 503을 반환한다`() {
        given(publicKeysManager.publicKeys).willThrow(GeneralSecurityException())
        val unavailable = assertThrows(BusinessException::class.java) {
            verifier.verify(SocialLoginRequest(idToken = signedToken()))
        }
        assertEquals(ErrorCode.GOOGLE_LOGIN_UNAVAILABLE, unavailable.errorCode)
    }

    private fun signedToken(
        audience: String = this.audience,
        issuer: String = "https://accounts.google.com",
        expiresAt: Instant = now.plusSeconds(60),
        subject: String = "123456",
    ): String = JsonWebSignature.signUsingRsaSha256(
        keys.private,
        jsonFactory,
        JsonWebSignature.Header().setAlgorithm("RS256"),
        GoogleIdToken.Payload().apply {
            setAudience(audience)
            setIssuer(issuer)
            setExpirationTimeSeconds(expiresAt.epochSecond)
            setIssuedAtTimeSeconds(now.minusSeconds(10).epochSecond)
            setSubject(subject)
        },
    )
}
