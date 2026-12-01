package com.hopa.stores

import kotlinx.serialization.Serializable

/** One source's offer, as the comparison table shows it. */
@Serializable
data class ComparisonRow(
    val source: String,
    val title: String,
    val price: Double,
    val currency: String,
    val availability: String = "",
    val url: String,
    val capturedAt: Long,
)

/** The latest comparison: read-only, with a timestamp on every row. */
@Serializable
data class Comparison(
    val goal: String = "",
    val rows: List<ComparisonRow> = emptyList(),
    val createdAt: Long,
)
