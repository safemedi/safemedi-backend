package com.safemedi.app.sefemedi.domain.auth.service

internal object DefaultNicknameGenerator {
    private val adjectives = listOf(
        "다정한", "느긋한", "씩씩한", "상냥한", "부지런한",
        "차분한", "용감한", "명랑한", "포근한", "귀여운",
        "유쾌한", "활발한", "재치있는", "온화한", "반가운",
        "소심한", "엉뚱한", "날쌘", "순한", "든든한",
    )

    private val nouns = listOf(
        "수달", "고양이", "토끼", "다람쥐", "고슴도치",
        "펭귄", "여우", "사슴", "판다", "강아지",
        "해달", "오리", "알파카", "돌고래", "바다표범",
        "거북이", "햄스터", "참새", "코알라", "부엉이",
    )

    fun generate(): String = adjectives.random() + nouns.random()
}
