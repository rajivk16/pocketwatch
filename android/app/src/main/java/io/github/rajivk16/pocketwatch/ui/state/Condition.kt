package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.model.Stats
import kotlin.math.roundToInt

/** The one-line verdict the Live tab leads with (DESIGN-v4 "Hierarchy"): what the laptop is doing, in words. */
enum class Headline {
    /** Live, barely any load. */
    IDLING,

    /** Live, light load. */
    COOL,

    /** Live, moderate load. */
    WARM,

    /** Live, heavy processor load. */
    HARD,

    /** Live, the processor is saturated. */
    FLAT_OUT,

    /** Live, the graphics chip or the processor is hot (see [Condition.cause]). */
    HOT,

    /** Live, under load but the processor runs well below its rated clock. */
    HELD_BACK,

    /** Live, memory is nearly full. */
    MEMORY,

    /** Live, the battery is low and not charging. */
    BATTERY,

    /** The laptop missed a few polls (the numbers are its last ones). */
    QUIET,

    /** The laptop has not answered for a while. */
    ASLEEP,

    /** The phone is off Wi-Fi with no way through. */
    OFF_WIFI,

    /** Waiting for the first answer. */
    CONNECTING,

    /** Refused or another certificate: pair again. */
    REPAIR,

    /** Locked out for a minute. */
    LOCKED,
}

/**
 * How a headline is inked: calm (blue plate), warm (red plate), alert (red face over blue plate), or ghost (a
 * reading that has just gone stale: the words are as old as the numbers).
 */
enum class Mood { CALM, WARM, ALERT, GHOST }

/**
 * The verdict for a reading: the [headline], its [mood], and the facts its one-sentence lede quotes (whole
 * percentages, the hottest temperature, Claude sessions, battery). Pure, so the rules below are table-tested.
 */
data class Condition(
    val headline: Headline,
    val mood: Mood,
    val cpu: Int?,
    val ram: Int?,
    val gpuTempC: Int?,
    val battery: Int?,
    val claudeWorking: Int,
    /** Processor temperature (sensor helper only). */
    val cpuTempC: Int? = null,
    /** Processor clock as a percent of its rated maximum. */
    val clockPct: Int? = null,
    /** What earned the headline, so the lede quotes the right fact. */
    val cause: Cause = Cause.LOAD,
) {
    /** True for a verdict on fresh numbers (not a state such as asleep). */
    val live: Boolean get() = headline in LIVE

    private companion object {
        val LIVE = setOf(
            Headline.IDLING, Headline.COOL, Headline.WARM, Headline.HARD, Headline.FLAT_OUT, Headline.HOT, Headline.HELD_BACK,
            Headline.MEMORY, Headline.BATTERY,
        )
    }
}

/** The fact behind a live headline. */
enum class Cause {
    /** Processor and memory load (or a state). */
    LOAD,

    /** The GPU's temperature. */
    GPU_TEMP,

    /** The GPU is slowed down for heat. */
    GPU_THERMAL,

    /** The processor's temperature. */
    CPU_TEMP,

    /** The processor's clock under load. */
    CPU_CLOCK,
}

/** Derives the [Condition] from a reading and the status. */
object Conditions {
    /** Battery at or below this, not charging, is the headline. */
    const val LOW_BATTERY = 15

    /** A GPU this hot (Celsius) is the headline. */
    const val HOT_GPU_C = SensorFacts.HOT_GPU_C

    /** A processor this hot (Celsius) is the headline. */
    const val HOT_CPU_C = SensorFacts.HOT_CPU_C

    /** Under load, a processor clock at or below this percent of its maximum is held back. */
    const val HELD_BACK_PCT = 60

    /** Processor at or above: flat out. */
    const val FLAT_OUT = 90

    /** Memory at or above: short on memory. */
    const val FULL_MEMORY = 90

    /** Processor at or above: working hard. */
    const val HARD = 60

    /** Processor at or above: running warm. */
    const val WARM = 30

    /** Processor at or above (or any Claude session working): running cool, else idling. */
    const val COOL = 8

    /**
     * The condition of [s] under [status]. Trouble is named before load (battery, heat, a saturated processor,
     * full memory), then the processor's load decides; a stale reading is never given a live verdict.
     */
    fun of(s: Stats?, status: Status): Condition {
        val cpu = s?.cpu?.takeIf { it.isFinite() }?.roundToInt()?.coerceIn(0, PERCENT)
        val ram = s?.ram?.takeIf { it.isFinite() }?.roundToInt()?.coerceIn(0, PERCENT)
        val temp = s?.gpu?.tempC
        val battery = s?.battery
        val working = s?.claudeActive ?: 0
        val cpuTemp = s?.cpuTempC?.roundToInt()
        val clock = s?.let(SensorFacts::clockPct)
        val gpuThermal = s?.gpu?.let { SensorFacts.limit(it.throttle) } == Limit.THERMAL
        fun c(h: Headline, m: Mood, cause: Cause = Cause.LOAD) = Condition(h, m, cpu, ram, temp, battery, working, cpuTemp, clock, cause)
        val ghost = when (status.kind) {
            StatusKind.LIVE -> null
            StatusKind.STALE -> Headline.QUIET
            StatusKind.ASLEEP -> Headline.ASLEEP
            StatusKind.OFF_WIFI -> Headline.OFF_WIFI
            StatusKind.CONNECTING, StatusKind.UNPAIRED -> Headline.CONNECTING
            StatusKind.REPAIR -> Headline.REPAIR
            StatusKind.LOCKED -> Headline.LOCKED
        }
        if (ghost != null || s == null || cpu == null) {
            // A state is news in its own right (printed in full ink); only a reading gone quiet prints as ghost.
            val h = ghost ?: Headline.CONNECTING
            val mood = when (h) {
                Headline.QUIET -> Mood.GHOST
                Headline.REPAIR, Headline.LOCKED -> Mood.ALERT
                else -> Mood.CALM
            }
            return c(h, mood)
        }
        return when {
            battery != null && battery <= LOW_BATTERY && s.plugged != true -> c(Headline.BATTERY, Mood.ALERT)
            cpuTemp != null && cpuTemp >= HOT_CPU_C -> c(Headline.HOT, Mood.ALERT, Cause.CPU_TEMP)
            temp != null && temp >= HOT_GPU_C -> c(Headline.HOT, Mood.ALERT, Cause.GPU_TEMP)
            gpuThermal -> c(Headline.HOT, Mood.ALERT, Cause.GPU_THERMAL)
            cpu >= FLAT_OUT -> c(Headline.FLAT_OUT, Mood.ALERT)
            ram != null && ram >= FULL_MEMORY -> c(Headline.MEMORY, Mood.ALERT)
            cpu >= WARM && clock != null && clock <= HELD_BACK_PCT -> c(Headline.HELD_BACK, Mood.WARM, Cause.CPU_CLOCK)
            cpu >= HARD -> c(Headline.HARD, Mood.WARM)
            cpu >= WARM -> c(Headline.WARM, Mood.WARM)
            cpuTemp != null && cpuTemp >= SensorFacts.WARM_CPU_C -> c(Headline.WARM, Mood.WARM, Cause.CPU_TEMP)
            cpu >= COOL || working > 0 -> c(Headline.COOL, Mood.CALM)
            else -> c(Headline.IDLING, Mood.CALM)
        }
    }

    private const val PERCENT = 100
}

/** One figure and its unit, as a reading prints them: ("52", "%"), ("1.2", "MB/s"), ("5", "d"). */
data class Part(val figure: String, val unit: String)

/** Splits printable figures into numeral and unit parts so the unit can be set small beside the numeral. */
object Figures {
    private val PIECE = Regex("""(-?[0-9]+(?:\.[0-9]+)?)\s*([^0-9\s]*)""")

    /** "52" + "%" from a percentage (clamped, rounded); null prints a dash with no unit. */
    fun percent(v: Double?): List<Part> =
        if (v == null || !v.isFinite()) listOf(Part(DASH, "")) else listOf(Part(v.roundToInt().coerceIn(0, MAX).toString(), PCT))

    /** "1.2 MB/s" as ("1.2", "MB/s"); "5d 12h" as ("5", "d"), ("12", "h"). Text without figures prints whole. */
    fun split(text: String): List<Part> {
        val parts = PIECE.findAll(text).map { Part(it.groupValues[1], it.groupValues[2]) }.toList()
        return parts.ifEmpty { listOf(Part(text.trim().ifEmpty { DASH }, "")) }
    }

    /** What a missing figure prints as. */
    const val DASH = "-"

    private const val PCT = "%"
    private const val MAX = 100
}
