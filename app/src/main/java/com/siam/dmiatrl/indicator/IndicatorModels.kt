package com.siam.dmiatrl.indicator

import kotlinx.serialization.Serializable

/**
 * Placement target for future custom indicators.
 */
@Serializable
enum class IndicatorPlacement {
    /** Rendered directly over the main candlestick price pane. */
    PRICE_OVERLAY,

    /** Rendered in a separate collapsible pane beneath the price chart. */
    SEPARATE_PANEL
}

@Serializable
data class IndicatorDescriptor(
    val id: String,
    val displayName: String,
    val shortName: String,
    val placement: IndicatorPlacement,
    val defaultVisible: Boolean = true,
    val defaultCollapsed: Boolean = false,
    val description: String = ""
)

@Serializable
data class IndicatorPoint(
    val openTimeMs: Long,
    val value: Double?,
    val seriesKey: String = "main"
)

data class IndicatorOutput(
    val indicatorId: String,
    val placement: IndicatorPlacement,
    val seriesPoints: Map<String, List<IndicatorPoint>> = emptyMap(),
    val isAvailable: Boolean = false
)
