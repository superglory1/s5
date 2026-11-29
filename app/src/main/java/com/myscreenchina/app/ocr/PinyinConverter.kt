package com.myscreenchina.app.ocr

import net.sourceforge.pinyin4j.PinyinHelper
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType

object PinyinConverter {

    private val format = HanyuPinyinOutputFormat().apply {
        caseType = HanyuPinyinCaseType.LOWERCASE
        toneType = HanyuPinyinToneType.WITH_TONE_MARK
        vCharType = HanyuPinyinVCharType.WITH_U_UNICODE
    }

    fun toPinyin(text: String): String {
        if (text.isBlank()) return ""
        val sb = StringBuilder()
        var lastWasSpace = true
        for (ch in text) {
            if (isChineseChar(ch)) {
                val py = try {
                    PinyinHelper.toHanyuPinyinStringArray(ch, format)?.firstOrNull()
                } catch (_: Exception) {
                    null
                }
                if (py != null) {
                    if (!lastWasSpace) sb.append(' ')
                    sb.append(py)
                    lastWasSpace = false
                } else {
                    sb.append(ch)
                    lastWasSpace = false
                }
            } else if (ch.isWhitespace()) {
                if (!lastWasSpace) {
                    sb.append("  ")
                    lastWasSpace = true
                }
            } else {
                sb.append(ch)
                lastWasSpace = false
            }
        }
        return sb.toString().trim()
    }

    fun isChineseChar(ch: Char): Boolean {
        return ch in '\u4E00'..'\u9FFF'
    }
}
