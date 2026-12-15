package dev.satotek.cellscope

import dev.satotek.cellscope.data.telephony.Carrier
import dev.satotek.cellscope.data.telephony.Carriers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class CarriersTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test fun theBundledTableNamesTheNetworkNotTheSim() {
        assertEquals(Carrier("JP", "NTT docomo"), Carriers.of(context, "440-10"))
        assertEquals(Carrier("JP", "au"), Carriers.of(context, "44050"))
        assertSame(Carriers.of(context, "440-50"), Carriers.of(context, "440-54"))
        assertEquals(Carrier("LK", "Dialog"), Carriers.of(context, "413-02"))
    }

    @Test fun anUnlistedPlmnFallsBackToItsNumber() {
        assertNull(Carriers.of(context, "999-99"))
        assertEquals(Carrier("", "999-99"), Carriers.named(context, "999-99"))
    }

    @Test fun threeDigitMncsAndTableEdgesResolve() {
        assertEquals(Carrier("US", "T-Mobile"), Carriers.of(context, "310-260"))
        // The last row of a country's table and a single-row country keep their own country.
        assertEquals("IT", Carriers.of(context, "222-99")?.iso)
        assertEquals("IL", Carriers.of(context, "425-30")?.iso)
        assertEquals("MC", Carriers.of(context, "212-10")?.iso)
        assertNull(Carriers.of(context, "440-050"))
    }
}
