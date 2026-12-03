package com.yuvaranjan.classscoreboard

import android.content.Context
import android.view.Gravity

/**
 * Anchor corners for the floating scoreboard overlay, ordered clockwise/counter-clockwise
 * matching the Move action cycle: Top-Right -> Top-Left -> Bottom-Left -> Bottom-Right.
 */
enum class Corner(
    val index: Int,
    val label: String,
    val gravity: Int,
    val isBottom: Boolean
) {
    TOP_RIGHT(0, "Top-Right", Gravity.TOP or Gravity.END, false),
    TOP_LEFT(1, "Top-Left", Gravity.TOP or Gravity.START, false),
    BOTTOM_LEFT(2, "Bottom-Left", Gravity.BOTTOM or Gravity.START, true),
    BOTTOM_RIGHT(3, "Bottom-Right", Gravity.BOTTOM or Gravity.END, true);

    fun next(): Corner = fromIndex((index + 1) % entries.size)

    companion object {
        fun fromIndex(index: Int): Corner {
            return entries.firstOrNull { it.index == index } ?: TOP_RIGHT
        }
    }
}

/**
 * SharedPreferences-backed persistence for scoreboard scores, team labels,
 * anchor corner, and collapsed dot state.
 */
class ScoreStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var scoreA: Int
        get() = prefs.getInt(KEY_SCORE_A, 0).coerceAtLeast(0)
        set(value) {
            prefs.edit().putInt(KEY_SCORE_A, value.coerceAtLeast(0)).apply()
        }

    var scoreB: Int
        get() = prefs.getInt(KEY_SCORE_B, 0).coerceAtLeast(0)
        set(value) {
            prefs.edit().putInt(KEY_SCORE_B, value.coerceAtLeast(0)).apply()
        }

    var teamAName: String
        get() = prefs.getString(KEY_TEAM_A_NAME, DEFAULT_TEAM_A)
            ?.takeIf { it.isNotBlank() } ?: DEFAULT_TEAM_A
        set(value) {
            val sanitized = value.trim().ifEmpty { DEFAULT_TEAM_A }
            prefs.edit().putString(KEY_TEAM_A_NAME, sanitized).apply()
        }

    var teamBName: String
        get() = prefs.getString(KEY_TEAM_B_NAME, DEFAULT_TEAM_B)
            ?.takeIf { it.isNotBlank() } ?: DEFAULT_TEAM_B
        set(value) {
            val sanitized = value.trim().ifEmpty { DEFAULT_TEAM_B }
            prefs.edit().putString(KEY_TEAM_B_NAME, sanitized).apply()
        }

    var corner: Corner
        get() = Corner.fromIndex(prefs.getInt(KEY_CORNER_INDEX, Corner.TOP_RIGHT.index))
        set(value) {
            prefs.edit().putInt(KEY_CORNER_INDEX, value.index).apply()
        }

    var isCollapsed: Boolean
        get() = prefs.getBoolean(KEY_IS_COLLAPSED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_IS_COLLAPSED, value).apply()
        }

    fun incrementA(): Int {
        val next = scoreA + 1
        scoreA = next
        return next
    }

    fun incrementB(): Int {
        val next = scoreB + 1
        scoreB = next
        return next
    }

    fun decrementA(): Int {
        val next = (scoreA - 1).coerceAtLeast(0)
        scoreA = next
        return next
    }

    fun decrementB(): Int {
        val next = (scoreB - 1).coerceAtLeast(0)
        scoreB = next
        return next
    }

    fun resetScores() {
        prefs.edit()
            .putInt(KEY_SCORE_A, 0)
            .putInt(KEY_SCORE_B, 0)
            .apply()
    }

    fun cycleCorner(): Corner {
        val nextCorner = corner.next()
        corner = nextCorner
        return nextCorner
    }

    companion object {
        private const val PREFS_NAME = "class_scoreboard_prefs"
        private const val KEY_SCORE_A = "score_a"
        private const val KEY_SCORE_B = "score_b"
        private const val KEY_TEAM_A_NAME = "team_a_name"
        private const val KEY_TEAM_B_NAME = "team_b_name"
        private const val KEY_CORNER_INDEX = "corner_index"
        private const val KEY_IS_COLLAPSED = "is_collapsed"

        const val DEFAULT_TEAM_A = "TEAM A"
        const val DEFAULT_TEAM_B = "TEAM B"
    }
}
