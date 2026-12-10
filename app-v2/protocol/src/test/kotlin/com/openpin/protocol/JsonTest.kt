package com.openpin.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonTest {

    @Test
    fun objectRoundTrip() {
        val text = """{"v":2,"type":"hello","ok":true,"n":-3.5,"s":"a\"b"}"""
        val v = Json.parse(text)
        val back = Json.write(v)
        val again = Json.parse(back)
        assertEquals(v, again)
    }

    @Test
    fun integersAreWrittenWithoutADecimalPoint() {
        val v = Json.parse("""{"a":2,"b":2.5}""")
        assertEquals("""{"a":2,"b":2.5}""", Json.write(v))
    }

    @Test
    fun escapesAreHandled() {
        val v = Json.parse(""""a\nb\tc\u0041"""")
        assertEquals("a\nb\tcA", (v as JsonValue.Str).value)
        assertEquals("\"a\\nb\\tcA\"", Json.write(v))
    }

    @Test
    fun arraysAndNesting() {
        val v = Json.parse("""{"a":[1,2,{"b":null}]}""")
        val arr = (v as JsonValue.Obj).entries["a"]!!.asArrayOrNull()!!
        assertEquals(3, arr.items.size)
        assertTrue(arr.items[2] is JsonValue.Obj)
    }

    @Test
    fun deeplyNestedInputThrowsInsteadOfOverflowing() {
        val text = "[".repeat(100) + "]".repeat(100)
        try {
            Json.parse(text)
            throw AssertionError("expected JsonException")
        } catch (e: JsonException) {
            // expected
        }
    }

    @Test
    fun malformedInputThrows() {
        val bad = listOf(
            "", "{", "}", "[", "{\"a\"}", "{\"a\":}", "{a:1}", "[1,]",
            "{\"a\":1,}", "tru", "01x", "\"unterminated", "{} extra",
            "{\"a\":1} {\"b\":2}",
        )
        for (text in bad) {
            var threw = false
            try {
                Json.parse(text)
            } catch (e: JsonException) {
                threw = true
            }
            assertTrue("expected '$text' to be rejected", threw)
        }
    }

    @Test
    fun integralAccessor() {
        assertEquals(2L, Json.parse("2").asLongOrNull())
        assertEquals(null, Json.parse("2.5").asLongOrNull())
        assertEquals(null, Json.parse("\"2\"").asLongOrNull())
    }
}
