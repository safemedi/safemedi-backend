package com.safemedi.app.sefemedi.global.error

open class BusinessException(
    val errorCode: ErrorCode,
) : RuntimeException(errorCode.message)
