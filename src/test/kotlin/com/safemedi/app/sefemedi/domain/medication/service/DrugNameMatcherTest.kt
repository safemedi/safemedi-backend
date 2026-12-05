package com.safemedi.app.sefemedi.domain.medication.service

import com.safemedi.app.sefemedi.domain.drug.entity.DrugMaster
import com.safemedi.app.sefemedi.domain.drug.repository.DrugMasterRepository
import com.safemedi.app.sefemedi.domain.medication.dto.DrugMatchFailureReason.*
import com.safemedi.app.sefemedi.domain.medication.dto.DrugMatchStatus
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.SliceImpl
import kotlin.test.*

class DrugNameMatcherTest {
    private val drugs = mock(DrugMasterRepository::class.java)
    private val matcher = DrugNameMatcher(drugs)

    private fun prepare(name: String, candidates: List<DrugMaster>, hasNext: Boolean = false) {
        val normalized = DrugNameParts.parse(name).name
        fun pattern(value: String) = value.toList().joinToString("%", "%", "%")
        `when`(drugs.findExtractionCandidates(pattern(normalized), PageRequest.of(0, 100)))
            .thenReturn(SliceImpl(emptyList()))
        val middle = normalized.length / 2
        `when`(drugs.findSimilarExtractionCandidates(
            pattern(normalized.take(middle)), pattern(normalized.drop(middle)), PageRequest.of(0, 200),
        )).thenReturn(SliceImpl(candidates, PageRequest.of(0, 200), hasNext))
    }

    @Test
    fun `오타 누락 추가가 한 글자인 약품은 최고 유사도 후보로 자동 연결한다`() {
        listOf("임팩타민파워졍", "임팩타민파정", "임팩타민파워어정", "임팩타민파워").forEach { name ->
            prepare(name, listOf(DrugMaster("D1", "임팩타민파워정", "A11")))
            val result = matcher.match(name)
            assertEquals("D1", result.drug?.drugCode)
            assertEquals(DrugMatchStatus.SIMILAR, result.status)
            assertTrue(requireNotNull(result.score) >= 0.8)
            assertNull(result.failureReason)
        }
    }

    @Test
    fun `조회 순서와 무관하게 유사도가 가장 높은 약품을 선택한다`() {
        val name = "임팩타민파워졍"
        prepare(name, listOf(
            DrugMaster("D2", "임팩타민포워장", "A11"),
            DrugMaster("D1", "임팩타민파워정", "A11"),
        ))
        assertEquals("D1", matcher.match(name).drug?.drugCode)
    }

    @Test
    fun `동점 후보는 임의 선택하지 않는다`() {
        val name = "임팩타민파워졍"
        prepare(name, listOf(DrugMaster("D1", "임팩타민파워정", "A11"), DrugMaster("D2", "임팩타민파워정", "A11")))
        val result = matcher.match(name)
        assertEquals(AMBIGUOUS, result.failureReason)
        assertNull(result.drug)
    }

    @Test
    fun `함량 제형 서방 여부 수출용 및 제품 숫자가 다르면 연결하지 않는다`() {
        listOf(
            "임팩타민파워정5mg" to "임팩타민파워정10mg",
            "임팩타민파워정" to "임팩타민파워정5mg",
            "임팩타민파워정" to "임팩타민파워액",
            "임팩타민파워정" to "임팩타민파워정(서방형)",
            "임팩타민파워정" to "임팩타민파워정(수출용)",
            "임팩타민파워정2" to "임팩타민파워정3",
        ).forEach { (input, candidate) ->
            prepare(input, listOf(DrugMaster("D1", candidate, "A11")))
            assertEquals(INCOMPATIBLE_DETAILS, matcher.match(input).failureReason)
        }
    }

    @Test
    fun `후보 없음 낮은 점수 조회 초과와 코드 누락을 구분한다`() {
        val name = "임팩타민파워졍"
        prepare(name, emptyList())
        assertEquals(NO_CANDIDATES, matcher.match(name).failureReason)
        prepare(name, listOf(DrugMaster("D1", "임팩타민다른정", "A11")))
        assertEquals(LOW_SIMILARITY, matcher.match(name).failureReason)
        prepare(name, listOf(DrugMaster("D1", "임팩타민파워정", "A11")), hasNext = true)
        assertEquals(TOO_MANY_CANDIDATES, matcher.match(name).failureReason)
        prepare(name, listOf(DrugMaster("D1", "임팩타민파워정", null)))
        assertEquals(MISSING_ATC_CODE, matcher.match(name).failureReason)
        prepare(name, listOf(DrugMaster("", "임팩타민파워정", "A11")))
        assertEquals(MISSING_DRUG_CODE, matcher.match(name).failureReason)
        assertEquals(EMPTY_NAME, matcher.match("[비급여]").failureReason)
    }
}
