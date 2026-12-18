package dev.ledcontroller.protocol

/** Finds the right driver for a light. */
object Drivers {
    val all: List<LightDriver> = listOf(MelkSymphonyDriver, LedDmxDriver, LedDmx03Driver)

    fun byId(id: String): LightDriver? = all.firstOrNull { it.id == id }

    /** Picks a driver from the name a light advertises, or null if we don't support it. */
    fun forAdvertisedName(name: String?): LightDriver? {
        val n = name?.trim()?.uppercase() ?: return null
        return when {
            n.startsWith("MELK-O") -> MelkSymphonyDriver
            // LEDDMX-02/04/05/06 use a different byte layout we haven't implemented.
            n.startsWith("LEDDMX-03") -> LedDmx03Driver
            n.startsWith("LEDDMX") && UNSUPPORTED_DMX.none { it in n } -> LedDmxDriver
            else -> null
        }
    }

    private val UNSUPPORTED_DMX = listOf("-02-", "-04-", "-05-", "-06-")
}

/** Hex helpers for the debug console and logs. */
object Hex {
    /** "7B FF 04 01", "7bff0401", "7B-FF-04-01" and "0x7B 0xFF 0x04 0x01" all parse the same. */
    fun parse(text: String): ByteArray {
        val digits = text.replace("0x", "", ignoreCase = true)
            .filter { !it.isWhitespace() && it != '-' && it != ':' && it != ',' }
        require(digits.isNotEmpty()) { "Enter some hex bytes" }
        require(digits.length % 2 == 0) { "Hex needs an even number of digits" }
        require(digits.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) { "Only 0-9 and A-F are allowed" }
        return ByteArray(digits.length / 2) { digits.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    /** Splits "AA BB; CC DD" (or one frame per line) into frames, for multi-part uploads. */
    fun parseFrames(text: String): List<ByteArray> {
        val parts = text.split(';', '\n').filter { it.isNotBlank() }
        require(parts.isNotEmpty()) { "Enter some hex bytes" }
        return parts.mapIndexed { i, part ->
            try {
                parse(part)
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException(if (parts.size > 1) "Frame ${i + 1}: ${e.message}" else e.message, e)
            }
        }
    }

    fun format(bytes: ByteArray): String = bytes.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
}
