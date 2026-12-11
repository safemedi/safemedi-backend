package com.safemedi.app.sefemedi.domain.auth.service

import java.security.MessageDigest

object TokenHash {
    fun of(token: String): String = MessageDigest.getInstance("SHA-256")
        .digest(token.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
