package app.harvester.companion.search

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Pure offline instant answer engine for the search window:
 * evaluates arithmetic expressions, percentages, and unit conversions in < 1ms with zero network I/O.
 */
object UhInstantAnswerEngine {

    data class InstantAnswerResult(
        val expression: String,
        val result: String,
        val category: String,
    )

    private val percentOfRegex = Regex(
        """^\s*([+-]?\d+(?:\.\d+)?)\s*%\s*of\s*([+-]?\d+(?:\.\d+)?)\s*$""",
        RegexOption.IGNORE_CASE,
    )

    private val unitConversionRegex = Regex(
        """^\s*([+-]?\d+(?:\.\d+)?)\s*([a-zA-Z°/²2]+(?:\s+oz)?)\s+(?:to|in|into|=)\s+([a-zA-Z°/²2]+(?:\s+oz)?)\s*$""",
        RegexOption.IGNORE_CASE,
    )

    private enum class Dimension { LENGTH, MASS, DATA, SPEED, VOLUME, AREA, TIME }

    private data class UnitSpec(val dimension: Dimension, val toBaseFactor: Double, val display: String)

    private val unitTable: Map<String, UnitSpec> = buildMap {
        fun add(dim: Dimension, factor: Double, display: String, vararg aliases: String) {
            val spec = UnitSpec(dim, factor, display)
            aliases.forEach { put(it.lowercase(Locale.US), spec) }
        }
        // Length (base: meter)
        add(Dimension.LENGTH, 1000.0, "km", "km", "kilometer", "kilometers", "kilometre", "kilometres")
        add(Dimension.LENGTH, 1.0, "m", "m", "meter", "meters", "metre", "metres")
        add(Dimension.LENGTH, 0.01, "cm", "cm", "centimeter", "centimeters")
        add(Dimension.LENGTH, 0.001, "mm", "mm", "millimeter", "millimeters")
        add(Dimension.LENGTH, 1609.344, "mi", "mi", "mile", "miles")
        add(Dimension.LENGTH, 0.9144, "yd", "yd", "yard", "yards")
        add(Dimension.LENGTH, 0.3048, "ft", "ft", "foot", "feet")
        add(Dimension.LENGTH, 0.0254, "in", "in", "inch", "inches")

        // Mass (base: kilogram)
        add(Dimension.MASS, 1000.0, "t", "t", "ton", "tons", "tonne", "tonnes")
        add(Dimension.MASS, 1.0, "kg", "kg", "kilogram", "kilograms", "kilo", "kilos")
        add(Dimension.MASS, 0.001, "g", "g", "gram", "grams")
        add(Dimension.MASS, 0.000001, "mg", "mg", "milligram", "milligrams")
        add(Dimension.MASS, 0.45359237, "lb", "lb", "lbs", "pound", "pounds")
        add(Dimension.MASS, 0.028349523125, "oz", "oz", "ounce", "ounces")

        // Digital Storage (base: byte, decimal SI standard)
        add(Dimension.DATA, 1.0, "B", "b", "byte", "bytes")
        add(Dimension.DATA, 1_000.0, "KB", "kb", "kilobyte", "kilobytes")
        add(Dimension.DATA, 1_000_000.0, "MB", "mb", "megabyte", "megabytes")
        add(Dimension.DATA, 1_000_000_000.0, "GB", "gb", "gigabyte", "gigabytes")
        add(Dimension.DATA, 1_000_000_000_000.0, "TB", "tb", "terabyte", "terabytes")
        add(Dimension.DATA, 1024.0, "KiB", "kib")
        add(Dimension.DATA, 1024.0 * 1024.0, "MiB", "mib")
        add(Dimension.DATA, 1024.0 * 1024.0 * 1024.0, "GiB", "gib")

        // Speed (base: m/s)
        add(Dimension.SPEED, 1.0, "m/s", "m/s", "mps")
        add(Dimension.SPEED, 1.0 / 3.6, "km/h", "km/h", "kmh", "kph")
        add(Dimension.SPEED, 0.44704, "mph", "mph")
        add(Dimension.SPEED, 0.514444, "kn", "kt", "kts", "knot", "knots")

        // Volume (base: liter)
        add(Dimension.VOLUME, 1.0, "L", "l", "liter", "liters", "litre", "litres")
        add(Dimension.VOLUME, 0.001, "mL", "ml", "milliliter", "milliliters")
        add(Dimension.VOLUME, 3.785411784, "gal", "gal", "gallon", "gallons")
        add(Dimension.VOLUME, 0.946352946, "qt", "qt", "quart", "quarts")
        add(Dimension.VOLUME, 0.473176473, "pt", "pt", "pint", "pints")
        add(Dimension.VOLUME, 0.2365882365, "cup", "cup", "cups")
        add(Dimension.VOLUME, 0.0295735295625, "fl oz", "floz", "fl oz")

        // Area (base: m^2)
        add(Dimension.AREA, 1.0, "m²", "sqm", "m2", "m²")
        add(Dimension.AREA, 0.09290304, "ft²", "sqft", "ft2", "ft²")
        add(Dimension.AREA, 1_000_000.0, "km²", "sqkm", "km2", "km²")
        add(Dimension.AREA, 2_589_988.110336, "mi²", "sqmi", "mi2", "mi²")
        add(Dimension.AREA, 4_046.8564224, "acres", "acre", "acres")
        add(Dimension.AREA, 10_000.0, "ha", "ha", "hectare", "hectares")

        // Time (base: second)
        add(Dimension.TIME, 0.001, "ms", "ms", "millisecond", "milliseconds")
        add(Dimension.TIME, 1.0, "s", "s", "sec", "secs", "second", "seconds")
        add(Dimension.TIME, 60.0, "min", "min", "mins", "minute", "minutes")
        add(Dimension.TIME, 3600.0, "hr", "h", "hr", "hrs", "hour", "hours")
        add(Dimension.TIME, 86_400.0, "days", "d", "day", "days")
        add(Dimension.TIME, 604_800.0, "wk", "wk", "wks", "week", "weeks")
    }

    fun evaluate(rawQuery: String): InstantAnswerResult? {
        val trimmed = rawQuery.trim()
        if (trimmed.length < 2 || trimmed.length > 96) return null
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) return null

        evaluateUnitConversion(trimmed)?.let { return it }
        evaluatePercentOf(trimmed)?.let { return it }
        return evaluateMathExpression(trimmed)
    }

    private fun evaluateUnitConversion(input: String): InstantAnswerResult? {
        val m = unitConversionRegex.matchEntire(input) ?: return null
        val value = m.groupValues[1].toDoubleOrNull() ?: return null
        val fromKey = m.groupValues[2].trim().lowercase(Locale.US)
        val toKey = m.groupValues[3].trim().lowercase(Locale.US)

        evaluateTemperature(value, fromKey, toKey)?.let { return it }

        val fromSpec = unitTable[fromKey] ?: return null
        val toSpec = unitTable[toKey] ?: return null
        if (fromSpec.dimension != toSpec.dimension) return null

        val converted = (value * fromSpec.toBaseFactor) / toSpec.toBaseFactor
        if (!converted.isFinite()) return null
        return InstantAnswerResult(
            expression = "${formatNumber(value)} ${fromSpec.display} to ${toSpec.display}",
            result = "${formatNumber(converted)} ${toSpec.display}",
            category = "Unit Converter",
        )
    }

    private fun evaluateTemperature(value: Double, fromKey: String, toKey: String): InstantAnswerResult? {
        fun normTemp(k: String): String? = when (k) {
            "c", "°c", "celsius", "centigrade" -> "C"
            "f", "°f", "fahrenheit" -> "F"
            "k", "kelvin" -> "K"
            else -> null
        }
        val f = normTemp(fromKey) ?: return null
        val t = normTemp(toKey) ?: return null
        val celsius = when (f) {
            "C" -> value
            "F" -> (value - 32.0) * 5.0 / 9.0
            else -> value - 273.15
        }
        val out = when (t) {
            "C" -> celsius
            "F" -> celsius * 9.0 / 5.0 + 32.0
            else -> celsius + 273.15
        }
        if (!out.isFinite()) return null
        val fromLabel = if (f == "K") "K" else "°$f"
        val toLabel = if (t == "K") "K" else "°$t"
        return InstantAnswerResult(
            expression = "${formatNumber(value)} $fromLabel to $toLabel",
            result = "${formatNumber(out)} $toLabel",
            category = "Unit Converter",
        )
    }

    private fun evaluatePercentOf(input: String): InstantAnswerResult? {
        val m = percentOfRegex.matchEntire(input) ?: return null
        val pct = m.groupValues[1].toDoubleOrNull() ?: return null
        val base = m.groupValues[2].toDoubleOrNull() ?: return null
        val value = (pct / 100.0) * base
        if (!value.isFinite()) return null
        return InstantAnswerResult(
            expression = "${formatNumber(pct)}% of ${formatNumber(base)}",
            result = formatNumber(value),
            category = "Calculator",
        )
    }

    private fun evaluateMathExpression(input: String): InstantAnswerResult? {
        val normalized = input
            .replace("×", "*")
            .replace("÷", "/")
            .replace("−", "-")
            .replace(",", "")
            .trim()
            .removeSuffix("=")
            .trim()

        // Require at least one operator or sqrt() so plain numbers / years / phone numbers don't trigger.
        val hasOperator = normalized.any { it in "+-*/^%" } || normalized.contains("sqrt(", ignoreCase = true)
        if (!hasOperator) return null
        // Reject bare negative numbers or hyphenated dates/words like "2026-12-09"
        if (Regex("""^\d{4}-\d{1,2}-\d{1,2}$""").matches(normalized)) return null
        if (Regex("""^[+-]?\d+(?:\.\d+)?$""").matches(normalized)) return null

        val value = MathParser(normalized).parseOrNull() ?: return null
        if (!value.isFinite()) return null
        return InstantAnswerResult(
            expression = input.removeSuffix("=").trim(),
            result = formatNumber(value),
            category = "Calculator",
        )
    }

    private fun formatNumber(value: Double): String {
        if (!value.isFinite()) return ""
        val cleanZero = if (value == 0.0) 0.0 else value
        return try {
            val bd = BigDecimal.valueOf(cleanZero)
                .setScale(6, RoundingMode.HALF_UP)
                .stripTrailingZeros()
            bd.toPlainString()
        } catch (_: Exception) {
            cleanZero.toString()
        }
    }

    private class MathParser(private val src: String) {
        private var pos = 0

        fun parseOrNull(): Double? {
            return try {
                val result = parseAddSub()
                skipSpaces()
                if (pos != src.length) null else result
            } catch (_: Exception) {
                null
            }
        }

        private fun skipSpaces() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun parseAddSub(): Double {
            var left = parseMulDiv()
            while (true) {
                skipSpaces()
                if (pos >= src.length) break
                val op = src[pos]
                if (op != '+' && op != '-') break
                pos++
                val right = parseMulDiv()
                skipSpaces()
                // Support "200 - 20%" / "100 + 15%"
                val effectiveRight = if (pos < src.length && src[pos] == '%') {
                    pos++
                    left * (right / 100.0)
                } else {
                    right
                }
                left = if (op == '+') left + effectiveRight else left - effectiveRight
            }
            return left
        }

        private fun parseMulDiv(): Double {
            var left = parsePower()
            while (true) {
                skipSpaces()
                if (pos >= src.length) break
                val op = src[pos]
                if (op != '*' && op != '/' && op != '%') break
                pos++
                val right = parsePower()
                left = when (op) {
                    '*' -> left * right
                    '/' -> {
                        if (right == 0.0) throw ArithmeticException("Divide by zero")
                        left / right
                    }
                    else -> {
                        if (right == 0.0) throw ArithmeticException("Modulo by zero")
                        left % right
                    }
                }
            }
            return left
        }

        private fun parsePower(): Double {
            val base = parseUnary()
            skipSpaces()
            if (pos < src.length && src[pos] == '^') {
                pos++
                val exp = parsePower()
                return base.pow(exp)
            }
            return base
        }

        private fun parseUnary(): Double {
            skipSpaces()
            if (pos < src.length) {
                if (src[pos] == '+') {
                    pos++
                    return parseUnary()
                }
                if (src[pos] == '-') {
                    pos++
                    return -parseUnary()
                }
            }
            return parsePrimary()
        }

        private fun parsePrimary(): Double {
            skipSpaces()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected end")

            if (src[pos] == '(') {
                pos++
                val inner = parseAddSub()
                skipSpaces()
                if (pos >= src.length || src[pos] != ')') throw IllegalArgumentException("Missing ')'")
                pos++
                return inner
            }

            if (src.startsWith("sqrt", pos, ignoreCase = true)) {
                pos += 4
                skipSpaces()
                if (pos < src.length && src[pos] == '(') {
                    pos++
                    val arg = parseAddSub()
                    skipSpaces()
                    if (pos >= src.length || src[pos] != ')') throw IllegalArgumentException("Missing ')'")
                    pos++
                    if (arg < 0.0) throw ArithmeticException("Negative sqrt")
                    return sqrt(arg)
                }
                throw IllegalArgumentException("Expected '(' after sqrt")
            }

            if (src.startsWith("pi", pos, ignoreCase = true) &&
                (pos + 2 >= src.length || !src[pos + 2].isLetter())
            ) {
                pos += 2
                return Math.PI
            }

            val start = pos
            var hasDot = false
            while (pos < src.length && (src[pos].isDigit() || (src[pos] == '.' && !hasDot))) {
                if (src[pos] == '.') hasDot = true
                pos++
            }
            if (start == pos) throw IllegalArgumentException("Expected number")
            return src.substring(start, pos).toDouble()
        }
    }
}
