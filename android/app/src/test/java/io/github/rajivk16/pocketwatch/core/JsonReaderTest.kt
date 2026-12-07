package io.github.rajivk16.pocketwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonReaderTest {
    @Test fun parsesEveryValueKind() {
        val o = requireNotNull(JsonReader.parseObject("""{"s":"a\"b\\c\u00e9\n","n":-1.5e2,"t":true,"f":false,"z":null,"a":[1,{"k":[]}],"o":{}}"""))
        assertEquals("a\"b\\c\u00e9\n", o.str("s"))
        assertEquals(-150.0, requireNotNull(o.num("n")), 0.0)
        assertEquals(true, o.bool("t"))
        assertEquals(false, o.bool("f"))
        assertEquals(Json.Null, o.fields["z"])
        assertEquals(2, requireNotNull(o.arr("a")).items.size)
        assertEquals(Json.Obj(emptyMap()), o.obj("o"))
    }

    @Test fun wrongTypesReadAsAbsent() {
        val o = requireNotNull(JsonReader.parseObject("""{"n":"12","s":12,"b":"true","a":{},"o":[]}"""))
        assertNull(o.num("n"))
        assertNull(o.str("s"))
        assertNull(o.bool("b"))
        assertNull(o.arr("a"))
        assertNull(o.obj("o"))
        assertNull(o.num("missing"))
    }

    @Test fun rejectsMalformedText() {
        val bad = listOf(
            "", " ", "{", "}", "{\"a\":}", "{\"a\" 1}", "{a:1}", "[1,]", "[1 2]", "{\"a\":1,}", "tru", "nul",
            "\"open", "{\"a\":\"\\x\"}", "{\"a\":\"\\u12\"}", "{\"a\":+1}", "{\"a\":.5}", "{\"a\":1.}", "{\"a\":1e999}",
            "{\"a\":NaN}", "{\"a\":1} trailing", "{\"a\":\"line\nbreak\"}", "\u0000",
        )
        for (text in bad) assertNull(text, JsonReader.parse(text))
    }

    @Test fun boundsDepth() {
        val ok = "[".repeat(8) + "]".repeat(8)
        val tooDeep = "[".repeat(10) + "]".repeat(10)
        assertTrue(JsonReader.parse(ok) is Json.Arr)
        assertNull(JsonReader.parse(tooDeep))
        // Very deep input must not overflow the stack.
        assertNull(JsonReader.parse("[".repeat(50_000)))
    }

    @Test fun boundsInputStringsAndContainers() {
        val limits = JsonReader.Limits(maxInputChars = 1000, maxStringChars = 5, maxItems = 3)
        assertNull(JsonReader.parse("\"" + "x".repeat(2000) + "\"", limits))
        assertEquals(Json.Str("abcde"), JsonReader.parse("\"abcdefgh\"", limits))
        assertEquals(3, (JsonReader.parse("[1,2,3,4,5,6]", limits) as Json.Arr).items.size)
        assertEquals(3, (JsonReader.parse("""{"a":1,"b":2,"c":3,"d":4}""", limits) as Json.Obj).fields.size)
    }

    @Test fun quotesStringsForRequestBodies() {
        assertEquals("\"a\\\"b\\\\c\\n\\u0001\"", Json.quote("a\"b\\c\n\u0001"))
        val body = Json.objectOf("device" to "Pixel \"8\"", "nonce" to "abc")
        assertEquals("Pixel \"8\"", requireNotNull(JsonReader.parseObject(body)).str("device"))
    }
}
