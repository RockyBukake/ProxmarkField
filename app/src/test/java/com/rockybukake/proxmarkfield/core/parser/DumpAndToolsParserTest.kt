package com.rockybukake.proxmarkfield.core.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DumpAndToolsParserTest {
    @Test
    fun parsesHwTune() {
        val raw = """
            [#] LF antenna: 29.84 V - 125.00 kHz
            [#] LF antenna: 18.12 V - 134.80 kHz
            [#] LF optimal: 31.10 V - 125.00 kHz
            [+] LF antenna is OK
            [#] HF antenna: 26.40 V - 13.56 MHz
            [+] HF antenna is OK
        """.trimIndent()
        val res = TuneParser.parseHwTune(raw)
        assertTrue(res.ok)
        val info = res.data!!
        assertEquals(29.84, info.lf125v!!, 0.01)
        assertEquals(18.12, info.lf134v!!, 0.01)
        assertEquals(31.10, info.lfPeakV!!, 0.01)
        assertEquals(26.40, info.hf1356v!!, 0.01)
        assertTrue(info.lfOk)
        assertTrue(info.hfOk)

        val pm5Raw = """
            [+] 125.00 kHz ........... 19.23 V
            [+] 134.83 kHz ........... 20.25 V
            [+] 127.66 kHz optimal.... 19.46 V
            [+] LF antenna............ ok
            [+] 13.56 MHz............. 41.47 V
            [+] HF antenna ( ok )
        """.trimIndent()
        val pm5 = TuneParser.parseHwTune(pm5Raw)
        assertTrue(pm5.ok)
        val pm5Info = pm5.data!!
        assertEquals(19.23, pm5Info.lf125v!!, 0.01)
        assertEquals(20.25, pm5Info.lf134v!!, 0.01)
        assertEquals(127.66, pm5Info.lfPeakKhz!!, 0.01)
        assertEquals(19.46, pm5Info.lfPeakV!!, 0.01)
        assertEquals(41.47, pm5Info.hf1356v!!, 0.01)
        assertTrue(pm5Info.lfOk)
        assertTrue(pm5Info.hfOk)
    }

    @Test
    fun parsesBlankAndMagic() {
        val hfGen2 = """
            [+]  UID: 11 22 33 44
            [+] Possible types: MIFARE Classic 1K
            [+] Magic capabilities... Gen2 / CUID
        """.trimIndent()
        val hfParsed = BlankParser.parseHf14aInfo(hfGen2)
        assertTrue(hfParsed.ok)
        assertTrue(hfParsed.data!!.writable)
        assertEquals(MagicGen.GEN2, hfParsed.data!!.magicGen)

        val lockedT55 = """
            [+] Chip Type: T55x7
            [+] Modulation: ASK
            [+] Password: Yes
        """.trimIndent()
        val lfParsed = BlankParser.parseLfT55xxDetect(lockedT55)
        assertTrue(lfParsed.ok)
        assertFalse(lfParsed.data!!.writable)
        assertEquals(true, lfParsed.data!!.passwordProtected)
    }

    @Test
    fun parsesAutopwnAndMfkey32AndNdefAndBwm() {
        val autopwn = """
            [+] Target UID... A1B2C3D4
            [+] Card type... MIFARE Classic 1K
            [+] Sector 0 key A... FFFFFFFFFFFF (found)
            [+] Found 32 / 32 sector keys
            [+] Saved to hf-mf-A1B2C3D4-dump.json
        """.trimIndent()
        val ap = AutopwnParser.parseAutopwnOutput(autopwn)
        assertTrue(ap.ok)
        assertEquals(32, ap.data!!.keysFound)
        assertEquals(32, ap.data!!.keysTotal)
        assertEquals("hf-mf-A1B2C3D4-dump.json", ap.data!!.dumpJsonFile)
        assertTrue(ap.data!!.completed)

        val mfkey = """
            [+] UID... A1B2C3D4
            [+] Sector 3 key B : A0A1A2A3A4A5
        """.trimIndent()
        val mk = AutopwnParser.parseMfkey32Output(mfkey)
        assertTrue(mk.ok)
        assertEquals(1, mk.data!!.keys.size)
        assertEquals("A0A1A2A3A4A5", mk.data!!.keys[0].key)

        val ndef = """
            Record #1: URI - https://proxmark.org
            Type: Text
            Payload: Field Note
        """.trimIndent()
        val nd = AutopwnParser.parseNdefOutput(ndef)
        assertTrue(nd.ok)
        assertEquals(2, nd.data!!.size)
        assertEquals("https://proxmark.org", nd.data!![0].value)

        val bwm = BwmParser.parseBwmOutputs(
            info = "Chip: ESP32-C3\nUptime: 00:14:22",
            wifi = "State: Connected\nIP: 192.168.4.1",
            ble = "BLE: On\nName: PXMK5",
            idle = "Idle timeout: 15 min\nPower save: On",
        )
        assertTrue(bwm.ok)
        assertEquals("192.168.4.1", bwm.data!!.wifiIp)
        assertEquals(true, bwm.data!!.bleEnabled)
        assertEquals(900, bwm.data!!.idleTimeoutSec)
        assertEquals(true, bwm.data!!.powerSave)
    }

    @Test
    fun parsesMfcJsonDump() {
        val sampleJson = """
            {
              "FileType": "mfc v2",
              "Card": { "UID": "A1B2C3D4", "ATQA": "0004", "SAK": "08" },
              "blocks": {
                "0": "A1B2C3D4000804000102030405060708",
                "1": "00000000000000000000000000000000",
                "2": "00000000000000000000000000000000",
                "3": "FFFFFFFFFFFF78778869A0A1A2A3A4A5"
              }
            }
        """.trimIndent()
        val parsed = DumpParser.parseJsonDump(sampleJson, "hf-mf-A1B2C3D4-dump.json")
        assertTrue(parsed.ok)
        val detail = parsed.data!!
        assertEquals("A1B2C3D4", detail.uid)
        assertEquals(1, detail.sectors!!.size)
        assertEquals("FFFFFFFFFFFF", detail.sectors!![0].keyA)
        assertEquals("A0A1A2A3A4A5", detail.sectors!![0].keyB)
    }
}
