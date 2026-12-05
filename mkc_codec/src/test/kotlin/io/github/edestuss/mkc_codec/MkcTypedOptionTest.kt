package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import org.junit.Test
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class MkcTypedOptionTest {
    @Test
    fun `raw and utf8 string options round trip`() {
        val response = CodecTestFixtures.response(payload = byteArrayOf(), options = emptyList())
        val raw = byteArrayOf(0, 1, 0x7F, 0x80.toByte(), 0xFF.toByte())
        response.setOptionRaw("raw", raw)
        response.setOptionString("text", "Привет, MMA 🚀")

        raw[0] = 99
        assertContentEquals(byteArrayOf(0, 1, 0x7F, 0x80.toByte(), 0xFF.toByte()), response.getOptionRaw("raw"))
        assertEquals("Привет, MMA 🚀", response.getOptionString("text"))
        assertNull(response.getOptionRaw("missing"))
        assertNull(response.getOptionString("missing"))
    }

    @Test
    fun `boolean options accept only one byte zero or one`() {
        val response = CodecTestFixtures.response(payload = byteArrayOf(), options = emptyList())
        response.setOptionBoolean("false", false)
        response.setOptionBoolean("true", true)
        response.setOptionRaw("bad-value", byteArrayOf(2))
        response.setOptionRaw("bad-size", byteArrayOf(1, 0))

        assertEquals(false, response.getOptionBoolean("false"))
        assertEquals(true, response.getOptionBoolean("true"))
        assertNull(response.getOptionBoolean("bad-value"))
        assertNull(response.getOptionBoolean("bad-size"))
        assertNull(response.getOptionBoolean("missing"))
    }

    @Test
    fun `all signed and unsigned integer options preserve big endian values`() {
        val response = CodecTestFixtures.response(payload = byteArrayOf(), options = emptyList())
        response.setOptionByte("i8", Byte.MIN_VALUE)
        response.setOptionUByte("u8", UByte.MAX_VALUE)
        response.setOptionShort("i16", Short.MIN_VALUE)
        response.setOptionUShort("u16", UShort.MAX_VALUE)
        response.setOptionInt("i32", Int.MIN_VALUE)
        response.setOptionUInt("u32", UInt.MAX_VALUE)
        response.setOptionLong("i64", Long.MIN_VALUE)
        response.setOptionULong("u64", ULong.MAX_VALUE)

        assertEquals(Byte.MIN_VALUE, response.getOptionByte("i8"))
        assertEquals(UByte.MAX_VALUE, response.getOptionUByte("u8"))
        assertEquals(Short.MIN_VALUE, response.getOptionShort("i16"))
        assertEquals(UShort.MAX_VALUE, response.getOptionUShort("u16"))
        assertEquals(Int.MIN_VALUE, response.getOptionInt("i32"))
        assertEquals(UInt.MAX_VALUE, response.getOptionUInt("u32"))
        assertEquals(Long.MIN_VALUE, response.getOptionLong("i64"))
        assertEquals(ULong.MAX_VALUE, response.getOptionULong("u64"))
    }

    @Test
    fun `numeric typed options interpret wire bytes as big endian`() {
        val request = Request.create(
            opcode = RequestOpcode.Once,
            version = 1u,
            reqId = 1u,
            route = byteArrayOf(),
            options = listOf(
                MkcOption("u16".encodeToByteArray(), byteArrayOf(0x12, 0x34)),
                MkcOption("i32".encodeToByteArray(), byteArrayOf(0x01, 0x02, 0x03, 0x04)),
                MkcOption("i64".encodeToByteArray(), byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08)),
            ),
        )

        assertEquals(0x1234u.toUShort(), request.getOptionUShort("u16"))
        assertEquals(0x01020304, request.getOptionInt("i32"))
        assertEquals(0x0102030405060708L, request.getOptionLong("i64"))
    }

    @Test
    fun `floating point options preserve normal values and signed zero`() {
        val response = CodecTestFixtures.response(payload = byteArrayOf(), options = emptyList())
        response.setOptionFloat("float", -123.5f)
        response.setOptionDouble("double", 98765.125)
        response.setOptionFloat("negative-zero", -0.0f)

        assertEquals(-123.5f, response.getOptionFloat("float"))
        assertEquals(98765.125, response.getOptionDouble("double"))
        assertEquals((-0.0f).toBits(), response.getOptionFloat("negative-zero")?.toBits())
    }

    @Test
    fun `signed and unsigned 128 bit boundaries round trip`() {
        val two = BigInteger.valueOf(2)
        val signedMin = two.pow(127).negate()
        val signedMax = two.pow(127).subtract(BigInteger.ONE)
        val unsignedMax = two.pow(128).subtract(BigInteger.ONE)
        val response = CodecTestFixtures.response(payload = byteArrayOf(), options = emptyList())

        response.setOptionInt128("i128-min", signedMin)
        response.setOptionInt128("i128-max", signedMax)
        response.setOptionUInt128("u128-zero", BigInteger.ZERO)
        response.setOptionUInt128("u128-max", unsignedMax)

        assertEquals(signedMin, response.getOptionInt128("i128-min"))
        assertEquals(signedMax, response.getOptionInt128("i128-max"))
        assertEquals(BigInteger.ZERO, response.getOptionUInt128("u128-zero"))
        assertEquals(unsignedMax, response.getOptionUInt128("u128-max"))
    }

    @Test
    fun `128 bit setters reject values outside their domains`() {
        val two = BigInteger.valueOf(2)
        val signedMin = two.pow(127).negate()
        val signedMax = two.pow(127).subtract(BigInteger.ONE)
        val unsignedMax = two.pow(128).subtract(BigInteger.ONE)
        val response = CodecTestFixtures.response(payload = byteArrayOf(), options = emptyList())

        assertFailsWith<IllegalArgumentException> { response.setOptionInt128("below", signedMin.subtract(BigInteger.ONE)) }
        assertFailsWith<IllegalArgumentException> { response.setOptionInt128("above", signedMax.add(BigInteger.ONE)) }
        assertFailsWith<IllegalArgumentException> { response.setOptionUInt128("negative", BigInteger.valueOf(-1)) }
        assertFailsWith<IllegalArgumentException> { response.setOptionUInt128("above", unsignedMax.add(BigInteger.ONE)) }
    }

    @Test
    fun `wrong numeric widths and invalid utf8 return null`() {
        val response = CodecTestFixtures.response(payload = byteArrayOf(), options = emptyList())
        response.setOptionRaw("short-int", byteArrayOf(1, 2, 3))
        response.setOptionRaw("short-long", byteArrayOf(1, 2, 3, 4))
        response.setOptionRaw("bad-utf8", byteArrayOf(0xC3.toByte(), 0x28))
        response.setOptionRaw("bad-i128", ByteArray(15))

        assertNull(response.getOptionInt("short-int"))
        assertNull(response.getOptionLong("short-long"))
        assertNull(response.getOptionString("bad-utf8"))
        assertNull(response.getOptionInt128("bad-i128"))
        assertNull(response.getOptionUInt128("bad-i128"))
    }

    @Test
    fun `request has the same typed option decoding behavior`() {
        val response = CodecTestFixtures.response(payload = byteArrayOf(), options = emptyList())
        response.setOptionBoolean("enabled", true)
        response.setOptionInt("counter", -123456)
        response.setOptionString("name", "MMA Client")
        response.setOptionDouble("ratio", 0.125)

        val request = Request.create(
            opcode = RequestOpcode.Once,
            version = 1u,
            reqId = 9u,
            route = "ECHO".encodeToByteArray(),
            options = response.options,
        )

        assertEquals(true, request.getOptionBoolean("enabled"))
        assertEquals(-123456, request.getOptionInt("counter"))
        assertEquals("MMA Client", request.getOptionString("name"))
        assertEquals(0.125, request.getOptionDouble("ratio"))
    }

    @Test
    fun `setting an existing response option replaces its value without adding a duplicate`() {
        val response = CodecTestFixtures.response(
            payload = byteArrayOf(),
            options = listOf(
                MkcOption("key".encodeToByteArray(), "old".encodeToByteArray()),
                MkcOption("other".encodeToByteArray(), byteArrayOf(1)),
            ),
        )

        response.setOptionString("key", "new")

        assertEquals(2, response.options.size)
        assertEquals("new", response.getOptionString("key"))
    }

    @Test
    fun `raw getter returns a defensive copy`() {
        val response = CodecTestFixtures.response(
            payload = byteArrayOf(),
            options = listOf(MkcOption("key".encodeToByteArray(), byteArrayOf(1, 2, 3))),
        )
        val copy = response.getOptionRaw("key")!!
        copy[0] = 99
        assertContentEquals(byteArrayOf(1, 2, 3), response.getOptionRaw("key"))
    }

    @Test
    fun `duplicate option lookup returns the first matching entry`() {
        val request = Request.create(
            opcode = RequestOpcode.Once,
            version = 1u,
            reqId = 1u,
            route = byteArrayOf(),
            options = listOf(
                MkcOption("same".encodeToByteArray(), "first".encodeToByteArray()),
                MkcOption("same".encodeToByteArray(), "second".encodeToByteArray()),
            ),
        )
        assertEquals("first", request.getOptionString("same"))
    }

    @Test
    fun `MkcOption equality compares byte content`() {
        val first = MkcOption(byteArrayOf(1, 2), byteArrayOf(3, 4))
        val equal = MkcOption(byteArrayOf(1, 2), byteArrayOf(3, 4))
        val different = MkcOption(byteArrayOf(1, 2), byteArrayOf(3, 5))

        assertEquals(first, equal)
        assertEquals(first.hashCode(), equal.hashCode())
        assertNotEquals(first, different)
    }
}
