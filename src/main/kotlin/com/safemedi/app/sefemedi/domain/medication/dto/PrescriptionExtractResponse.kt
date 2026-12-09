package com.safemedi.app.sefemedi.domain.medication.dto

data class PrescriptionExtractResponse(
    val title: String,
    val startDate: String?,
    val endDate: String?,
    val medications: List<ExtractedMedication>,
)

data class ExtractedMedication(
    val drugName: String,
    val drugCode: String? = null,
    val atcCode: String? = null,
    val dailyDoseCount: Int?,
    val instructions: String?,
    val matchStatus: DrugMatchStatus? = null,
    val matchFailureReason: DrugMatchFailureReason? = null,
    val matchScore: Double? = null,
)

enum class DrugMatchStatus { EXACT, SIMILAR, UNMATCHED }

enum class DrugMatchFailureReason {
    EMPTY_NAME, NO_CANDIDATES, TOO_MANY_CANDIDATES, AMBIGUOUS,
    INCOMPATIBLE_DETAILS, LOW_SIMILARITY, MISSING_DRUG_CODE, MISSING_ATC_CODE,
}
