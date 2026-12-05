package com.moongooseorg.swipekeyboard

import android.graphics.RectF

enum class KeyType { CHAR, SHIFT, BACKSPACE, SYMBOLS, SYMBOLS2, LETTERS, SPACE, ENTER }

enum class Mode { LETTERS, SYMBOLS, SYMBOLS2 }

enum class ShiftState { OFF, ON, LOCKED }

class Key(
    val type: KeyType,
    val label: String,
    val output: String = label,
    val popup: String? = null,
    val weight: Float = 1f
) {
    val rect = RectF()
    val isLetter: Boolean = type == KeyType.CHAR && output.length == 1 && output[0] in 'a'..'z'
}

class KeyRow(val keys: List<Key>, val heightDp: Float, val padStart: Float = 0f)

object Layouts {
    private const val NUMBER_ROW_DP = 44f
    private const val ROW_DP = 54f

    private fun chars(s: String, popups: String? = null): List<Key> =
        s.mapIndexed { i, c -> Key(KeyType.CHAR, c.toString(), popup = popups?.getOrNull(i)?.toString()) }

    private fun numberRow() = KeyRow(chars("1234567890"), NUMBER_ROW_DP)

    private fun backspace() = Key(KeyType.BACKSPACE, "", weight = 1.5f)

    private fun bottomRow(modeKey: Key) = KeyRow(
        listOf(
            modeKey,
            Key(KeyType.CHAR, ",", popup = "!"),
            Key(KeyType.SPACE, "", output = " ", weight = 5f),
            Key(KeyType.CHAR, ".", popup = "?"),
            Key(KeyType.ENTER, "", weight = 1.5f)
        ),
        ROW_DP
    )

    fun build(mode: Mode): List<KeyRow> = when (mode) {
        Mode.LETTERS -> listOf(
            numberRow(),
            KeyRow(chars("qwertyuiop", "%^~|[]<>{}"), ROW_DP),
            KeyRow(chars("asdfghjkl", "@#&*-+=()"), ROW_DP, padStart = 0.5f),
            KeyRow(listOf(Key(KeyType.SHIFT, "", weight = 1.5f)) + chars("zxcvbnm", "_\$\"':;/") + backspace(), ROW_DP),
            bottomRow(Key(KeyType.SYMBOLS, "?123", weight = 1.5f))
        )
        Mode.SYMBOLS -> listOf(
            numberRow(),
            KeyRow(chars("@#\$_&-+()/"), ROW_DP),
            KeyRow(chars("%^~|[]<>{}"), ROW_DP),
            KeyRow(listOf(Key(KeyType.SYMBOLS2, "=\\<", weight = 1.5f)) + chars("*\"':;!?") + backspace(), ROW_DP),
            bottomRow(Key(KeyType.LETTERS, "ABC", weight = 1.5f))
        )
        Mode.SYMBOLS2 -> listOf(
            numberRow(),
            KeyRow(chars("`•√π÷×∆£€¥"), ROW_DP),
            KeyRow(chars("¢°©®™§¶✓¿¡"), ROW_DP),
            KeyRow(listOf(Key(KeyType.SYMBOLS, "?123", weight = 1.5f)) + chars("\\«»…¬±µ") + backspace(), ROW_DP),
            bottomRow(Key(KeyType.LETTERS, "ABC", weight = 1.5f))
        )
    }
}
