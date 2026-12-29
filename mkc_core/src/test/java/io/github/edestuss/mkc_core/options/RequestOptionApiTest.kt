package io.github.edestuss.mkc_core.commands.options

import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseHeaders
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import io.github.edestuss.mkc_core.options.OptionsBuilder
import org.junit.Test
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RequestOptionApiTest {
    private fun request() = Request.create(
        opcode = RequestOpcode.Once,
        reqId = 1u,
        route = "OPTIONS".encodeToByteArray(),
    )

    @Test
    fun requestRoundTripsSignedAndUnsignedIntegerWidths() {
        val request = request().apply {
            setOptionByte("i8", Byte.MIN_VALUE)
            setOptionUByte("u8", UByte.MAX_VALUE)
            setOptionShort("i16", Short.MIN_VALUE)
            setOptionUShort("u16", UShort.MAX_VALUE)
            setOptionInt("i32", Int.MIN_VALUE)
            setOptionUInt("u32", UInt.MAX_VALUE)
            setOptionLong("i64", Long.MIN_VALUE)
            setOptionULong("u64", ULong.MAX_VALUE)
            setOptionInt128("i128", BigInteger.ONE.shiftLeft(127).negate())
            setOptionUInt128("u128", BigInteger.ONE.shiftLeft(128).subtract(BigInteger.ONE))
        }

        assertEquals(Byte.MIN_VALUE, request.getOptionByte("i8"))
        assertEquals(UByte.MAX_VALUE, request.getOptionUByte("u8"))
        assertEquals(Short.MIN_VALUE, request.getOptionShort("i16"))
        assertEquals(UShort.MAX_VALUE, request.getOptionUShort("u16"))
        assertEquals(Int.MIN_VALUE, request.getOptionInt("i32"))
        assertEquals(UInt.MAX_VALUE, request.getOptionUInt("u32"))
        assertEquals(Long.MIN_VALUE, request.getOptionLong("i64"))
        assertEquals(ULong.MAX_VALUE, request.getOptionULong("u64"))
        assertEquals(BigInteger.ONE.shiftLeft(127).negate(), request.getOptionInt128("i128"))
        assertEquals(
            BigInteger.ONE.shiftLeft(128).subtract(BigInteger.ONE),
            request.getOptionUInt128("u128"),
        )
    }

    @Test
    fun requestRoundTripsStringBooleanFloatingPointAndRawOptions() {
        val raw = byteArrayOf(0, 1, 0x80.toByte(), 0xFF.toByte())
        val request = request().apply {
            setOptionString("text", "Привет MMA")
            setOptionBoolean("enabled", true)
            setOptionFloat("float", 12.5f)
            setOptionDouble("double", -123.125)
            setOptionRaw("raw", raw)
        }
        raw[0] = 99

        assertEquals("Привет MMA", request.getOptionString("text"))
        assertEquals(true, request.getOptionBoolean("enabled"))
        assertEquals(12.5f, request.getOptionFloat("float"))
        assertEquals(-123.125, request.getOptionDouble("double"))
        assertContentEquals(
            byteArrayOf(0, 1, 0x80.toByte(), 0xFF.toByte()),
            request.getOptionRaw("raw")!!
        )
    }

    @Test
    fun replacingAnOptionDoesNotCreateDuplicateKeysAndRawReadsAreDefensive() {
        val request = request().apply {
            setOptionString("token", "old")
            setOptionString("token", "new")
        }

        assertEquals(1, request.options.size)
        assertEquals("new", request.getOptionString("token"))

        val returned = request.getOptionRaw("token")!!
        returned[0] = 0
        assertEquals("new", request.getOptionString("token"))
    }

    @Test
    fun malformedOrWrongSizedOptionsReturnNullInsteadOfCoercing() {
        val request = request().apply {
            setOptionRaw("bad-bool", byteArrayOf(2))
            setOptionRaw("long-bool", byteArrayOf(1, 0))
            setOptionRaw("short-int", byteArrayOf(1, 2, 3))
            setOptionRaw("bad-utf8", byteArrayOf(0xC3.toByte(), 0x28))
        }

        assertNull(request.getOptionBoolean("bad-bool"))
        assertNull(request.getOptionBoolean("long-bool"))
        assertNull(request.getOptionInt("short-int"))
        assertNull(request.getOptionString("bad-utf8"))
        assertNull(request.getOptionString("missing"))
    }

    @Test
    fun signedAndUnsigned128BitSettersRejectOutOfRangeValues() {
        val request = request()
        val signedOverflow = BigInteger.ONE.shiftLeft(127)
        val unsignedOverflow = BigInteger.ONE.shiftLeft(128)

        assertFailsWith<IllegalArgumentException> {
            request.setOptionInt128("signed-overflow", signedOverflow)
        }
        assertFailsWith<IllegalArgumentException> {
            request.setOptionUInt128("negative-unsigned", BigInteger.ONE.negate())
        }
        assertFailsWith<IllegalArgumentException> {
            request.setOptionUInt128("unsigned-overflow", unsignedOverflow)
        }
    }

    @Test
    fun optionsBuilderProducesIndependentOptionListAndTypedValues() {
        val input = byteArrayOf(4, 5)
        val builder = OptionsBuilder()
            .setOptionString("name", "mkc")
            .setOptionUInt("count", 0xFEDCBA98u)
            .setOptionRaw("bytes", input)
        input[0] = 0

        val built = builder.build()
        assertEquals("mkc", MkcOptionAccess.string(built, "name"))
        assertEquals(
            0xFEDCBA98u,
            java.nio.ByteBuffer.wrap(MkcOptionAccess.raw(built, "count")!!).int.toUInt()
        )
        assertContentEquals(byteArrayOf(4, 5), MkcOptionAccess.raw(built, "bytes")!!)
        assertFalse(built === builder.options)
    }

    @Test
    fun responseOptionAccessUsesTheSameTypedEncoding() {
        val response = Response(
            headers = ResponseHeaders(ResponseOpcode.Ok, 2u, 42u),
        ).apply {
            setOptionString("status", "accepted")
            setOptionUInt("count", 65535u)
        }

        assertEquals("accepted", response.getOptionString("status"))
        assertEquals(65535u, response.getOptionUInt("count"))
        assertTrue(response.getOptionRaw("status")!!.isNotEmpty())
    }
}
