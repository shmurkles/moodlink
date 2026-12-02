package app.moodlink

import androidx.compose.ui.graphics.Color

/**
 * Nine moods: a 3x3 grid, detailed enough to be useful, few enough to tap in a second.
 * Rows go from good to rough. Keep keys/valence in sync with server pb_hooks/utils.js.
 */
enum class Mood(val key: String, val emoji: String, val label: String, val valence: Int, val color: Color) {
    JOYFUL("joyful", "😄", "Joyful", 2, Color(0xFFF4C430)),
    CONTENT("content", "🙂", "Content", 1, Color(0xFF7CB342)),
    CALM("calm", "😌", "Calm", 1, Color(0xFF4FC3F7)),

    TIRED("tired", "😴", "Tired", 0, Color(0xFF9575CD)),
    MEH("meh", "😐", "Meh", 0, Color(0xFF90A4AE)),
    ANXIOUS("anxious", "😟", "Anxious", -1, Color(0xFFFFA726)),

    FRUSTRATED("frustrated", "😤", "Frustrated", -1, Color(0xFFFF7043)),
    SAD("sad", "😢", "Sad", -2, Color(0xFF5C6BC0)),
    OVERWHELMED("overwhelmed", "😩", "Overwhelmed", -2, Color(0xFFE53935));

    companion object {
        fun of(key: String?): Mood? = entries.firstOrNull { it.key == key }
    }
}
