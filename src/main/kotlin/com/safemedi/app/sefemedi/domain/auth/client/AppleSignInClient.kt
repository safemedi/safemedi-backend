package com.safemedi.app.sefemedi.domain.auth.client

import com.safemedi.app.sefemedi.domain.auth.dto.SocialLoginRequest
import com.safemedi.app.sefemedi.domain.user.entity.SocialProvider
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import com.safemedi.app.sefemedi.global.security.StoredTokenCipher
import io.jsonwebtoken.JwsHeader
import io.jsonwebtoken.JwtException
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.LocatorAdapter
import io.jsonwebtoken.security.Jwks
import io.jsonwebtoken.security.RsaPublicJwk
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import tools.jackson.core.JacksonException
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.GeneralSecurityException
import java.security.Key
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.Date
import java.util.HexFormat
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.crypto.AEADBadTagException

@Component
class AppleSignInClient internal constructor(
    private val clientId: String,
    private val teamId: String,
    private val keyId: String,
    private val privateKey: PrivateKey?,
    private val tokenCipher: StoredTokenCipher,
    private val clock: Clock,
    private val jsonMapper: JsonMapper,
    private val httpClient: HttpClient,
    private val previousTokenCipher: StoredTokenCipher? = null,
    private val httpTimeout: Duration = HTTP_TIMEOUT,
) : SocialLoginVerifier {

    @Autowired
    constructor(
        @Value("\${app.auth.apple.client-id}") clientId: String,
        @Value("\${app.auth.apple.team-id}") teamId: String,
        @Value("\${app.auth.apple.key-id}") keyId: String,
        @Value("\${app.auth.apple.private-key}") privateKeyPem: String,
        @Value("\${app.auth.apple.token-encryption-key}") tokenEncryptionKey: String,
        @Value("\${app.auth.apple.previous-token-encryption-key}") previousTokenEncryptionKey: String,
        @Value("\${app.family-invitation.token-encryption-key}") fallbackEncryptionKey: String,
        clock: Clock,
        jsonMapper: JsonMapper,
    ) : this(
        clientId.trim(),
        teamId.trim(),
        keyId.trim(),
        privateKeyPem.takeIf(String::isNotBlank)?.let(::parsePrivateKey),
        StoredTokenCipher(tokenEncryptionKey.ifBlank { fallbackEncryptionKey }, TOKEN_CIPHER_PURPOSE),
        clock,
        jsonMapper,
        HttpClient.newBuilder().connectTimeout(HTTP_TIMEOUT).build(),
        previousTokenEncryptionKey.takeIf(String::isNotBlank)?.let { StoredTokenCipher(it, TOKEN_CIPHER_PURPOSE) },
    )

    override val provider = "apple"
    override val socialProvider = SocialProvider.APPLE

    fun isConfigured(): Boolean =
        privateKey != null && clientId.isNotBlank() && teamId.isNotBlank() && keyId.isNotBlank()

    private var signingKeys: Map<String, RSAPublicKey> = emptyMap()
    private var keysFetchedAt: Instant? = null

    private val idTokenParser = Jwts.parser()
        .clock { Date.from(clock.instant()) }
        .requireIssuer(ISSUER)
        .requireAudience(clientId.ifEmpty { "unconfigured" })
        .sig().clear().add(Jwts.SIG.RS256).and()
        .keyLocator(object : LocatorAdapter<Key>() {
            override fun locate(header: JwsHeader): Key = signingKey(header.keyId)
        })
        .build()

    override fun verify(request: SocialLoginRequest): VerifiedSocialLogin {
        val code = request.authorizationCode?.takeIf { it.isNotBlank() && it.length <= 4096 }
            ?: throw BusinessException(ErrorCode.INVALID_REQUEST)
        val rawNonce = request.nonce?.takeIf { it.length in 32..256 && it.isNotBlank() }
            ?: throw BusinessException(ErrorCode.INVALID_REQUEST)
        val nonceHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(rawNonce.toByteArray()))

        val response = post("token", mapOf("grant_type" to "authorization_code", "code" to code))
        val body = try {
            jsonMapper.readTree(response.body())
        } catch (_: JacksonException) {
            unavailable()
        }
        if (response.statusCode() == 400 && body.path("error").stringValue() == "invalid_grant") {
            invalidToken()
        }
        if (response.statusCode() != 200) {
            unavailable()
        }
        val idToken = body.path("id_token").stringValue()?.takeIf(String::isNotBlank) ?: unavailable()
        val refreshToken = body.path("refresh_token").stringValue()?.takeIf(String::isNotBlank) ?: unavailable()
        val subject = verifyIdentityToken(idToken, nonceHash)
        return VerifiedSocialLogin(subject, tokenCipher.encrypt(refreshToken))
    }

    fun revoke(encryptedRefreshToken: String) {
        val refreshToken = try {
            try {
                tokenCipher.decrypt(encryptedRefreshToken)
            } catch (exception: AEADBadTagException) {
                val previousCipher = previousTokenCipher ?: throw exception
                previousCipher.decrypt(encryptedRefreshToken)
            }
        } catch (_: GeneralSecurityException) {
            throw AppleTokenDecryptionException()
        } catch (_: IllegalArgumentException) {
            throw AppleTokenDecryptionException()
        }
        val response = post("revoke", mapOf("token" to refreshToken, "token_type_hint" to "refresh_token"))
        if (response.statusCode() != 200) {
            unavailable()
        }
    }

    private fun verifyIdentityToken(idToken: String, expectedNonce: String): String {
        val claims = try {
            idTokenParser.parseSignedClaims(idToken).payload
        } catch (_: JwtException) {
            invalidToken()
        } catch (_: IllegalArgumentException) {
            invalidToken()
        }
        if (claims.audience != setOf(clientId) ||
            claims.expiration == null || claims.issuedAt == null ||
            claims.issuedAt.toInstant().isAfter(clock.instant().plusSeconds(60)) ||
            claims["nonce"] != expectedNonce
        ) {
            invalidToken()
        }
        return claims.subject?.takeIf { it.isNotBlank() && it.length <= 255 } ?: invalidToken()
    }

    @Synchronized
    private fun signingKey(id: String?): RSAPublicKey {
        if (id.isNullOrBlank()) {
            invalidToken()
        }

        val now = clock.instant()
        val fetchedAt = keysFetchedAt
        if (fetchedAt != null && now.isBefore(fetchedAt.plusSeconds(300))) {
            signingKeys[id]?.let { return it }
            // 공개 키 교체는 빠르게 반영하되 캐시에 없는 kid마다 요청을 보내지 않는다.
            if (now.isBefore(fetchedAt.plusSeconds(30))) {
                invalidToken()
            }
        }

        val response = send(
            HttpRequest.newBuilder(URI.create("$ISSUER/auth/keys"))
                .timeout(httpTimeout)
                .GET()
                .build(),
        )
        if (response.statusCode() != 200) {
            unavailable()
        }
        val keys = try {
            Jwks.setParser().build().parse(response.body())
        } catch (_: JwtException) {
            unavailable()
        } catch (_: IllegalArgumentException) {
            unavailable()
        }
        val refreshedKeys = keys.filterIsInstance<RsaPublicJwk>().associate { it.id to it.toKey() }
        if (refreshedKeys.isEmpty()) {
            unavailable()
        }
        signingKeys = refreshedKeys
        keysFetchedAt = now
        return signingKeys[id] ?: invalidToken()
    }

    private fun post(endpoint: String, fields: Map<String, String>): HttpResponse<String> {
        val body = (fields + mapOf("client_id" to clientId, "client_secret" to clientSecret()))
            .entries.joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, Charsets.UTF_8)}" }
        return send(
            HttpRequest.newBuilder(URI.create("$ISSUER/auth/$endpoint"))
                .timeout(httpTimeout)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(),
        )
    }

    private fun clientSecret(): String {
        if (!isConfigured()) unavailable()
        val signingKey = requireNotNull(privateKey)
        val now = clock.instant()
        return Jwts.builder()
            .header().keyId(keyId).and()
            .issuer(teamId)
            .subject(clientId)
            .audience().add(ISSUER).and()
            .issuedAt(Date.from(now))
            .expiration(Date.from(now.plusSeconds(300)))
            .signWith(signingKey, Jwts.SIG.ES256)
            .compact()
    }

    private fun send(request: HttpRequest): HttpResponse<String> {
        val response = httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
        return try {
            response.get(httpTimeout.toNanos(), TimeUnit.NANOSECONDS)
        } catch (_: TimeoutException) {
            response.cancel(true)
            unavailable()
        } catch (_: ExecutionException) {
            unavailable()
        } catch (_: InterruptedException) {
            response.cancel(true)
            Thread.currentThread().interrupt()
            unavailable()
        }
    }

    private fun invalidToken(): Nothing = throw BusinessException(ErrorCode.INVALID_TOKEN)

    private fun unavailable(): Nothing = throw BusinessException(ErrorCode.APPLE_LOGIN_UNAVAILABLE)

    private companion object {
        const val TOKEN_CIPHER_PURPOSE = "apple-refresh-token"
        const val ISSUER = "https://appleid.apple.com"
        val HTTP_TIMEOUT: Duration = Duration.ofSeconds(5)

        fun parsePrivateKey(pem: String): PrivateKey =
            try {
                val base64 = pem.replace("\\n", "\n")
                    .replace("-----BEGIN PRIVATE KEY-----", "")
                    .replace("-----END PRIVATE KEY-----", "")
                    .filterNot(Char::isWhitespace)
                val key = KeyFactory.getInstance("EC")
                    .generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)))
                require(key is ECPrivateKey && key.params.curve.field.fieldSize == 256)
                key
            } catch (_: GeneralSecurityException) {
                error("APPLE_PRIVATE_KEY 설정은 PKCS#8 EC 개인 키여야 합니다.")
            } catch (_: IllegalArgumentException) {
                error("APPLE_PRIVATE_KEY 설정은 PKCS#8 EC 개인 키여야 합니다.")
            }
    }
}

internal class AppleTokenDecryptionException : RuntimeException()
