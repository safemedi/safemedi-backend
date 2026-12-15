package com.safemedi.app.sefemedi.domain.auth.service

import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode

class RefreshTokenReuseException : BusinessException(ErrorCode.INVALID_REFRESH_TOKEN)
