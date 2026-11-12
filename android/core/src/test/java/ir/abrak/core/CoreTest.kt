package ir.abrak.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64

/** Vectors produced by server/cmd/abrakctl and a reference BSDIFF40 writer. */
class CoreTest {
    private val pub = Signed.decodeKey("e8iVNzlByG8vArrfotYH0BvNBMqfe0lOFGAoS9S7qUs=")!!
    private val discovery = """{"payload": "eyJ2IjoxLCJpc3N1ZWRfYXQiOjE3OTQ0NzMzMTgsInNlcnZlcnMiOlt7InVybCI6Imh0dHBzOi8vNS42LjcuODo4NDQzIiwicGluIjoic2hhMjU2L0FBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUE9In1dfQ==", "sig": "z7sAE4Zhj1OjiJUPDMP67HI3j0HiNeu+gBZZcKIuTEd0hMTrc82+JrCIK+ilFlQr2sRGkp2crJuNboWMXA2RBA==", "key_id": "43a17d8cdeef80b8"}"""

    @Test
    fun verifiesGoSignedDiscovery() {
        val payload = AbrakJson.decodeFromString(DiscoveryPayload.serializer(), Signed.verifyJson(discovery, listOf(pub)))
        assertEquals(1, payload.v)
        assertEquals("https://5.6.7.8:8443", payload.servers.single().url)
    }

    @Test
    fun rejectsTamperedOrWrongKey() {
        val tampered = discovery.replace("NS42LjcuODo4NDQz", "OS45LjkuOTo4NDQz")
        try {
            Signed.verifyJson(tampered, listOf(pub)); fail("tampered payload accepted")
        } catch (e: SignatureException) { }
        val other = ByteArray(32) { 7 }
        try {
            Signed.verifyJson(discovery, listOf(other)); fail("wrong key accepted")
        } catch (e: Exception) { }
    }

    @Test
    fun bspatchReproducesNewFile() {
        val d = Base64.getDecoder()
        val old = d.decode("aGVsbG8gd29ybGQsIHRoaXMgaXMgdGhlIE9MRCBmaWxlIGNvbnRlbnQgb2YgYWJyYWsuaGVsbG8gd29ybGQsIHRoaXMgaXMgdGhlIE9MRCBmaWxlIGNvbnRlbnQgb2YgYWJyYWsuaGVsbG8gd29ybGQsIHRoaXMgaXMgdGhlIE9MRCBmaWxlIGNvbnRlbnQgb2YgYWJyYWsu")
        val new = d.decode("aGVsbG8gV09STEQsIHRoaXMgaXMgdGhlIE5FVyBmaWxlIGNvbnRlbnQgb2YgYWJyYWshaGVsbG8gV09STEQsIHRoaXMgaXMgdGhlIE5FVyBmaWxlIGNvbnRlbnQgb2YgYWJyYWshaGVsbG8gV09STEQsIHRoaXMgaXMgdGhlIE5FVyBmaWxlIGNvbnRlbnQgb2YgYWJyYWshIHBsdXMgZXh0cmEgdGFpbA==")
        val patch = d.decode("QlNESUZGNDAvAAAAAAAAAD0AAAAAAAAAqQAAAAAAAABCWmg5MUFZJlNZdYU8dQAACWBAWgAAEEAAoAAhKGEIYBOoMhL4u5IpwoSDrCnjqEJaaDkxQVkmU1n3yu75AAABYAHwMBgAQAAIIKAAMQDTTQIpGhiUT6WCVGmELdIebMcfi7kinChIe+V3fIBCWmg5MUFZJlNZ0dD9ygAAARGAYAAzLN5AIAAiIzSGm0mhTAATRzAeDulDFUNBNHzWb+LuSKcKEho6H7lA")
        assertArrayEquals(new, BsPatch.apply(old, patch))
    }

    @Test
    fun bspatchRejectsGarbage() {
        try {
            BsPatch.apply(ByteArray(10), ByteArray(40)); fail("garbage accepted")
        } catch (e: java.io.IOException) { }
    }

    @Test
    fun offtinSignMagnitude() {
        val b = byteArrayOf(5, 0, 0, 0, 0, 0, 0, 0x80.toByte())
        assertEquals(-5L, BsPatch.offtin(b, 0))
    }

    @Test
    fun persianFormatting() {
        assertEquals("۱:۴۵", Fa.clock(105))
        assertEquals("۱ ساعت و ۴۵ دقیقه", Fa.duration(105))
        assertEquals("123456", Fa.toLatinDigits("۱۲۳٤٥٦"))
        assertEquals(Triple(1405, 8, 21), Fa.toJalali(2026, 11, 12))
        assertEquals(Triple(1403, 1, 1), Fa.toJalali(2024, 3, 20))
        assertEquals("پنجشنبه ۲۱ آبان", Fa.dateTitle(java.time.LocalDate.of(2026, 11, 12)))
    }

    @Test
    fun policyParsesServerJson() {
        val json = """{"version":3,"child_name":"آرین","timezone":"Asia/Tehran","date":"2026-11-12","today_extra_min":30,
          "server_time":1,"unknown_new_field":true,"rules":{"daily_limit_min":180,"schedules":[{"name":"خواب","kind":"sleep",
          "days":null,"start":"22:00","end":"07:00"}],"apps":[{"package":"com.google.android.youtube","mode":"limit","limit_min":60}],
          "locked":false,"internet_blocked":false,"approve_new_apps":true,"block_vpn_apps":true}}"""
        val p = AbrakJson.decodeFromString(Policy.serializer(), json)
        assertEquals(30, p.todayExtraMin)
        assertTrue(p.rules.schedules.single().days.isEmpty())
        assertEquals(60, p.rules.apps.single().limitMin)
    }
}
