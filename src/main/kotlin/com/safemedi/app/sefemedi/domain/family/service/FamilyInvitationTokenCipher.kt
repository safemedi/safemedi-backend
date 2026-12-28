package com.safemedi.app.sefemedi.domain.family.service

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import com.safemedi.app.sefemedi.global.security.StoredTokenCipher

@Component
class FamilyInvitationTokenCipher(
    @Value("\${app.family-invitation.token-encryption-key}") encodedKey: String,
) {
    private val cipher = StoredTokenCipher(encodedKey)

    fun encrypt(rawToken: String): String = cipher.encrypt(rawToken)

    fun decrypt(encryptedToken: String): String = cipher.decrypt(encryptedToken)
}
