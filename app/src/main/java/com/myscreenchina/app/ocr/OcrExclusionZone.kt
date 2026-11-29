package com.myscreenchina.app.ocr

import org.json.JSONArray
import org.json.JSONObject

/**
 * Normalized rectangle (0f..1f) relative to the actual video frame.
 * Pixels inside this rectangle are blacked out before OCR and any overlapping
 * recognized elements are filtered out.
 */
data class OcrExclusionZone(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    fun normalized(): OcrExclusionZone {
        val l = minOf(left, right).coerceIn(0f, 1f)
        val r = maxOf(left, right).coerceIn(0f, 1f)
        val t = minOf(top, bottom).coerceIn(0f, 1f)
        val b = maxOf(top, bottom).coerceIn(0f, 1f)
        return OcrExclusionZone(l, t, r, b)
    }

    fun isValid(): Boolean = (right - left) >= 0.02f && (bottom - top) >= 0.02f

    fun contains(nx: Float, ny: Float): Boolean {
        return nx in left..right && ny in top..bottom
    }

    companion object {
        // Covers bottom-right drama title & episode watermark (e.g., 猎场 / 第一集)
        val PRESET_BOTTOM_RIGHT = OcrExclusionZone(0.78f, 0.62f, 1.0f, 1.0f)
        // Covers bottom-left logo / watermark
        val PRESET_BOTTOM_LEFT = OcrExclusionZone(0.0f, 0.62f, 0.22f, 1.0f)

        fun toJson(zones: List<OcrExclusionZone>): String {
            val arr = JSONArray()
            for (z in zones) {
                val n = z.normalized()
                arr.put(
                    JSONObject().apply {
                        put("l", n.left.toDouble())
                        put("t", n.top.toDouble())
                        put("r", n.right.toDouble())
                        put("b", n.bottom.toDouble())
                    }
                )
            }
            return arr.toString()
        }

        fun fromJson(raw: String?): MutableList<OcrExclusionZone> {
            val list = mutableListOf<OcrExclusionZone>()
            if (raw.isNullOrBlank()) return list
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val zone = OcrExclusionZone(
                        left = o.optDouble("l", 0.0).toFloat(),
                        top = o.optDouble("t", 0.0).toFloat(),
                        right = o.optDouble("r", 0.0).toFloat(),
                        bottom = o.optDouble("b", 0.0).toFloat()
                    ).normalized()
                    if (zone.isValid()) {
                        list.add(zone)
                    }
                }
            } catch (_: Exception) {
            }
            return list
        }
    }
}
