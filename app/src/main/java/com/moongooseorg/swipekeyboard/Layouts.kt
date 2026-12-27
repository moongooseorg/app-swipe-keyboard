package com.moongooseorg.swipekeyboard

import android.graphics.RectF

enum class KeyType { CHAR, SHIFT, BACKSPACE, NUMBERS, LETTERS, SPACE, ENTER }

enum class Mode { LETTERS, NUMBERS }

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
    private const val KEYPAD_ROW_DP = 65f
    private const val SIDE_WEIGHT = 1.25f
    private const val DIGIT_WEIGHT = 2.5f

    private fun chars(s: String, popups: String? = null): List<Key> =
        s.mapIndexed { i, c -> Key(KeyType.CHAR, c.toString(), popup = popups?.getOrNull(i)?.toString()?.ifBlank { null }) }

    private fun numberRow() = KeyRow(chars("1234567890", "!@#\$%^&*()"), NUMBER_ROW_DP)

    private fun backspace() = Key(KeyType.BACKSPACE, "", weight = 1.5f)

    private fun bottomRow(modeKey: Key) = KeyRow(
        listOf(
            modeKey,
            Key(KeyType.CHAR, ","),
            Key(KeyType.SPACE, "", output = " ", weight = 5f),
            Key(KeyType.CHAR, ".", popup = "?"),
            Key(KeyType.ENTER, "", weight = 1.5f)
        ),
        ROW_DP
    )

    private fun side(label: String) = Key(KeyType.CHAR, label, weight = SIDE_WEIGHT)

    private fun keypadRow(left: Key, middle: String, popups: String, right: Key) = KeyRow(
        listOf(left) + middle.mapIndexed { i, c ->
            Key(KeyType.CHAR, c.toString(), popup = popups[i].toString().ifBlank { null }, weight = DIGIT_WEIGHT)
        } + right,
        KEYPAD_ROW_DP
    )

    fun build(mode: Mode): List<KeyRow> = when (mode) {
        Mode.LETTERS -> listOf(
            numberRow(),
            KeyRow(chars("qwertyuiop", "`~-_=+[]{}"), ROW_DP),
            KeyRow(chars("asdfghjkl", "   \\|;:'\""), ROW_DP, padStart = 0.5f),
            KeyRow(listOf(Key(KeyType.SHIFT, "", weight = 1.5f)) + chars("zxcvbnm", "    <>/") + backspace(), ROW_DP),
            bottomRow(Key(KeyType.NUMBERS, "123", weight = 1.5f))
        )
        Mode.NUMBERS -> listOf(
            keypadRow(side("+"), "789", "&*(", Key(KeyType.BACKSPACE, "", weight = SIDE_WEIGHT)),
            keypadRow(side("-"), "456", "$%^", Key(KeyType.SPACE, "space", output = " ", weight = SIDE_WEIGHT)),
            keypadRow(side("/"), "123", "!@#", side(":")),
            keypadRow(
                Key(KeyType.LETTERS, "ABC", weight = SIDE_WEIGHT), ",0.", " ) ",
                Key(KeyType.ENTER, "", weight = SIDE_WEIGHT)
            )
        )
    }
}
