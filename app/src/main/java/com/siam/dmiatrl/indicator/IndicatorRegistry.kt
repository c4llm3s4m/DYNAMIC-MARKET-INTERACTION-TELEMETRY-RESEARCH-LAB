package com.siam.dmiatrl.indicator

/**
 * Registry holding all active [TradingIndicator] definitions.
 * Starts intentionally empty in Part 1 until custom indicator specifications are reviewed.
 */
class IndicatorRegistry(
    initialIndicators: List<TradingIndicator> = emptyList()
) {
    private val indicatorsById = LinkedHashMap<String, TradingIndicator>()

    init {
        initialIndicators.forEach { register(it) }
    }

    fun register(indicator: TradingIndicator) {
        indicatorsById[indicator.descriptor.id] = indicator
    }

    fun unregister(indicatorId: String): Boolean =
        indicatorsById.remove(indicatorId) != null

    fun findById(indicatorId: String): TradingIndicator? =
        indicatorsById[indicatorId]

    fun all(): List<TradingIndicator> =
        indicatorsById.values.toList()

    fun byPlacement(placement: IndicatorPlacement): List<TradingIndicator> =
        indicatorsById.values.filter { it.descriptor.placement == placement }

    fun size(): Int = indicatorsById.size
}
