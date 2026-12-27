package com.safemedi.app.sefemedi.global.jwt

import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import org.springframework.security.core.Authentication

fun Authentication?.requireUserId(): Long =
    (this?.takeIf { it.isAuthenticated }?.principal as? Long)
        ?: throw BusinessException(ErrorCode.INVALID_TOKEN)
