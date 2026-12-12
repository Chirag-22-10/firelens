package app.firelens.feature.remoteconfig

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

sealed interface JsonCheck {
    data object Valid : JsonCheck
    data class Invalid(val message: String, val line: Int, val column: Int, val offset: Int) : JsonCheck {
        val display: String get() = "Line $line, column $column: $message"
    }
}

enum class JsonTokenType { BRACE, KEY, STRING, NUMBER, LITERAL, PUNCTUATION }

data class JsonToken(val start: Int, val end: Int, val type: JsonTokenType)

/** JSON validation (with precise line/column errors), formatting and tokenizing for highlighting. */
object JsonTools {
    private val parser = Json { isLenient = false }

    fun validate(text: String): JsonCheck = try {
        Validator(text).run()
        JsonCheck.Valid
    } catch (e: JsonSyntax) {
        val (line, col) = lineCol(text, e.offset)
        JsonCheck.Invalid(e.message ?: "Invalid JSON", line, col, e.offset)
    }

    /** Pretty-prints JSON with [indent] spaces. Throws [IllegalArgumentException] if invalid. */
    fun format(text: String, indent: Int = 2): String {
        val check = validate(text)
        require(check is JsonCheck.Valid) { (check as JsonCheck.Invalid).display }
        val sb = StringBuilder()
        write(parser.parseToJsonElement(text), sb, 0, " ".repeat(indent))
        return sb.toString()
    }

    fun minify(text: String): String {
        val check = validate(text)
        require(check is JsonCheck.Valid) { (check as JsonCheck.Invalid).display }
        return parser.parseToJsonElement(text).toString()
    }

    fun prettyPrint(element: JsonElement, indent: Int = 2): String = StringBuilder().also { write(element, it, 0, " ".repeat(indent)) }.toString()

    private fun write(el: JsonElement, sb: StringBuilder, depth: Int, unit: String) {
        when (el) {
            is JsonObject -> {
                if (el.isEmpty()) { sb.append("{}"); return }
                sb.append("{\n")
                el.entries.forEachIndexed { i, (k, v) ->
                    repeat(depth + 1) { sb.append(unit) }
                    sb.append(JsonPrimitive(k).toString()).append(": ")
                    write(v, sb, depth + 1, unit)
                    if (i < el.size - 1) sb.append(',')
                    sb.append('\n')
                }
                repeat(depth) { sb.append(unit) }
                sb.append('}')
            }
            is JsonArray -> {
                if (el.isEmpty()) { sb.append("[]"); return }
                sb.append("[\n")
                el.forEachIndexed { i, v ->
                    repeat(depth + 1) { sb.append(unit) }
                    write(v, sb, depth + 1, unit)
                    if (i < el.size - 1) sb.append(',')
                    sb.append('\n')
                }
                repeat(depth) { sb.append(unit) }
                sb.append(']')
            }
            JsonNull -> sb.append("null")
            is JsonPrimitive -> sb.append(el.toString())
        }
    }

    /** Fast lexical tokenizer for syntax highlighting; tolerant of invalid input. */
    fun tokenize(text: String): List<JsonToken> {
        val tokens = ArrayList<JsonToken>()
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                c == '"' -> {
                    val start = i
                    i++
                    while (i < n && text[i] != '"' && text[i] != '\n') {
                        if (text[i] == '\\') i++
                        i++
                    }
                    if (i < n && text[i] == '"') i++
                    var j = i
                    while (j < n && (text[j] == ' ' || text[j] == '\t')) j++
                    val isKey = j < n && text[j] == ':'
                    tokens += JsonToken(start, i.coerceAtMost(n), if (isKey) JsonTokenType.KEY else JsonTokenType.STRING)
                }
                c == '-' || c.isDigit() -> {
                    val start = i
                    i++
                    while (i < n && (text[i].isDigit() || text[i] in ".eE+-")) i++
                    tokens += JsonToken(start, i, JsonTokenType.NUMBER)
                }
                c.isLetter() -> {
                    val start = i
                    while (i < n && text[i].isLetter()) i++
                    tokens += JsonToken(start, i, JsonTokenType.LITERAL)
                }
                c in "{}[]" -> { tokens += JsonToken(i, i + 1, JsonTokenType.BRACE); i++ }
                c == ':' || c == ',' -> { tokens += JsonToken(i, i + 1, JsonTokenType.PUNCTUATION); i++ }
                else -> i++
            }
        }
        return tokens
    }

    fun lineCol(text: String, offset: Int): Pair<Int, Int> {
        var line = 1
        var col = 1
        for (k in 0 until offset.coerceAtMost(text.length)) {
            if (text[k] == '\n') { line++; col = 1 } else col++
        }
        return line to col
    }

    private class JsonSyntax(message: String, val offset: Int) : Exception(message)

    /** Strict RFC 8259 recursive-descent validator. */
    private class Validator(val s: String) {
        var i = 0
        var depth = 0

        fun run() {
            ws()
            if (i >= s.length) fail("Empty input; expected a JSON value")
            value()
            ws()
            if (i < s.length) fail("Unexpected '${s[i]}' after the end of the JSON value")
        }

        fun fail(msg: String): Nothing = throw JsonSyntax(msg, i)

        fun ws() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t')) i++
        }

        fun value() {
            if (i >= s.length) fail("Unexpected end of input; expected a value")
            when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true")
                'f' -> lit("false")
                'n' -> lit("null")
                else -> if (c == '-' || c.isDigit()) num() else fail("Unexpected character '$c'; expected a value")
            }
        }

        fun obj() {
            if (++depth > 512) fail("Nesting is too deep")
            i++
            ws()
            if (i < s.length && s[i] == '}') { i++; depth--; return }
            while (true) {
                ws()
                if (i >= s.length || s[i] != '"') fail("Expected a string key in double quotes")
                str()
                ws()
                if (i >= s.length || s[i] != ':') fail("Expected ':' after object key")
                i++
                ws()
                value()
                ws()
                if (i >= s.length) fail("Unexpected end of input; expected ',' or '}'")
                when (s[i]) {
                    ',' -> {
                        i++
                        ws()
                        if (i < s.length && s[i] == '}') fail("Trailing comma is not allowed")
                    }
                    '}' -> { i++; depth--; return }
                    else -> fail("Expected ',' or '}' but found '${s[i]}'")
                }
            }
        }

        fun arr() {
            if (++depth > 512) fail("Nesting is too deep")
            i++
            ws()
            if (i < s.length && s[i] == ']') { i++; depth--; return }
            while (true) {
                ws()
                value()
                ws()
                if (i >= s.length) fail("Unexpected end of input; expected ',' or ']'")
                when (s[i]) {
                    ',' -> {
                        i++
                        ws()
                        if (i < s.length && s[i] == ']') fail("Trailing comma is not allowed")
                    }
                    ']' -> { i++; depth--; return }
                    else -> fail("Expected ',' or ']' but found '${s[i]}'")
                }
            }
        }

        fun str() {
            i++
            while (true) {
                if (i >= s.length) fail("Unterminated string")
                val c = s[i]
                when {
                    c == '"' -> { i++; return }
                    c == '\\' -> {
                        i++
                        if (i >= s.length) fail("Unterminated escape sequence")
                        when (s[i]) {
                            '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> i++
                            'u' -> {
                                i++
                                repeat(4) {
                                    if (i >= s.length || !s[i].isHex()) fail("Invalid \\u escape; expected 4 hex digits")
                                    i++
                                }
                            }
                            else -> fail("Invalid escape '\\${s[i]}'")
                        }
                    }
                    c < ' ' -> fail("Control characters must be escaped inside strings")
                    else -> i++
                }
            }
        }

        fun num() {
            if (s[i] == '-') i++
            if (i >= s.length) fail("Incomplete number")
            if (s[i] == '0') {
                i++
            } else if (s[i] in '1'..'9') {
                while (i < s.length && s[i].isDigit()) i++
            } else fail("Invalid number")
            if (i < s.length && s[i] == '.') {
                i++
                if (i >= s.length || !s[i].isDigit()) fail("Expected digits after decimal point")
                while (i < s.length && s[i].isDigit()) i++
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                if (i >= s.length || !s[i].isDigit()) fail("Expected exponent digits")
                while (i < s.length && s[i].isDigit()) i++
            }
        }

        fun lit(word: String) {
            if (!s.startsWith(word, i)) fail("Unexpected token; did you mean '$word'?")
            i += word.length
        }

        fun Char.isHex() = isDigit() || this in 'a'..'f' || this in 'A'..'F'
    }
}
