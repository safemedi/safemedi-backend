package com.safemedi.app.sefemedi.domain.medication.service

import com.safemedi.app.sefemedi.domain.drug.entity.DrugMaster
import com.safemedi.app.sefemedi.domain.drug.repository.DrugMasterRepository
import com.safemedi.app.sefemedi.domain.medication.dto.DrugMatchFailureReason
import com.safemedi.app.sefemedi.domain.medication.dto.DrugMatchFailureReason.*
import com.safemedi.app.sefemedi.domain.medication.dto.DrugMatchStatus
import org.springframework.data.domain.PageRequest

internal data class DrugMatchResult(
    val drug: DrugMaster? = null,
    val status: DrugMatchStatus = DrugMatchStatus.UNMATCHED,
    val failureReason: DrugMatchFailureReason? = null,
    val score: Double? = null,
)

/** 정확 매칭 우선. 유사도는 확률이 아닌 정규화한 이름의 편집거리 점수다. */
internal class DrugNameMatcher(private val drugs: DrugMasterRepository) {
    fun match(raw: String): DrugMatchResult {
        val input = DrugNameParts.parse(raw)
        if (input.name.isBlank()) return failure(EMPTY_NAME)
        val exactPage = drugs.findExtractionCandidates(pattern(input.name), PageRequest.of(0, 100))
        if (exactPage.hasNext()) return failure(TOO_MANY_CANDIDATES)
        val exact = exactPage.content.filter { it.drugName?.let(DrugNameParts::parse) == input }
        if (exact.size > 1) return failure(AMBIGUOUS)
        exact.singleOrNull()?.let { return selected(it, DrugMatchStatus.EXACT, 1.0) }
        // 동일 제품명인데 함량 등이 다르면 다른 제품의 유사 이름으로 우회하지 않는다.
        if (exactPage.content.any { it.drugName?.let(DrugNameParts::parse)?.name == input.name }) {
            return failure(INCOMPATIBLE_DETAILS)
        }
        if (input.name.length !in 5..80) return failure(LOW_SIMILARITY)

        // 한 글자 오류라면 앞/뒤 절반 중 하나는 그대로 남는다. DB 전체 로딩을 피한다.
        val middle = input.name.length / 2
        val page = drugs.findSimilarExtractionCandidates(
            pattern(input.name.take(middle)), pattern(input.name.drop(middle)), PageRequest.of(0, 200),
        )
        // 잘린 후보 목록에서는 전체 최고점이나 동점을 판단할 수 없다.
        if (page.hasNext()) return failure(TOO_MANY_CANDIDATES)
        if (page.content.isEmpty()) return failure(NO_CANDIDATES)
        val compatible = page.content.mapNotNull { drug ->
            val parts = drug.drugName?.let(DrugNameParts::parse) ?: return@mapNotNull null
            if (!compatible(input, parts)) return@mapNotNull null
            drug to parts.name
        }
        if (compatible.isEmpty()) return failure(INCOMPATIBLE_DETAILS)
        val ranked = compatible.map { (drug, name) ->
            val distance = distance(input.name, name)
            Triple(drug, 1.0 - distance.toDouble() / maxOf(input.name.length, name.length), distance)
        }.sortedByDescending { it.second }
        val best = ranked.first()
        if (best.third > 1 || best.second < 0.8) return failure(LOW_SIMILARITY)
        if (ranked.drop(1).any { kotlin.math.abs(it.second - best.second) < 0.000001 }) {
            return failure(AMBIGUOUS)
        }
        // 코드 누락 후보를 미리 빼면 더 낮은 점수의 다른 약으로 연결될 수 있다.
        return selected(best.first, DrugMatchStatus.SIMILAR, best.second)
    }

    private fun compatible(input: DrugNameParts, candidate: DrugNameParts): Boolean {
        if (input.strengths != candidate.strengths || input.exportOnly != candidate.exportOnly) return false
        if (input.releaseAbbreviations != candidate.releaseAbbreviations) return false
        if (digits.findAll(input.name).map { it.value }.toList() !=
            digits.findAll(candidate.name).map { it.value }.toList()) return false
        if (releaseMarkers.filter { it in input.name } != releaseMarkers.filter { it in candidate.name }) return false
        val inputForm = forms.firstOrNull { input.name.substringBefore('(').endsWith(it) }
        val candidateForm = forms.firstOrNull { candidate.name.substringBefore('(').endsWith(it) }
        // 인식 가능한 제형끼리의 충돌은 거부하고, '정 → 졍' 같은 OCR 오타는 허용한다.
        return inputForm == null || candidateForm == null || inputForm == candidateForm
    }

    private fun selected(drug: DrugMaster, status: DrugMatchStatus, score: Double): DrugMatchResult = when {
        drug.drugCode.isBlank() -> failure(MISSING_DRUG_CODE)
        drug.atcCode.isNullOrBlank() -> failure(MISSING_ATC_CODE)
        else -> DrugMatchResult(drug, status, score = score)
    }

    private fun failure(reason: DrugMatchFailureReason) = DrugMatchResult(failureReason = reason)

    private fun pattern(name: String) = name.map {
        if (it in "!%_") "!$it" else it.toString()
    }.joinToString("%", "%", "%")

    private fun distance(left: String, right: String): Int {
        var previous = IntArray(right.length + 1) { it }
        left.forEachIndexed { i, a ->
            val current = IntArray(right.length + 1)
            current[0] = i + 1
            right.forEachIndexed { j, b ->
                current[j + 1] = minOf(current[j] + 1, previous[j + 1] + 1, previous[j] + if (a == b) 0 else 1)
            }
            previous = current
        }
        return previous[right.length]
    }

    private companion object {
        val digits = Regex("""\d+(?:\.\d+)?""")
        val releaseMarkers = listOf("서방", "장용", "방출", "지속")
        val forms = listOf("캡슐", "시럽", "연고", "크림", "과립", "정", "액", "산", "환", "겔", "주")
    }
}
