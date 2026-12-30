package com.safemedi.app.sefemedi.global.config

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SecurityConfigTest {

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Test
    fun `well-known assetlinks 요청은 인증 없이 200과 JSON을 반환한다`() {
        mockMvc.perform(get("/.well-known/assetlinks.json"))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$[0].target.package_name").value("com.safemedi"))
    }

    @Test
    fun `Apple 연결 파일은 인증 없이 JSON으로 제공한다`() {
        mockMvc.perform(get("/.well-known/apple-app-site-association"))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.applinks.details[0].appID").value("8PP5GM53Y6.com.safemedi"))
            .andExpect(jsonPath("$.applinks.details[0].paths[0]").value("/invite/*"))
    }

    @Test
    fun `초대 링크는 인증 없이 앱 열기 안내를 제공한다`() {
        val token = "a".repeat(43)
        mockMvc.perform(get("/invite/$token"))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("safemedi://invite/$token")))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control", "no-store"))
    }

    @Test
    fun `잘못된 형식의 초대 토큰은 안내 페이지에 삽입하지 않는다`() {
        mockMvc.perform(get("/invite/invalid-token"))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `초대 정보와 수락 API는 계속 인증을 요구한다`() {
        val path = "/api/v1/family-invitations/" + "a".repeat(43)
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized)
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("$path/accept"))
            .andExpect(status().isUnauthorized)
    }

    @Test
    fun `소셜 계정 조회와 연결 API는 인증을 요구한다`() {
        mockMvc.perform(get("/api/v1/auth/connections")).andExpect(status().isUnauthorized)
        mockMvc.perform(post("/api/v1/auth/connections/google")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"idToken":"provider-token"}"""))
            .andExpect(status().isUnauthorized)
    }

    @Test
    fun `Prometheus 메트릭은 인증 없이 조회할 수 있다`() {
        mockMvc.perform(get("/actuator/health"))
            .andExpect(status().isOk)

        mockMvc.perform(get("/actuator/prometheus"))
            .andExpect(status().isOk)
            .andExpect(content().string(org.hamcrest.Matchers.containsString("jvm_")))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("http_server_requests_seconds_bucket")))
    }
}
