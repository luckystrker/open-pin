package com.openpin.protocol

/**
 * Minimal JSON reader/writer for the control envelopes.
 *
 * The protocol module deliberately has no third-party dependency: it has to be
 * unit-testable on a plain JVM, and the Android platform already ships its own
 * `org.json`, so pulling a second implementation in would only create a
 * duplicate-class problem at dex time. The parser is strict (RFC 8259) so a
 * malformed envelope is rejected rather than half-read.
 */
sealed class JsonValue {

    object Null : JsonValue()

    data class Bool(val value: Boolean) : JsonValue()

    data class Num(val value: Double) : JsonValue()

    data class Str(val value: String) : JsonValue()

    data class Arr(val items: List<JsonValue>) : JsonValue()

    data class Obj(val entries: Map<String, JsonValue>) : JsonValue()

    /** Integral accessor; null when the value is not a number or not integral. */
    fun asLongOrNull(): Long? {
        val v = (this as? Num)?.value ?: return null
        if (v.isNaN() || v.isInfinite()) return null
        if (v != Math.rint(v)) return null
        if (v < Long.MIN_VALUE.toDouble() || v > Long.MAX_VALUE.toDouble()) return null
        return v.toLong()
    }

    fun asStringOrNull(): String? = (this as? Str)?.value

    fun asBoolOrNull(): Boolean? = (this as? Bool)?.value

    fun asObjectOrNull(): Obj? = this as? Obj

    fun asArrayOrNull(): Arr? = this as? Arr
}

class JsonException(message: String) : Exception(message)

object Json {

    fun parse(text: String): JsonValue {
        val p = Parser(text)
        p.skipWs()
        val v = p.value()
        p.skipWs()
        if (!p.atEnd()) {
            throw JsonException("trailing content at offset ${p.pos}")
        }
        return v
    }

    fun write(value: JsonValue): String {
        val sb = StringBuilder()
        writeTo(value, sb)
        return sb.toString()
    }

    private fun writeTo(value: JsonValue, sb: StringBuilder) {
        when (value) {
            is JsonValue.Null -> sb.append("null")
            is JsonValue.Bool -> sb.append(if (value.value) "true" else "false")
            is JsonValue.Num -> sb.append(formatNumber(value.value))
            is JsonValue.Str -> writeString(value.value, sb)
            is JsonValue.Arr -> {
                sb.append('[')
                value.items.forEachIndexed { i, item ->
                    if (i > 0) sb.append(',')
                    writeTo(item, sb)
                }
                sb.append(']')
            }
            is JsonValue.Obj -> {
                sb.append('{')
                var first = true
                for ((k, v) in value.entries) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(k, sb)
                    sb.append(':')
                    writeTo(v, sb)
                }
                sb.append('}')
            }
        }
    }

    /** Integers are written without a decimal point, like the firmware does. */
    private fun formatNumber(v: Double): String {
        if (v == Math.rint(v) && !v.isInfinite() && Math.abs(v) < 1e15) {
            return v.toLong().toString()
        }
        return v.toString()
    }

    private fun writeString(s: String, sb: StringBuilder) {
        sb.append('"')
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c == '\b' -> sb.append("\\b")
                c == '\u000C' -> sb.append("\\f")
                c < ' ' -> sb.append("\\u").append(
                    c.code.toString(16).padStart(4, '0')
                )
                else -> sb.append(c)
            }
        }
        sb.append('"')
    }

    private class Parser(private val s: String) {
        var pos = 0
        private var depth = 0

        private companion object {
            const val MAX_DEPTH = 64
        }

        fun atEnd(): Boolean = pos >= s.length

        fun skipWs() {
            while (pos < s.length) {
                when (s[pos]) {
                    ' ', '\t', '\n', '\r' -> pos++
                    else -> return
                }
            }
        }

        fun value(): JsonValue {
            if (atEnd()) throw JsonException("unexpected end of input")
            return when (val c = s[pos]) {
                '{' -> nested { obj() }
                '[' -> nested { arr() }
                '"' -> JsonValue.Str(string())
                't' -> literal("true", JsonValue.Bool(true))
                'f' -> literal("false", JsonValue.Bool(false))
                'n' -> literal("null", JsonValue.Null)
                else -> if (c == '-' || c in '0'..'9') number() else {
                    throw JsonException("unexpected character '$c' at offset $pos")
                }
            }
        }

        private fun nested(block: () -> JsonValue): JsonValue {
            if (depth >= MAX_DEPTH) throw JsonException("JSON nesting is too deep")
            depth++
            return try {
                block()
            } finally {
                depth--
            }
        }

        private fun literal(word: String, v: JsonValue): JsonValue {
            if (!s.startsWith(word, pos)) {
                throw JsonException("bad literal at offset $pos")
            }
            pos += word.length
            return v
        }

        private fun obj(): JsonValue {
            expect('{')
            val map = LinkedHashMap<String, JsonValue>()
            skipWs()
            if (peek() == '}') {
                pos++
                return JsonValue.Obj(map)
            }
            while (true) {
                skipWs()
                if (peek() != '"') throw JsonException("object key expected at $pos")
                val k = string()
                skipWs()
                expect(':')
                skipWs()
                map[k] = value()
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return JsonValue.Obj(map)
                    }
                    else -> throw JsonException("',' or '}' expected at $pos")
                }
            }
        }

        private fun arr(): JsonValue {
            expect('[')
            val items = ArrayList<JsonValue>()
            skipWs()
            if (peek() == ']') {
                pos++
                return JsonValue.Arr(items)
            }
            while (true) {
                skipWs()
                items.add(value())
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return JsonValue.Arr(items)
                    }
                    else -> throw JsonException("',' or ']' expected at $pos")
                }
            }
        }

        private fun number(): JsonValue {
            val start = pos
            if (peek() == '-') pos++
            while (pos < s.length && s[pos] in '0'..'9') pos++
            if (pos < s.length && s[pos] == '.') {
                pos++
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            val text = s.substring(start, pos)
            val v = text.toDoubleOrNull()
                ?: throw JsonException("bad number '$text' at offset $start")
            return JsonValue.Num(v)
        }

        private fun string(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                if (atEnd()) throw JsonException("unterminated string")
                when (val c = s[pos++]) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (atEnd()) throw JsonException("unterminated escape")
                        when (val e = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) {
                                    throw JsonException("bad unicode escape")
                                }
                                val hex = s.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw JsonException("bad unicode escape '$hex'")
                                pos += 4
                                sb.append(code.toChar())
                            }
                            else -> throw JsonException("bad escape '\\$e'")
                        }
                    }
                    else -> {
                        if (c < ' ') throw JsonException("control character in string")
                        sb.append(c)
                    }
                }
            }
        }

        private fun peek(): Char = if (atEnd()) '\u0000' else s[pos]

        private fun expect(c: Char) {
            if (atEnd() || s[pos] != c) {
                throw JsonException("'$c' expected at offset $pos")
            }
            pos++
        }
    }
}
