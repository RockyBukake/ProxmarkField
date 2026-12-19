package com.rockybukake.proxmarkfield.core.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceAndSearchParserTest {
    @Test
    fun parsesDeviceInfoAndBwmChargerBatteryTelemetry() {
        val version = """
            [ ARM ]
              OS......... Iceman/master/v4.19552
              Bootrom.... Iceman/master/v4.19552
              Target..... PM3 PM5_BWM
        """.trimIndent()
        val status = """
            [=]   Charge.............. 87% (4052mV, 29.4°C, discharging, ~3h 40m left)
            [=]   Capacity............ 696 / 800 mAh (health 98%)
        """.trimIndent()

        val device = DeviceParser.parseDeviceInfo(version, status)
        assertEquals("Iceman/master/v4.19552", device.firmware)
        assertEquals("PM3 PM5_BWM", device.target)

        val battery = DeviceParser.parseBatteryInfo(status)
        assertNotNull(battery)
        assertEquals(87, battery!!.percent)
        assertEquals(4052, battery.voltageMv)
        assertEquals(29.4, battery.tempC!!, 0.01)
        assertEquals(ChargingState.DISCHARGING, battery.chargingState)
        assertEquals(696, battery.remainingMah)
        assertEquals(800, battery.fullChargeMah)
        assertEquals(98, battery.healthPercent)

        val livePm5Status = """
            [#] Battery
            [#]   Charge.............. 100 %  4.18 V  28.3 C  discharging 7 mA, ~67 h 25 min left
            [#]   Capacity............ 472 / 472 mAh, health 94 %
        """.trimIndent()
        val liveBattery = DeviceParser.parseBatteryInfo(livePm5Status)
        assertNotNull(liveBattery)
        assertEquals(100, liveBattery!!.percent)
        assertEquals(4180, liveBattery.voltageMv)
        assertEquals(28.3, liveBattery.tempC!!, 0.01)
        assertEquals(7, liveBattery.currentMa)
        assertEquals(ChargingState.DISCHARGING, liveBattery.chargingState)
        assertEquals(472, liveBattery.remainingMah)
        assertEquals(472, liveBattery.fullChargeMah)
        assertEquals(94, liveBattery.healthPercent)
    }

    @Test
    fun returnsNullBatteryWhenHardwareHasNoChargerTelemetry() {
        val status = """
            [#] Memory
            [#]   BIGBUF_SIZE............. 40000
            [#]   Available memory........ 295936 bytes
        """.trimIndent()
        assertNull(DeviceParser.parseBatteryInfo(status))
    }

    @Test
    fun parsesHfSearchMifareClassicWithWeakPrngAndMagic() {
        val raw = """
            [+]  UID: A1 B2 C3 D4
            [+] ATQA: 00 04
            [+]  SAK: 08 [2]
            [+] Possible types: MIFARE Classic 1K
            [+] Prng detection: WEAK
            [+] Magic capabilities... Gen2 / CUID
        """.trimIndent()

        val parsed = SearchParser.parseHfSearch(raw)
        assertTrue(parsed.ok)
        val data = parsed.data!!
        assertEquals(Band.HF, data.band)
        assertEquals(CardProtocol.MFC, data.protocol)
        assertEquals("A1 B2 C3 D4", data.uid)
        assertEquals("00 04", data.atqa)
        assertEquals("08", data.sak)
        assertEquals("1K", data.sizeLabel)
        assertEquals(PrngStrength.WEAK, data.prng)
        assertEquals("Gen2 / CUID", data.magicType)
    }

    @Test
    fun parsesHfSearchCalypso() {
        val raw = """
            [+] PUPI: 12 34 56 78
            [+] Chip: Calypso CD21
        """.trimIndent()
        val parsed = SearchParser.parseHfSearch(raw)
        assertTrue(parsed.ok)
        assertEquals(CardProtocol.CALYPSO, parsed.data!!.protocol)
        assertEquals("12 34 56 78", parsed.data!!.uid)
    }

    @Test
    fun parsesLfSearchHidAndEm410xAndT5577() {
        val hid = """
            [+] [H10301 ] HID Prox TAG ID: 2004263F88 (26-bit) FC: 118 CN: 16260 Raw: 0000002004263F88
            [+] Valid HID Prox ID found!
        """.trimIndent()
        val parsedHid = SearchParser.parseLfSearch(hid)
        assertTrue(parsedHid.ok)
        assertEquals(CardProtocol.HID, parsedHid.data!!.protocol)
        assertEquals("2004263F88", parsedHid.data!!.uid)
        assertEquals("118", parsedHid.data!!.fc)
        assertEquals("16260", parsedHid.data!!.cn)

        val em = "[+] EM 410x ID 0F0368568B\n[+] Valid EM410x ID found!"
        val parsedEm = SearchParser.parseLfSearch(em)
        assertTrue(parsedEm.ok)
        assertEquals(CardProtocol.EM410X, parsedEm.data!!.protocol)
        assertEquals("0F0368568B", parsedEm.data!!.uid)

        val t55 = "[-] No known 125/134 kHz tags found!\n[+] Chipset detection: T55xx"
        val parsedT55 = SearchParser.parseLfSearch(t55)
        assertTrue(parsedT55.ok)
        assertEquals(CardProtocol.T5577, parsedT55.data!!.protocol)

        val empty = "[-] No known 125/134 kHz tags found!"
        assertFalse(SearchParser.parseLfSearch(empty).ok)
    }
}
