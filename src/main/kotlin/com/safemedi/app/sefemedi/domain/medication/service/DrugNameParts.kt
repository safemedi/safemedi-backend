package com.safemedi.app.sefemedi.domain.medication.service

import java.text.Normalizer

/** 검색용 표현이다. 원문과 DB의 공식명은 변경하지 않는다. */
internal data class DrugNameParts(
    val name: String,
    val strengths: List<String>,
    val exportOnly: Boolean,
    val releaseAbbreviations: Set<String>,
) {
    companion object {
        private val year = Regex("""\[\s*\d{4}\s*년\s*]""")
        private val reimbursement = Regex("""\[\s*(?:비\s*)?급\s*여\s*]""")
        private val englishPrefix = Regex("""^\s*\([a-z][a-z0-9 ._-]*\)\s*""")
        private val releaseAbbreviation = Regex("""\(\s*(er|xr|sr)\s*\)|(?<![a-z0-9])(er|xr|sr)(?![a-z0-9])""")
        private val parentheses = Regex("""\([^()]*\)""")
        private val whitespace = Regex("""\s+""")
        private val strength = Regex(
            """(?<![0-9.])([0-9]+(?:\.[0-9]+)?)\s*(마이크로그램|밀리그램|밀리리터|아이유|그램|리터|mcg|μg|ug|mg|ml|iu|g|l|%)(?![a-z])""",
        )
        private val units = mapOf(
            "마이크로그램" to "mcg", "μg" to "mcg", "ug" to "mcg",
            "밀리그램" to "mg", "그램" to "g", "밀리리터" to "ml",
            "리터" to "l", "아이유" to "iu",
        )

        fun parse(raw: String): DrugNameParts {
            var text = Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase()
                .replace(year, "").replace(reimbursement, "")
            val releaseAbbreviations = releaseAbbreviation.findAll(text)
                .map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toSet()
            text = text.replace(releaseAbbreviation, " ").replace(englishPrefix, "")
            val exportOnly = text.contains("(수출용)")
            // 성분 병기에 포함된 숫자를 제품 함량으로 해석하지 않는다.
            text = text.replace(parentheses) { match ->
                val annotation = match.value
                when {
                    annotation == "(수출용)" -> ""
                    strength.containsMatchIn(annotation) ||
                        listOf("서방", "장용", "방출", "지속").any { it in annotation } -> annotation
                    else -> ""
                }
            }
            val strengths = strength.findAll(text).map { match ->
                val amount = match.groupValues[1].toBigDecimal().stripTrailingZeros().toPlainString()
                val unit = match.groupValues[2].let { units[it] ?: it }
                "$amount$unit"
            }.toList()
            val name = text.replace(strength, "").replace(whitespace, "")
            return DrugNameParts(name, strengths, exportOnly, releaseAbbreviations)
        }
    }
}
