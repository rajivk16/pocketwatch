package io.github.rajivk16.pocketwatch.core

/**
 * A minimal JSON tree for untrusted network bodies.
 *
 * Android's `org.json` is not available in JVM unit tests and has no limits, so the app parses with
 * [JsonReader] instead: every body is bounded in size, depth, string length and container size, and a
 * malformed body yields `null` instead of an exception.
 */
sealed interface Json {
    /** A JSON object. Duplicate keys keep the last value. */
    data class Obj(val fields: Map<String, Json>) : Json {
        /** The finite number at [key], or null if missing or of another type. */
        fun num(key: String): Double? = (fields[key] as? Num)?.value

        /** The string at [key], or null if missing or of another type. */
        fun str(key: String): String? = (fields[key] as? Str)?.value

        /** The boolean at [key], or null if missing or of another type. */
        fun bool(key: String): Boolean? = (fields[key] as? Bool)?.value

        /** The object at [key], or null if missing or of another type. */
        fun obj(key: String): Obj? = fields[key] as? Obj

        /** The array at [key], or null if missing or of another type. */
        fun arr(key: String): Arr? = fields[key] as? Arr
    }

    /** A JSON array (possibly truncated to [JsonReader.Limits.maxItems]). */
    data class Arr(val items: List<Json>) : Json

    /** A JSON string (possibly truncated to [JsonReader.Limits.maxStringChars]). */
    data class Str(val value: String) : Json

    /** A JSON number; always finite. */
    data class Num(val value: Double) : Json

    /** A JSON boolean. */
    data class Bool(val value: Boolean) : Json

    /** The JSON `null`. */
    data object Null : Json

    companion object {
        /** Encodes [s] as a JSON string literal, quotes included, for building request bodies. */
        fun quote(s: String): String {
            val out = StringBuilder(s.length + 2).append('"')
            for (ch in s) {
                when (ch) {
                    '"' -> out.append("\\\"")
                    '\\' -> out.append("\\\\")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    '\t' -> out.append("\\t")
                    else -> if (ch < ' ') out.append("\\u%04x".format(ch.code)) else out.append(ch)
                }
            }
            return out.append('"').toString()
        }

        /** Encodes a flat object of string values, e.g. `{"action":"build"}`. */
        fun objectOf(vararg pairs: Pair<String, String>): String =
            pairs.joinToString(",", "{", "}") { (k, v) -> quote(k) + ":" + quote(v) }
    }
}

/** Parses JSON text into a [Json] tree within [Limits]. Never throws. */
object JsonReader {
    /**
     * Bounds applied while parsing. Strings longer than [maxStringChars] are truncated and containers with
     * more than [maxItems] entries keep only the first ones (the rest is still read and dropped); input
     * longer than [maxInputChars] or nested deeper than [maxDepth] is rejected outright.
     */
    data class Limits(
        val maxInputChars: Int = 64 * 1024,
        val maxDepth: Int = 8,
        val maxStringChars: Int = 16 * 1024,
        val maxItems: Int = 256,
    )

    private const val MAX_NUMBER_CHARS = 40
    private const val HEX_DIGITS = 4
    private const val HEX_RADIX = 16

    /** Returns the parsed value, or null if [text] is not one complete JSON value within [limits]. */
    fun parse(text: String, limits: Limits = Limits()): Json? {
        if (text.length > limits.maxInputChars) return null
        return try {
            val p = Parser(text, limits)
            val v = p.value(0)
            p.skipSpace()
            if (p.atEnd()) v else null
        } catch (_: Malformed) {
            null
        }
    }

    /** Parses [text] and returns it only if the top level is an object. */
    fun parseObject(text: String, limits: Limits = Limits()): Json.Obj? = parse(text, limits) as? Json.Obj

    private class Malformed : Exception() {
        // Control flow only: no stack trace needed.
        override fun fillInStackTrace(): Throwable = this
    }

    private class Parser(private val s: String, private val limits: Limits) {
        private var i = 0

        fun atEnd() = i >= s.length

        fun skipSpace() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t')) i++
        }

        private fun peek(): Char {
            if (i >= s.length) throw Malformed()
            return s[i]
        }

        private fun expect(word: String) {
            if (!s.startsWith(word, i)) throw Malformed()
            i += word.length
        }

        fun value(depth: Int): Json {
            if (depth > limits.maxDepth) throw Malformed()
            skipSpace()
            return when (peek()) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> Json.Str(string())
                't' -> { expect("true"); Json.Bool(true) }
                'f' -> { expect("false"); Json.Bool(false) }
                'n' -> { expect("null"); Json.Null }
                else -> number()
            }
        }

        private fun obj(depth: Int): Json.Obj {
            i++ // {
            val fields = LinkedHashMap<String, Json>()
            skipSpace()
            if (peek() == '}') { i++; return Json.Obj(fields) }
            var count = 0
            while (true) {
                skipSpace()
                if (peek() != '"') throw Malformed()
                val key = string()
                skipSpace()
                if (peek() != ':') throw Malformed()
                i++
                val v = value(depth + 1)
                if (count < limits.maxItems || fields.containsKey(key)) fields[key] = v
                count++
                skipSpace()
                when (peek()) {
                    ',' -> i++
                    '}' -> { i++; return Json.Obj(fields) }
                    else -> throw Malformed()
                }
            }
        }

        private fun arr(depth: Int): Json.Arr {
            i++ // [
            val items = ArrayList<Json>()
            skipSpace()
            if (peek() == ']') { i++; return Json.Arr(items) }
            while (true) {
                val v = value(depth + 1)
                if (items.size < limits.maxItems) items += v
                skipSpace()
                when (peek()) {
                    ',' -> i++
                    ']' -> { i++; return Json.Arr(items) }
                    else -> throw Malformed()
                }
            }
        }

        private fun string(): String {
            i++ // opening quote
            val out = StringBuilder()
            while (true) {
                val ch = peek()
                i++
                val decoded = when (ch) {
                    '"' -> return out.toString()
                    '\\' -> escape()
                    else -> if (ch < ' ') throw Malformed() else ch
                }
                if (out.length < limits.maxStringChars) out.append(decoded)
            }
        }

        private fun escape(): Char {
            val e = peek()
            i++
            return when (e) {
                '"' -> '"'
                '\\' -> '\\'
                '/' -> '/'
                'b' -> '\b'
                'f' -> '\u000C'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> {
                    if (i + HEX_DIGITS > s.length) throw Malformed()
                    val code = s.substring(i, i + HEX_DIGITS).toIntOrNull(HEX_RADIX) ?: throw Malformed()
                    i += HEX_DIGITS
                    code.toChar()
                }
                else -> throw Malformed()
            }
        }

        private fun number(): Json.Num {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            val len = i - start
            if (len == 0 || len > MAX_NUMBER_CHARS) throw Malformed()
            val text = s.substring(start, i)
            // Kotlin accepts forms JSON does not ("+1", ".5", "1."); refuse them to stay strict.
            if (text[0] == '+' || text[0] == '.' || text.endsWith('.')) throw Malformed()
            val v = text.toDoubleOrNull() ?: throw Malformed()
            if (!v.isFinite()) throw Malformed()
            return Json.Num(v)
        }
    }
}
