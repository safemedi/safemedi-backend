package com.safemedi.app.sefemedi.domain.family.controller

import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class FamilyInvitationLinkController {
    @GetMapping("/.well-known/apple-app-site-association", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun appleAssociation(): String = """
        {"applinks":{"apps":[],"details":[{"appID":"8PP5GM53Y6.com.safemedi","paths":["/invite/*"]}]}}
    """.trimIndent()

    @GetMapping("/invite/{token}", produces = [MediaType.TEXT_HTML_VALUE])
    fun landing(@PathVariable token: String): ResponseEntity<String> {
        // URL-safe 토큰만 HTML에 삽입해 속성 탈출과 임의 스킴 주입을 방지한다.
        if (!Regex("[A-Za-z0-9_-]{43}").matches(token)) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .header("Cache-Control", "no-store")
                .body("잘못된 초대 링크입니다.")
        }
        return ResponseEntity.ok()
            .header("Cache-Control", "no-store")
            .header("Referrer-Policy", "no-referrer")
            .header("Content-Security-Policy", "default-src 'none'; base-uri 'none'; frame-ancestors 'none'")
            .body("""
                <!doctype html>
                <html lang="ko">
                <head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
                <title>SafeMedi 가족 초대</title></head>
                <body><main><h1>SafeMedi 가족 초대</h1>
                <p>앱에서 로그인한 뒤 초대 내용을 확인하고 수락해 주세요.</p>
                <p><a href="safemedi://invite/$token">SafeMedi 앱 열기</a></p>
                <p>앱이 없다면 SafeMedi를 설치한 뒤 이 초대 링크를 다시 열어 주세요.</p>
                </main></body></html>
            """.trimIndent())
    }
}
