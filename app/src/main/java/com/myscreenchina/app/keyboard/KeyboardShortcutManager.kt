package com.myscreenchina.app.keyboard

import android.content.Context
import android.view.KeyEvent

enum class ShortcutAction(
    val prefKey: String,
    val label: String,
    val defaultKeyCode: Int,
    val allowRepeat: Boolean = false
) {
    PLAY_PAUSE("play_pause", "재생 / 일시정지", KeyEvent.KEYCODE_SPACE, false),
    TOGGLE_FULLSCREEN("toggle_fullscreen", "전체화면 전환", KeyEvent.KEYCODE_ENTER, false),
    JUMP_BACK("jump_back", "뒤로 점프", KeyEvent.KEYCODE_DPAD_LEFT, true),
    JUMP_FORWARD("jump_forward", "앞으로 점프", KeyEvent.KEYCODE_DPAD_RIGHT, true),
    VOLUME_UP("volume_up", "음량 증가", KeyEvent.KEYCODE_DPAD_UP, true),
    VOLUME_DOWN("volume_down", "음량 감소", KeyEvent.KEYCODE_DPAD_DOWN, true),
    SET_AB_START("set_ab_start", "구간반복 시작점(A) 지정", KeyEvent.KEYCODE_W, false),
    MOVE_AB_START_BACK("move_ab_start_back", "구간반복 시작점(A) 뒤로 이동", KeyEvent.KEYCODE_Q, true),
    MOVE_AB_START_FORWARD("move_ab_start_forward", "구간반복 시작점(A) 앞으로 이동", KeyEvent.KEYCODE_E, true),
    SET_AB_END("set_ab_end", "구간반복 끝점(B) 지정", KeyEvent.KEYCODE_S, false),
    MOVE_AB_END_BACK("move_ab_end_back", "구간반복 끝점(B) 뒤로 이동", KeyEvent.KEYCODE_A, true),
    MOVE_AB_END_FORWARD("move_ab_end_forward", "구간반복 끝점(B) 앞으로 이동", KeyEvent.KEYCODE_D, true),
    TOGGLE_AB_REPEAT("toggle_ab_repeat", "구간반복 On/Off", KeyEvent.KEYCODE_X, false),
    JUMP_UNIT_DECREASE("jump_unit_dec", "점프시간 작게", KeyEvent.KEYCODE_COMMA, false),
    JUMP_UNIT_INCREASE("jump_unit_inc", "점프시간 크게", KeyEvent.KEYCODE_PERIOD, false),
    FINE_STEP_DECREASE("fine_step_dec", "구간반복 미세조정 시간 작게", KeyEvent.KEYCODE_LEFT_BRACKET, false),
    FINE_STEP_INCREASE("fine_step_inc", "구간반복 미세조정 시간 크게", KeyEvent.KEYCODE_RIGHT_BRACKET, false),
    SPEED_DECREASE("speed_dec", "재생속도 느리게", KeyEvent.KEYCODE_MINUS, false),
    SPEED_INCREASE("speed_inc", "재생속도 빠르게", KeyEvent.KEYCODE_EQUALS, false),
    GEMINI_FULL_SUBTITLE("gemini_full", "전체 자막 제미나이", KeyEvent.KEYCODE_M, false),
    COPY_FULL_SUBTITLE("copy_full", "전체 자막 복사", KeyEvent.KEYCODE_N, false)
}

class KeyboardShortcutManager(context: Context) {

    companion object {
        const val KEYCODE_UNASSIGNED = -1
        private const val PREF_NAME = "myscreenchina_shortcuts"

        val SELECTABLE_KEYS: List<Int> = listOf(
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_TAB,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_B, KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_D,
            KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_H,
            KeyEvent.KEYCODE_I, KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_L,
            KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_O, KeyEvent.KEYCODE_P,
            KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_T,
            KeyEvent.KEYCODE_U, KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_X,
            KeyEvent.KEYCODE_Y, KeyEvent.KEYCODE_Z,
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7,
            KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_9,
            KeyEvent.KEYCODE_COMMA,
            KeyEvent.KEYCODE_PERIOD,
            KeyEvent.KEYCODE_LEFT_BRACKET,
            KeyEvent.KEYCODE_RIGHT_BRACKET,
            KeyEvent.KEYCODE_MINUS,
            KeyEvent.KEYCODE_EQUALS,
            KeyEvent.KEYCODE_SEMICOLON,
            KeyEvent.KEYCODE_APOSTROPHE,
            KeyEvent.KEYCODE_SLASH,
            KeyEvent.KEYCODE_BACKSLASH,
            KeyEvent.KEYCODE_GRAVE,
            KeyEvent.KEYCODE_DEL,
            KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_PAGE_DOWN
        )

        fun isBindableKey(keyCode: Int): Boolean {
            if (keyCode <= 0) return false
            return when (keyCode) {
                KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_HOME,
                KeyEvent.KEYCODE_POWER,
                KeyEvent.KEYCODE_APP_SWITCH,
                KeyEvent.KEYCODE_VOLUME_UP,
                KeyEvent.KEYCODE_VOLUME_DOWN,
                KeyEvent.KEYCODE_VOLUME_MUTE,
                KeyEvent.KEYCODE_SHIFT_LEFT,
                KeyEvent.KEYCODE_SHIFT_RIGHT,
                KeyEvent.KEYCODE_CTRL_LEFT,
                KeyEvent.KEYCODE_CTRL_RIGHT,
                KeyEvent.KEYCODE_ALT_LEFT,
                KeyEvent.KEYCODE_ALT_RIGHT,
                KeyEvent.KEYCODE_META_LEFT,
                KeyEvent.KEYCODE_META_RIGHT,
                KeyEvent.KEYCODE_CAPS_LOCK,
                KeyEvent.KEYCODE_ESCAPE -> false
                else -> true
            }
        }

        fun normalizeKeyCode(keyCode: Int): Int {
            return when (keyCode) {
                KeyEvent.KEYCODE_NUMPAD_ENTER -> KeyEvent.KEYCODE_ENTER
                KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> KeyEvent.KEYCODE_MINUS
                KeyEvent.KEYCODE_NUMPAD_ADD -> KeyEvent.KEYCODE_EQUALS
                else -> keyCode
            }
        }

        fun keyCodeToDisplayName(keyCode: Int): String {
            if (keyCode == KEYCODE_UNASSIGNED) return "미지정"
            return when (keyCode) {
                KeyEvent.KEYCODE_SPACE -> "Space"
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "Enter"
                KeyEvent.KEYCODE_TAB -> "Tab"
                KeyEvent.KEYCODE_DPAD_LEFT -> "← (왼쪽)"
                KeyEvent.KEYCODE_DPAD_RIGHT -> "→ (오른쪽)"
                KeyEvent.KEYCODE_DPAD_UP -> "↑ (위쪽)"
                KeyEvent.KEYCODE_DPAD_DOWN -> "↓ (아래쪽)"
                KeyEvent.KEYCODE_COMMA -> ","
                KeyEvent.KEYCODE_PERIOD -> "."
                KeyEvent.KEYCODE_LEFT_BRACKET -> "["
                KeyEvent.KEYCODE_RIGHT_BRACKET -> "]"
                KeyEvent.KEYCODE_MINUS -> "-"
                KeyEvent.KEYCODE_EQUALS -> "="
                KeyEvent.KEYCODE_SEMICOLON -> ";"
                KeyEvent.KEYCODE_APOSTROPHE -> "'"
                KeyEvent.KEYCODE_SLASH -> "/"
                KeyEvent.KEYCODE_BACKSLASH -> "\\"
                KeyEvent.KEYCODE_GRAVE -> "`"
                KeyEvent.KEYCODE_DEL -> "Backspace"
                KeyEvent.KEYCODE_FORWARD_DEL -> "Delete"
                KeyEvent.KEYCODE_PAGE_UP -> "Page Up"
                KeyEvent.KEYCODE_PAGE_DOWN -> "Page Down"
                else -> {
                    val raw = KeyEvent.keyCodeToString(keyCode)
                    if (raw.startsWith("KEYCODE_")) {
                        raw.removePrefix("KEYCODE_")
                    } else {
                        "Key#$keyCode"
                    }
                }
            }
        }
    }

    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val keyMap = LinkedHashMap<ShortcutAction, Int>()

    init {
        reload()
    }

    fun reload() {
        keyMap.clear()
        for (action in ShortcutAction.values()) {
            val saved = prefs.getInt(action.prefKey, action.defaultKeyCode)
            keyMap[action] = saved
        }
    }

    fun getKeyCode(action: ShortcutAction): Int {
        return keyMap[action] ?: action.defaultKeyCode
    }

    fun findActionForKeyCode(rawKeyCode: Int): ShortcutAction? {
        if (rawKeyCode <= 0) return null
        // Check exact key first, then normalized alias (e.g., Numpad Enter -> Enter)
        keyMap.entries.firstOrNull { it.value == rawKeyCode }?.let { return it.key }
        val normalized = normalizeKeyCode(rawKeyCode)
        if (normalized != rawKeyCode) {
            return keyMap.entries.firstOrNull { it.value == normalized }?.key
        }
        return null
    }

    /**
     * Assigns [keyCode] to [action]. If another action already used [keyCode],
     * unbinds the previous action and returns it so the UI can notify the user.
     */
    fun setKeyCode(action: ShortcutAction, keyCode: Int): ShortcutAction? {
        val editor = prefs.edit()
        var displaced: ShortcutAction? = null

        if (keyCode != KEYCODE_UNASSIGNED) {
            for ((existingAction, existingKey) in keyMap) {
                if (existingAction != action && existingKey == keyCode) {
                    keyMap[existingAction] = KEYCODE_UNASSIGNED
                    editor.putInt(existingAction.prefKey, KEYCODE_UNASSIGNED)
                    displaced = existingAction
                }
            }
        }

        keyMap[action] = keyCode
        editor.putInt(action.prefKey, keyCode)
        editor.apply()
        return displaced
    }

    fun resetDefaults() {
        val editor = prefs.edit()
        for (action in ShortcutAction.values()) {
            keyMap[action] = action.defaultKeyCode
            editor.putInt(action.prefKey, action.defaultKeyCode)
        }
        editor.apply()
    }
}
