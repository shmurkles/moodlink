package app.moodlink

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

data class Tag(val key: String, val label: String)

/**
 * Six color moods: one tap to set. No scores; moods aren't on a scale.
 * Each has optional sub-mood tags for nuance. Keep keys in sync with the server
 * migration (1764720000_color_moods_and_tags.js) and pb_hooks/utils.js.
 */
enum class Mood(val key: String, val label: String, val color: Color, val tags: List<Tag>) {
    BRIGHT("bright", "Bright", Color(0xFFFFB300), listOf(
        Tag("giddy", "giddy"), Tag("flirty", "flirty"), Tag("affectionate", "affectionate"),
        Tag("playful", "playful"), Tag("confident", "confident"), Tag("energized", "energized"),
    )),
    CALM("calm", "Calm", Color(0xFF43A047), listOf(
        Tag("content", "content"), Tag("relaxed", "relaxed"), Tag("cozy", "cozy"),
        Tag("focused", "focused"), Tag("grounded", "grounded"),
    )),
    LOW("low", "Low", Color(0xFF1E88E5), listOf(
        Tag("sad", "sad"), Tag("lonely", "lonely"), Tag("longing", "longing"), Tag("tearful", "tearful"),
        Tag("hopeless", "hopeless"), Tag("unmotivated", "unmotivated"), Tag("numb", "flat / numb"),
    )),
    ANXIOUS("anxious", "Anxious", Color(0xFF8E24AA), listOf(
        Tag("on_edge", "on edge"), Tag("overwhelmed", "overwhelmed"), Tag("out_of_control", "out of control"),
        Tag("insecure", "insecure"), Tag("rejected", "rejection-sensitive"), Tag("panicky", "panicky"),
    )),
    IRRITABLE("irritable", "Irritable", Color(0xFFE53935), listOf(
        Tag("frustrated", "frustrated"), Tag("snappy", "snappy"), Tag("angry", "angry"),
        Tag("impatient", "impatient"), Tag("touchy", "touchy"), Tag("annoyed", "everyone's annoying"),
    )),
    DRAINED("drained", "Drained", Color(0xFF90A4AE), listOf(
        Tag("tired", "tired"), Tag("foggy", "foggy"), Tag("unfocused", "can't focus"),
        Tag("sleepy", "sleepy"), Tag("achey", "achey"),
    ));

    companion object {
        fun of(key: String?): Mood? = entries.firstOrNull { it.key == key }
    }
}

/** Physical symptoms / states, separate from mood (they can go with any mood, e.g. angry + horny). */
val BODY_TAGS = listOf(
    Tag("nausea", "nausea"), Tag("cramps", "cramping"), Tag("bloating", "bloating"), Tag("headache", "headaches"),
    Tag("horny", "horny"),
)
val BODY_KEYS: Set<String> = BODY_TAGS.map { it.key }.toSet()

private val ALL_TAGS: Map<String, Tag> =
    (Mood.entries.flatMap { it.tags } + BODY_TAGS).associateBy { it.key }

fun tagLabel(key: String): String = ALL_TAGS[key]?.label ?: key.replace('_', ' ')

/** Which mood a tag belongs to (null for body tags). */
fun moodOfTag(key: String): Mood? = Mood.entries.firstOrNull { m -> m.tags.any { it.key == key } }

/** Readable text on top of a mood color. */
fun Mood.onColor(): Color = if (this == Mood.BRIGHT || this == Mood.DRAINED) Color(0xFF1F1F1F) else Color.White

/**
 * Each sub-mood gets its own shade of its parent mood's color (darker -> lighter in list order),
 * so details read as "belongs to Bright" without saying it. Body tags are blue-grey.
 */
fun tagColor(key: String): Color {
    val m = moodOfTag(key) ?: return Color(0xFF78909C)
    val n = m.tags.size
    val i = m.tags.indexOfFirst { it.key == key }
    val f = if (n <= 1) 0f else -0.5f + 1f * i / (n - 1)
    return if (f < 0) lerp(m.color, Color.Black, -f * 0.7f) else lerp(m.color, Color.White, f * 0.75f)
}
