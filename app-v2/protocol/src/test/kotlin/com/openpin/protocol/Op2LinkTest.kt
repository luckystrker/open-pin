package com.openpin.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Op2LinkTest {

    @Test
    fun healthyLinkCarriesLiveAudio() {
        val p = Op2Link.Params(mtu = 247, dleOctets = 251, phy2m = true)
        assertEquals(Op2Link.DegradeReason.NONE, Op2Link.eval(p))
        assertTrue(Op2Link.liveAudioPossible(p))
        assertEquals("", Op2Link.reasonString(p))
    }

    @Test
    fun smallMtuDegradesFirst() {
        val p = Op2Link.Params(mtu = 23, phy2m = true)
        assertEquals(Op2Link.DegradeReason.MTU_SMALL, Op2Link.eval(p))
        assertEquals("mtu_23", Op2Link.reasonString(p))
        assertFalse(Op2Link.liveAudioPossible(p))
    }

    @Test
    fun oneMegabitPhyDegrades() {
        val p = Op2Link.Params(mtu = 247, phy2m = false)
        assertEquals(Op2Link.DegradeReason.PHY_1M, Op2Link.eval(p))
        assertEquals("phy_1m", Op2Link.reasonString(p))
    }

    @Test
    fun bothProblemsReportTheMtu() {
        val p = Op2Link.Params(mtu = 100, phy2m = false)
        assertEquals(Op2Link.DegradeReason.MTU_SMALL, Op2Link.eval(p))
        assertEquals("mtu_100", Op2Link.reasonString(p))
    }

    @Test
    fun notifyFitUsesMtuMinusThree() {
        assertTrue(Op2Link.notifyFits(Op2Link.Params(247), 244))
        assertFalse(Op2Link.notifyFits(Op2Link.Params(247), 245))
        assertFalse(Op2Link.notifyFits(Op2Link.Params(23), 244))
        assertFalse(Op2Link.notifyFits(Op2Link.Params(3), 1))
    }

    @Test
    fun constantsMatchTheFirmware() {
        assertEquals(247, Op2Link.MTU_REQUIRED)
        assertEquals(244, Op2Link.NOTIFY_PAYLOAD_MAX)
        assertEquals(251, Op2Link.DLE_OCTETS)
        assertEquals(12, Op2Link.CONN_INTERVAL_UNITS)
        assertEquals(400, Op2Link.SUPERVISION_UNITS)
    }
}
