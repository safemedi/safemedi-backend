package com.safemedi.app.sefemedi.domain.medication.service

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class DrugNamePartsTest {
    @Test
    fun `연도 영문 병기 공백과 단위 표기를 정규화한다`() {
        val expected = DrugNameParts.parse("페로살정5밀리그램(성분명)")
        listOf("[2021년] 페로살정 5mg", "(perosal) 페로살정5MG", "페 로 살 정 5.0 mg")
            .forEach { assertEquals(expected, DrugNameParts.parse(it)) }
    }

    @Test
    fun `함량 단위 제형 수출용 여부와 복합 함량을 구분한다`() {
        val regular = DrugNameParts.parse("페로살정5mg")
        listOf("페로살정10mg", "페로살정5g", "페로살정", "페로살캡슐5mg",
            "페로살정5mg(수출용)", "페로살정5mg/10mg", "페로살정5mg(서방형)")
            .forEach { assertNotEquals(regular, DrugNameParts.parse(it)) }
        assertEquals(DrugNameParts.parse("테스트액5밀리리터"), DrugNameParts.parse("테스트액5mL"))
        assertEquals(DrugNameParts.parse("테스트정5마이크로그램"), DrugNameParts.parse("테스트정5μg"))
    }
}
