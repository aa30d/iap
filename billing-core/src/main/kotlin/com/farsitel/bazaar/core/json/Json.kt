package com.farsitel.bazaar.core.json

/**
 * Raised when a JSON document cannot be parsed by [Json.parse].
 */
class JsonParseException(message: String) : IllegalArgumentException(message)

/**
 * Tiny, dependency-free JSON tree used by the billing core so that the module stays
 * usable on any JVM (unit tests, tools, Android) without pulling in org.json or a
 * third-party serializer. Only the JSON subset needed by purchase payloads is
 * supported, but that subset is implemented strictly (RFC 8259 grammar, no trailing
 * garbage, bounded nesting depth).
 */
sealed interface JsonValue {
    data class Obj(val fields: LinkedHashMap<String, JsonValue>) : JsonValue
    data class Arr(val items: List<JsonValue>) : JsonValue
    data class Str(val value: String) : JsonValue
    data class Num(val raw: String) : JsonValue
    data class Bool(val value: Boolean) : JsonValue
    data object Null : JsonValue
}

fun JsonValue.Obj.stringOrNull(name: String): String? = (fields[name] as? JsonValue.Str)?.value

fun JsonValue.Obj.longOrNull(name: String): Long? = (fields[name] as? JsonValue.Num)?.raw?.toLongOrNull()

fun JsonValue.Obj.intOrNull(name: String): Int? = (fields[name] as? JsonValue.Num)?.raw?.toIntOrNull()

fun JsonValue.Obj.boolOrNull(name: String): Boolean? = (fields[name] as? JsonValue.Bool)?.value

fun JsonValue.Obj.has(name: String): Boolean = fields.containsKey(name)

class JsonObjectBuilder internal constructor() {
    internal val fields = LinkedHashMap<String, JsonValue>()

    fun put(name: String, value: String) {
        fields[name] = JsonValue.Str(value)
    }

    fun put(name: String, value: Long) {
        fields[name] = JsonValue.Num(value.toString())
    }

    fun put(name: String, value: Int) {
        fields[name] = JsonValue.Num(value.toString())
    }

    fun put(name: String, value: Boolean) {
        fields[name] = JsonValue.Bool(value)
    }

    fun put(name: String, value: JsonValue) {
        fields[name] = value
    }

    fun putIfNotNull(name: String, value: String?) {
        if (value != null) put(name, value)
    }

    fun putIfNotNull(name: String, value: Boolean?) {
        if (value != null) put(name, value)
    }
}

fun buildJsonObject(block: JsonObjectBuilder.() -> Unit): JsonValue.Obj {
    val builder = JsonObjectBuilder()
    builder.block()
    return JsonValue.Obj(builder.fields)
}

object Json {
    private const val MAX_DEPTH = 32

    fun parse(text: String): JsonValue = Parser(text).parseDocument()

    fun stringify(value: JsonValue, pretty: Boolean = false): String {
        val out = StringBuilder()
        writeValue(value, out, pretty, 0)
        return out.toString()
    }

    private fun newlineIndent(out: StringBuilder, pretty: Boolean, depth: Int) {
        if (!pretty) return
        out.append('\n')
        repeat(depth) { out.append("  ") }
    }

    private fun writeString(value: String, out: StringBuilder) {
        out.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (ch < ' ') {
                    out.append("\\u")
                    out.append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    out.append(ch)
                }
            }
        }
        out.append('"')
    }

    private fun writeValue(value: JsonValue, out: StringBuilder, pretty: Boolean, depth: Int) {
        when (value) {
            is JsonValue.Obj -> {
                if (value.fields.isEmpty()) {
                    out.append("{}")
                    return
                }
                out.append('{')
                var first = true
                for ((key, child) in value.fields) {
                    if (!first) out.append(',')
                    first = false
                    newlineIndent(out, pretty, depth + 1)
                    writeString(key, out)
                    out.append(if (pretty) ": " else ":")
                    writeValue(child, out, pretty, depth + 1)
                }
                newlineIndent(out, pretty, depth)
                out.append('}')
            }
            is JsonValue.Arr -> {
                if (value.items.isEmpty()) {
                    out.append("[]")
                    return
                }
                out.append('[')
                var first = true
                for (item in value.items) {
                    if (!first) out.append(',')
                    first = false
                    newlineIndent(out, pretty, depth + 1)
                    writeValue(item, out, pretty, depth + 1)
                }
                newlineIndent(out, pretty, depth)
                out.append(']')
            }
            is JsonValue.Str -> writeString(value.value, out)
            is JsonValue.Num -> out.append(value.raw)
            is JsonValue.Bool -> out.append(if (value.value) "true" else "false")
            JsonValue.Null -> out.append("null")
        }
    }

    private class Parser(private val text: String) {
        private var index = 0
        private var depth = 0

        fun parseDocument(): JsonValue {
            skipWhitespace()
            val value = parseValue()
            skipWhitespace()
            if (index != text.length) {
                throw JsonParseException("Unexpected trailing content at index $index")
            }
            return value
        }

        private fun skipWhitespace() {
            while (index < text.length) {
                when (text[index]) {
                    ' ', '\t', '\n', '\r' -> index++
                    else -> return
                }
            }
        }

        private fun parseValue(): JsonValue {
            skipWhitespace()
            if (index >= text.length) {
                throw JsonParseException("Unexpected end of input at index $index")
            }
            return when (val c = text[index]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JsonValue.Str(parseString())
                't' -> {
                    expectLiteral("true")
                    JsonValue.Bool(true)
                }
                'f' -> {
                    expectLiteral("false")
                    JsonValue.Bool(false)
                }
                'n' -> {
                    expectLiteral("null")
                    JsonValue.Null
                }
                else -> if (c == '-' || c in '0'..'9') {
                    parseNumber()
                } else {
                    throw JsonParseException("Unexpected character '$c' at index $index")
                }
            }
        }

        private fun expectLiteral(literal: String) {
            if (!text.startsWith(literal, index)) {
                throw JsonParseException("Expected '$literal' at index $index")
            }
            index += literal.length
        }

        private fun enter() {
            depth++
            if (depth > MAX_DEPTH) {
                throw JsonParseException("JSON nesting deeper than $MAX_DEPTH levels at index $index")
            }
        }

        private fun parseObject(): JsonValue.Obj {
            enter()
            index++ // '{'
            skipWhitespace()
            val fields = LinkedHashMap<String, JsonValue>()
            if (index < text.length && text[index] == '}') {
                index++
                depth--
                return JsonValue.Obj(fields)
            }
            while (true) {
                skipWhitespace()
                if (index >= text.length || text[index] != '"') {
                    throw JsonParseException("Expected string key at index $index")
                }
                val key = parseString()
                skipWhitespace()
                if (index >= text.length || text[index] != ':') {
                    throw JsonParseException("Expected ':' after key \"$key\" at index $index")
                }
                index++
                val value = parseValue()
                fields[key] = value
                skipWhitespace()
                if (index >= text.length) {
                    throw JsonParseException("Unexpected end of input inside object at index $index")
                }
                when (text[index]) {
                    ',' -> index++
                    '}' -> {
                        index++
                        depth--
                        return JsonValue.Obj(fields)
                    }
                    else -> throw JsonParseException("Expected ',' or '}' at index $index")
                }
            }
        }

        private fun parseArray(): JsonValue.Arr {
            enter()
            index++ // '['
            skipWhitespace()
            val items = ArrayList<JsonValue>()
            if (index < text.length && text[index] == ']') {
                index++
                depth--
                return JsonValue.Arr(items)
            }
            while (true) {
                items.add(parseValue())
                skipWhitespace()
                if (index >= text.length) {
                    throw JsonParseException("Unexpected end of input inside array at index $index")
                }
                when (text[index]) {
                    ',' -> index++
                    ']' -> {
                        index++
                        depth--
                        return JsonValue.Arr(items)
                    }
                    else -> throw JsonParseException("Expected ',' or ']' at index $index")
                }
            }
        }

        private fun parseString(): String {
            index++ // opening quote (caller checked)
            val sb = StringBuilder()
            while (true) {
                if (index >= text.length) {
                    throw JsonParseException("Unterminated string at index $index")
                }
                val c = text[index++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (index >= text.length) {
                            throw JsonParseException("Unterminated escape sequence at index $index")
                        }
                        when (val escaped = text[index++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (index + 4 > text.length) {
                                    throw JsonParseException("Truncated unicode escape at index $index")
                                }
                                val hex = text.substring(index, index + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw JsonParseException("Invalid unicode escape \\u$hex at index $index")
                                sb.append(code.toChar())
                                index += 4
                            }
                            else -> throw JsonParseException("Invalid escape '\\$escaped' at index ${index - 1}")
                        }
                    }
                    c < ' ' -> throw JsonParseException("Unescaped control character at index ${index - 1}")
                    else -> sb.append(c)
                }
            }
        }

        private fun parseNumber(): JsonValue.Num {
            val start = index
            if (text[index] == '-') index++
            if (index >= text.length) throw JsonParseException("Invalid number at index $start")
            when (text[index]) {
                '0' -> index++
                in '1'..'9' -> while (index < text.length && text[index] in '0'..'9') index++
                else -> throw JsonParseException("Invalid number at index $start")
            }
            if (index < text.length && text[index] == '.') {
                index++
                val fractionStart = index
                while (index < text.length && text[index] in '0'..'9') index++
                if (index == fractionStart) throw JsonParseException("Invalid number fraction at index $start")
            }
            if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
                index++
                if (index < text.length && (text[index] == '+' || text[index] == '-')) index++
                val exponentStart = index
                while (index < text.length && text[index] in '0'..'9') index++
                if (index == exponentStart) throw JsonParseException("Invalid number exponent at index $start")
            }
            return JsonValue.Num(text.substring(start, index))
        }
    }
}
