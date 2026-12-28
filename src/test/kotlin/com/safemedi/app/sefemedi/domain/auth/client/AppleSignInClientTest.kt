package com.safemedi.app.sefemedi.domain.auth.client

import com.safemedi.app.sefemedi.domain.auth.dto.SocialLoginRequest
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import com.safemedi.app.sefemedi.global.security.StoredTokenCipher
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Jwks
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import tools.jackson.databind.json.JsonMapper
import java.net.URLDecoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.Date
import java.util.HexFormat
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Flow
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AppleSignInClientTest {
    private val clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)
    private val httpClient = mock(HttpClient::class.java)
    private val jsonMapper = JsonMapper.builder().build()
    private val clientKey = Jwts.SIG.ES256.keyPair().build()
    private val cipher = StoredTokenCipher("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "apple-refresh-token")
    private val client = AppleSignInClient(
        CLIENT_ID, TEAM_ID, "developer-key", clientKey.private, cipher, clock, jsonMapper, httpClient,
    )
    private val request = SocialLoginRequest(authorizationCode = "code+=/&", nonce = NONCE)
    private val forms = mutableMapOf<String, Map<String, String>>()
    private val issuer = "https://appleid.apple.com"

    @Test
    fun `코드를 교환하여 Apple 계정을 검증하고 받은 refresh token으로 연결을 해제한다`() {
        stubApple(idToken())

        val login = client.verify(request)
        assertEquals("apple-account", login.socialId)
        val encrypted = requireNotNull(login.encryptedAppleRefreshToken)
        assertNotEquals("apple-refresh-token", encrypted)

        val exchange = forms.getValue("/auth/token")
        assertEquals(CLIENT_ID, exchange["client_id"])
        assertEquals("authorization_code", exchange["grant_type"])
        assertEquals(request.authorizationCode, exchange["code"])
        val secret = Jwts.parser()
            .clock { Date.from(clock.instant()) }
            .verifyWith(clientKey.public)
            .requireIssuer(TEAM_ID)
            .requireSubject(CLIENT_ID)
            .requireAudience(issuer)
            .build()
            .parseSignedClaims(exchange.getValue("client_secret"))
        assertEquals("developer-key", secret.header.keyId)
        assertEquals("ES256", secret.header.algorithm)

        client.revoke(encrypted)
        assertEquals("apple-refresh-token", forms.getValue("/auth/revoke")["token"])
        assertEquals("refresh_token", forms.getValue("/auth/revoke")["token_type_hint"])
    }

    @Test
    fun `잘못된 nonce 또는 다른 앱의 ID 토큰은 Apple 로그인에 사용할 수 없다`() {
        listOf(idToken(nonce = "wrong-nonce"), idToken(audience = "other.bundle")).forEach { invalidToken ->
            stubApple(invalidToken)
            val error = assertFailsWith<BusinessException> { client.verify(request) }
            assertEquals(ErrorCode.INVALID_TOKEN, error.errorCode)
        }
    }

    @Test
    fun `만료됐거나 서명이 일치하지 않는 ID 토큰은 거절한다`() {
        val wrongKey = KeyPairGenerator.getInstance("RSA").generateKeyPair()
        listOf(idToken(expiration = clock.instant().minusSeconds(1)), idToken(key = wrongKey)).forEach { invalidToken ->
            stubApple(invalidToken)
            assertEquals(ErrorCode.INVALID_TOKEN, assertFailsWith<BusinessException> { client.verify(request) }.errorCode)
        }
    }

    @Test
    fun `사용한 코드는 인증 오류로 처리하고 Apple 장애는 재시도 가능한 오류로 처리한다`() {
        stubApple(idToken = "", exchangeStatus = 400)
        assertEquals(ErrorCode.INVALID_TOKEN, assertFailsWith<BusinessException> { client.verify(request) }.errorCode)

        stubApple(idToken(), revokeStatus = 503)
        val encrypted = requireNotNull(client.verify(request).encryptedAppleRefreshToken)
        assertEquals(
            ErrorCode.APPLE_LOGIN_UNAVAILABLE,
            assertFailsWith<BusinessException> { client.revoke(encrypted) }.errorCode,
        )
    }

    @Test
    fun `암호화 키 교체 후에도 이전 키로 저장한 토큰을 폐기한다`() {
        val previousKey = StoredTokenCipher(
            Base64.getEncoder().encodeToString(ByteArray(32) { 1 }),
            "apple-refresh-token",
        )
        val rotatedClient = AppleSignInClient(
            CLIENT_ID, TEAM_ID, "developer-key", clientKey.private, cipher, clock, jsonMapper, httpClient,
            previousTokenCipher = previousKey,
        )
        stubApple(idToken())

        rotatedClient.revoke(previousKey.encrypt("previous-refresh-token"))

        assertEquals("previous-refresh-token", forms.getValue("/auth/revoke")["token"])
    }

    @Test
    fun `일치하는 암호화 키가 없으면 Apple에 폐기를 요청하지 않는다`() {
        val otherKey = StoredTokenCipher(
            Base64.getEncoder().encodeToString(ByteArray(32) { 1 }),
            "apple-refresh-token",
        )

        assertFailsWith<AppleTokenDecryptionException> { client.revoke(otherKey.encrypt("refresh-token")) }
        verifyNoInteractions(httpClient)
    }

    @Test
    @Timeout(value = 5, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `Apple 응답 본문 대기가 제한 시간을 넘기면 폐기 요청을 취소한다`() {
        val pendingResponse = CompletableFuture<HttpResponse<String>>()
        `when`(httpClient.sendAsync(any(HttpRequest::class.java), any<HttpResponse.BodyHandler<String>>()))
            .thenReturn(pendingResponse)
        val shortTimeoutClient = AppleSignInClient(
            CLIENT_ID, TEAM_ID, "developer-key", clientKey.private, cipher, clock, jsonMapper, httpClient,
            httpTimeout = Duration.ofMillis(25),
        )

        val error = assertFailsWith<BusinessException> { shortTimeoutClient.revoke(cipher.encrypt("refresh-token")) }
        assertEquals(ErrorCode.APPLE_LOGIN_UNAVAILABLE, error.errorCode)
        assertTrue(pendingResponse.isCancelled)
    }

    @Test
    fun `nonce 없는 요청은 Apple 호출 전에 거절한다`() {
        val error = assertFailsWith<BusinessException> { client.verify(request.copy(nonce = null)) }
        assertEquals(ErrorCode.INVALID_REQUEST, error.errorCode)
        verifyNoInteractions(httpClient)
    }

    private fun idToken(
        nonce: String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(NONCE.toByteArray())),
        audience: String = CLIENT_ID,
        expiration: Instant = clock.instant().plusSeconds(60),
        key: KeyPair = appleKey,
    ): String =
        Jwts.builder()
            .header().keyId("apple-signing-key").and()
            .issuer(issuer)
            .subject("apple-account")
            .audience().add(audience).and()
            .issuedAt(Date.from(clock.instant().minusSeconds(2)))
            .expiration(Date.from(expiration))
            .claim("nonce", nonce)
            .signWith(key.private, Jwts.SIG.RS256)
            .compact()

    private fun stubApple(idToken: String, exchangeStatus: Int = 200, revokeStatus: Int = 200) {
        `when`(httpClient.sendAsync(any(HttpRequest::class.java), any<HttpResponse.BodyHandler<String>>())).thenAnswer {
            val request = it.getArgument<HttpRequest>(0)
            request.bodyPublisher().ifPresent { publisher -> forms[request.uri().path] = readForm(publisher) }
            val response = when (request.uri().path) {
                "/auth/token" -> {
                    val body = if (exchangeStatus == 200) {
                        jsonMapper.writeValueAsString(mapOf("id_token" to idToken, "refresh_token" to "apple-refresh-token"))
                    } else {
                        """{"error":"invalid_grant"}"""
                    }
                    response(exchangeStatus, body)
                }
                "/auth/keys" -> response(200, """{"keys":[${Jwks.json(applePublicJwk)}]}""")
                "/auth/revoke" -> response(revokeStatus, "")
                else -> error("Unexpected Apple endpoint")
            }
            CompletableFuture.completedFuture(response)
        }
    }

    private fun readForm(publisher: HttpRequest.BodyPublisher): Map<String, String> {
        val body = java.io.ByteArrayOutputStream()
        publisher.subscribe(object : Flow.Subscriber<ByteBuffer> {
            override fun onSubscribe(subscription: Flow.Subscription) = subscription.request(Long.MAX_VALUE)
            override fun onNext(item: ByteBuffer) = body.write(ByteArray(item.remaining()).also(item::get))
            override fun onError(error: Throwable) = throw AssertionError(error)
            override fun onComplete() = Unit
        })
        return body.toString(Charsets.UTF_8).split("&").associate { field ->
            field.substringBefore("=") to URLDecoder.decode(field.substringAfter("="), Charsets.UTF_8)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun response(status: Int, body: String): HttpResponse<String> {
        val response = mock(HttpResponse::class.java) as HttpResponse<String>
        `when`(response.statusCode()).thenReturn(status)
        `when`(response.body()).thenReturn(body)
        return response
    }

    private companion object {
        const val CLIENT_ID = "com.safemedi.ios.test"
        const val TEAM_ID = "TESTTEAM01"
        const val NONCE = "a-unique-high-entropy-nonce-for-the-test"
        val appleKey = KeyPairGenerator.getInstance("RSA").generateKeyPair()
        val applePublicJwk = Jwks.builder().key(appleKey.public as RSAPublicKey).id("apple-signing-key").build()
    }
}
