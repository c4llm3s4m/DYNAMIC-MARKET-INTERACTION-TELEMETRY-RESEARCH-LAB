package com.siam.dmiatrl

import com.siam.dmiatrl.data.model.Candle
import com.siam.dmiatrl.data.model.Timeframe
import com.siam.dmiatrl.indicator.IndicatorDescriptor
import com.siam.dmiatrl.indicator.IndicatorOutput
import com.siam.dmiatrl.indicator.IndicatorPlacement
import com.siam.dmiatrl.indicator.IndicatorRegistry
import com.siam.dmiatrl.indicator.TradingIndicator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IndicatorRegistryTest {

    private fun stubIndicator(id: String, placement: IndicatorPlacement) = object : TradingIndicator {
        override val descriptor = IndicatorDescriptor(
            id = id,
            displayName = "Stub $id",
            shortName = id,
            placement = placement
        )

        override fun compute(symbol: String, timeframe: Timeframe, candles: List<Candle>) =
            IndicatorOutput(indicatorId = id, placement = placement, isAvailable = false)
    }

    @Test
    fun registry_startsEmptyAndFiltersByPlacement() {
        val registry = IndicatorRegistry()
        assertEquals(0, registry.size())
        assertTrue(registry.all().isEmpty())

        registry.register(stubIndicator("ov1", IndicatorPlacement.PRICE_OVERLAY))
        registry.register(stubIndicator("pn1", IndicatorPlacement.SEPARATE_PANEL))

        assertEquals(2, registry.size())
        assertEquals(1, registry.byPlacement(IndicatorPlacement.PRICE_OVERLAY).size)
        assertEquals(1, registry.byPlacement(IndicatorPlacement.SEPARATE_PANEL).size)
        assertNotNull(registry.findById("ov1"))

        assertTrue(registry.unregister("ov1"))
        assertNull(registry.findById("ov1"))
        assertEquals(1, registry.size())
    }
}
