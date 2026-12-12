package app.firelens.remoteconfig

import app.firelens.feature.remoteconfig.JsonCheck
import app.firelens.feature.remoteconfig.JsonTools
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class JsonToolsTest {
    @Test
    fun acceptsValidJson() {
        assertIs<JsonCheck.Valid>(JsonTools.validate("""{"a": [1, true, null, "x"], "b": {"c": -1.5e3}}"""))
        assertIs<JsonCheck.Valid>(JsonTools.validate("[]"))
    }

    @Test
    fun reportsLineAndColumnOfErrors() {
        val result = assertIs<JsonCheck.Invalid>(JsonTools.validate("{\n  \"a\": 1,\n  \"b\": \n}"))
        assertEquals(4, result.line, result.display)
        assertTrue(result.display.startsWith("Line 4"))
    }

    @Test
    fun rejectsTrailingGarbageAndUnquotedKeys() {
        assertIs<JsonCheck.Invalid>(JsonTools.validate("""{"a": 1} x"""))
        assertIs<JsonCheck.Invalid>(JsonTools.validate("""{a: 1}"""))
        assertIs<JsonCheck.Invalid>(JsonTools.validate(""))
    }

    @Test
    fun formatAndMinifyRoundTrip() {
        val text = """{"name":"x","items":[1,2,{"deep":true}]}"""
        val pretty = JsonTools.format(text)
        assertTrue('\n' in pretty)
        assertEquals(JsonTools.minify(text), JsonTools.minify(pretty))
        assertFailsWith<IllegalArgumentException> { JsonTools.format("{") }
    }
}
