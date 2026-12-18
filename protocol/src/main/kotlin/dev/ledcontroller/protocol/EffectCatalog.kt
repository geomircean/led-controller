package dev.ledcontroller.protocol

/** Which way an effect moves along the strip. */
enum class Direction(val label: String) {
    FORWARD("Forward"),
    BACKWARD("Backward"),
    OPEN("Open"),
    CLOSE("Close"),
}

/**
 * The colors an effect uses, drawn as a round swatch: [outer] fills the
 * circle in equal slices, [inner] (if any) is a dot in the middle.
 * "Green on red" is outer = red, inner = green.
 */
data class Palette(val label: String, val outer: List<Rgb>, val inner: List<Rgb> = emptyList())

/** One firmware effect, split into what moves, which way, and in which colors. */
data class EffectStyle(val effectId: Int, val motion: String, val direction: Direction?, val palette: Palette)

/**
 * A light's built-in effects as motion → direction → colors, so the app can
 * offer a few choices instead of a 200-row list. Every effect appears exactly
 * once, and each (motion, direction, colors) points at one effect.
 */
class EffectCatalog(val styles: List<EffectStyle>) {
    private val byId = styles.associateBy { it.effectId }

    init {
        require(byId.size == styles.size) { "an effect appears twice" }
        val keys = styles.groupBy { Triple(it.motion, it.direction, it.palette.label) }
        val clash = keys.values.firstOrNull { it.size > 1 }
        require(clash == null) { "same motion, direction and colors: ${clash?.map { "%02X".format(it.effectId) }}" }
    }

    /** In the order the official app lists them. */
    val motions: List<String> = styles.map { it.motion }.distinct()

    fun styleOf(effectId: Int?): EffectStyle? = effectId?.let { byId[it] }

    /** Empty when the motion has no direction to pick. */
    fun directions(motion: String): List<Direction> =
        styles.filter { it.motion == motion }.mapNotNull { it.direction }.distinct().sorted()

    fun palettes(motion: String, direction: Direction?): List<Palette> =
        styles.filter { it.motion == motion && it.direction == direction }.map { it.palette }

    fun find(motion: String, direction: Direction?, paletteLabel: String): EffectStyle? =
        styles.firstOrNull { it.motion == motion && it.direction == direction && it.palette.label == paletteLabel }

    /**
     * The effect to switch to when the user changes one of the three choices:
     * keeps the other two where the light has such an effect, otherwise falls
     * back to the motion's first direction and colors.
     */
    fun closest(motion: String, direction: Direction?, paletteLabel: String?): EffectStyle {
        val dirs = directions(motion)
        val dir = if (dirs.isEmpty()) null else direction?.takeIf { it in dirs } ?: dirs.first()
        return paletteLabel?.let { find(motion, dir, it) }
            ?: styles.first { it.motion == motion && it.direction == dir }
    }

    companion object {
        /**
         * Builds a catalog from effect names. [fixes] corrects names the
         * official app got wrong (id → right name). When two effects still end
         * up with the same motion, direction and colors, the later one gets
         * " #2" so both stay reachable.
         */
        internal fun parse(effects: List<Effect>, fixes: Map<Int, String>, parseName: (String) -> EffectStyle): EffectCatalog {
            val seen = mutableSetOf<Triple<String, Direction?, String>>()
            val styles = effects.map { e ->
                var s = parseName(fixes[e.id] ?: e.name).copy(effectId = e.id)
                while (!seen.add(Triple(s.motion, s.direction, s.palette.label))) {
                    s = s.copy(palette = s.palette.copy(label = s.palette.label + " #2"))
                }
                s
            }
            // "Forward" means nothing when a motion can't go the other way.
            val oneWay = styles.groupBy { it.motion }.filterValues { group -> group.none { it.direction == Direction.BACKWARD || it.direction == Direction.CLOSE } }.keys
            return EffectCatalog(styles.map { if (it.motion in oneWay) it.copy(direction = null) else it })
        }
    }
}

/** Shared color vocabulary. Purple and violet are the same color on these lights. */
internal object Colors {
    val RED = Rgb(255, 0, 0)
    val GREEN = Rgb(0, 255, 0)
    val BLUE = Rgb(0, 0, 255)
    val YELLOW = Rgb(255, 200, 0)
    val CYAN = Rgb(0, 220, 255)
    val PURPLE = Rgb(140, 0, 255)
    val WHITE = Rgb(255, 255, 255)
    val BLACK = Rgb(0, 0, 0)

    val SEVEN = listOf(RED, YELLOW, GREEN, CYAN, BLUE, PURPLE, WHITE)

    private val names = linkedMapOf(
        RED to "red", GREEN to "green", BLUE to "blue", YELLOW to "yellow",
        CYAN to "cyan", PURPLE to "purple", WHITE to "white", BLACK to "black",
    )

    fun name(c: Rgb): String = names.getValue(c)

    fun rainbow() = Palette("7 colors", SEVEN)

    fun single(c: Rgb) = Palette(name(c).cap(), listOf(c))

    fun mix(cs: List<Rgb>) = Palette(cs.joinToString(", ") { name(it) }.cap(), cs)

    /** [fg] moving over a [bg] background. A null [fg] means all 7 colors. */
    fun on(fg: Rgb?, bg: Rgb) =
        Palette("${fg?.let { name(it) } ?: "7 colors"} on ${name(bg)}".cap(), listOf(bg), fg?.let { listOf(it) } ?: SEVEN)

    /** Several colors moving over a [bg] background (LEDDMX-03: "RD/GN/BU ON CN"). */
    fun onMix(fgs: List<Rgb>, bg: Rgb) =
        Palette("${fgs.joinToString(", ") { name(it) }} on ${name(bg)}".cap(), listOf(bg), fgs)

    /** Cycles the other six colors, then settles on [c]. */
    fun sixTo(c: Rgb) = Palette("6 colors to ${name(c)}", SEVEN - c, listOf(c))

    private fun String.cap() = replaceFirstChar { it.uppercase() }
}

/** Lotus Lamp X names, e.g. "Green-Dot in Red Run Back", "R-G-B Flush Open". */
internal object MelkNames {
    /** The app repeats two names in its last block where the pattern says otherwise. */
    val fixes = mapOf(
        0xB2 to "White-Dot in Yellow Run Back",
        0xB4 to "Yellow-Dot in White Run Back",
    )

    private val words = mapOf(
        "Red" to Colors.RED, "Green" to Colors.GREEN, "Blue" to Colors.BLUE, "Yellow" to Colors.YELLOW,
        "Cyan" to Colors.CYAN, "Purple" to Colors.PURPLE, "White" to Colors.WHITE,
    )
    private val letters = mapOf(
        'R' to Colors.RED, 'G' to Colors.GREEN, 'B' to Colors.BLUE, 'Y' to Colors.YELLOW,
        'C' to Colors.CYAN, 'P' to Colors.PURPLE, 'W' to Colors.WHITE,
    )
    private val motions = mapOf(
        "Trans" to "Transition", "Tail" to "Tail", "Water" to "Water", "Race" to "Race",
        "Wave" to "Wave", "Running" to "Running", "Run" to "Running", "Flow" to "Flow",
        "Flush" to "Flush", "Jump" to "Jump", "Strobe" to "Strobe", "Gradual" to "Gradual",
        "Marquee" to "Marquee", "Energy" to "Energy",
    )

    fun parse(name: String): EffectStyle {
        when (name) {
            "Auto Play" -> return style("Auto", null, Palette("All effects", Colors.SEVEN))
            "Magic Forward" -> return style("Magic", Direction.FORWARD, Colors.rainbow())
            "Magic Back" -> return style("Magic", Direction.BACKWARD, Colors.rainbow())
        }
        var words = name.split(" ")
        var direction = Direction.FORWARD
        when (words.last()) {
            "Back" -> { direction = Direction.BACKWARD; words = words.dropLast(1) }
            "Open" -> { direction = Direction.OPEN; words = words.dropLast(1) }
            "Close" -> { direction = Direction.CLOSE; words = words.dropLast(1) }
        }
        val curtain = direction == Direction.OPEN || direction == Direction.CLOSE
        val motionWord = words.last().takeIf { it in motions }
        val motion = when {
            curtain && motionWord == "Flush" -> "Flush curtain"
            curtain -> "Curtain"
            motionWord != null -> motions.getValue(motionWord)
            words.getOrNull(1) == "to" -> "Transition" // "6-Color to Red"
            else -> error("no motion in \"$name\"")
        }
        val colorWords = if (motionWord != null) words.dropLast(1) else words
        return style(motion, direction, palette(colorWords, name))
    }

    private fun palette(w: List<String>, name: String): Palette = when {
        w == listOf("7-Color") -> Colors.rainbow()
        w.size == 1 && w[0] in words -> Colors.single(words.getValue(w[0]))
        // "6-Color to Red"
        w.size == 3 && w[0] == "6-Color" && w[1] == "to" -> Colors.sixTo(words.getValue(w[2]))
        // "7-Color in Red"
        w.size == 3 && w[0] == "7-Color" && w[1] == "in" -> Colors.on(null, words.getValue(w[2]))
        // "Green-Dot in Red"
        w.size == 3 && w[0].endsWith("-Dot") && w[1] == "in" ->
            Colors.on(words.getValue(w[0].removeSuffix("-Dot")), words.getValue(w[2]))
        // "R-G-B", "W-R-W"
        w.size == 1 && w[0].split("-").all { it.length == 1 && it[0] in letters } -> {
            val cs = w[0].split("-").map { letters.getValue(it[0]) }
            if (cs.size == 3 && cs[0] == cs[2] && cs[0] != cs[1]) Colors.on(cs[1], cs[0]) else Colors.mix(cs)
        }
        else -> error("no colors in \"$name\"")
    }
}

/** LED LAMP names, e.g. "Backward Run GN ON RD", "Open Curtain Swab R G B". */
internal object LedDmxNames {
    val fixes = mapOf(
        // Listed twice as RD/GN/BU; every other three-palette motion ends with YE/CN/VT.
        0x4D to "Hop YE/CN/VT",
        // Typo for RD/YE; Lotus has the same slot as "R-Y Gradual".
        0x52 to "Gradual RD/YE",
    )

    /** LEDDMX-03's own list (`dmx03_model`). Filled in if its names need fixes. */
    val fixes03: Map<Int, String> = emptyMap()

    private val codes = mapOf(
        "RD" to Colors.RED, "GN" to Colors.GREEN, "BU" to Colors.BLUE, "YE" to Colors.YELLOW,
        "CN" to Colors.CYAN, "VT" to Colors.PURPLE, "WH" to Colors.WHITE, "BK" to Colors.BLACK,
        "R" to Colors.RED, "G" to Colors.GREEN, "B" to Colors.BLUE,
        "Y" to Colors.YELLOW, "C" to Colors.CYAN, "P" to Colors.PURPLE,
        // Spelled out in LEDDMX-03's list ("Strobe White").
        "WHITE" to Colors.WHITE,
    )
    private val motions = listOf(
        "Curtain Swab" to "Curtain swab", "Curtain" to "Curtain", "Dreaming" to "Dreaming",
        "Trailing" to "Trailing", "Streaming" to "Streaming", "Follow Spot" to "Follow spot",
        "Flutter" to "Flutter", "Hop" to "Hop", "Strobe" to "Strobe", "Gradual" to "Gradual",
        "Horse Race" to "Horse race", "Run" to "Running", "Flow" to "Flow", "Swab" to "Swab",
    )

    fun parse(name: String): EffectStyle {
        if (name == "Auto cycle") return style("Auto", null, Palette("All effects", Colors.SEVEN))
        var rest = name
        var direction = Direction.FORWARD
        listOf(
            "Forward " to Direction.FORWARD, "Backward " to Direction.BACKWARD,
            "Open " to Direction.OPEN, "Close " to Direction.CLOSE,
        ).firstOrNull { rest.startsWith(it.first) }?.let { (prefix, d) ->
            direction = d
            rest = rest.removePrefix(prefix)
        }
        val (word, motion) = motions.firstOrNull { rest == it.first || rest.startsWith(it.first + " ") } ?: ("" to "Transition")
        rest = rest.removePrefix(word).trim()
        if (motion == "Dreaming") return style(motion, direction, Colors.rainbow())
        return style(motion, direction, palette(rest.uppercase(), name))
    }

    private fun palette(text: String, name: String): Palette {
        val t = text.split(" ", "/").filter { it.isNotEmpty() }
        fun c(code: String) = codes[code] ?: error("unknown color $code in \"$name\"")
        // "<colors> ON <background>", e.g. "GN ON RD", "7 COLOR ON RD", "RD/GN/BU ON CN".
        val onAt = t.indexOf("ON")
        if (onAt > 0 && onAt == t.size - 2) {
            val fg = t.subList(0, onAt)
            val bg = c(t.last())
            return when {
                fg == listOf("7", "COLORS") || fg == listOf("7", "COLOR") -> Colors.on(null, bg)
                fg.size == 1 -> Colors.on(c(fg[0]), bg)
                else -> Colors.onMix(fg.map(::c), bg)
            }
        }
        return when {
            // LEDDMX-03 also writes "7 COLOR".
            t == listOf("7", "COLORS") || t == listOf("7", "COLOR") -> Colors.rainbow()
            t.size == 3 && t[0] == "6" && t[1] == "COLORS" -> Colors.sixTo(c(t[2]))
            // "7 COLOR ON RD"
            t.size == 4 && t[0] == "7" && t[2] == "ON" -> Colors.on(null, c(t[3]))
            // "GN ON RD", "RD/ON/WH"
            t.size == 3 && t[1] == "ON" -> Colors.on(c(t[0]), c(t[2]))
            // "WH RD WH"
            t.size == 3 && t[0] == t[2] && t[0] != t[1] -> Colors.on(c(t[1]), c(t[0]))
            t.size == 1 -> Colors.single(c(t[0]))
            else -> Colors.mix(t.map(::c))
        }
    }
}

private fun style(motion: String, direction: Direction?, palette: Palette) = EffectStyle(-1, motion, direction, palette)
