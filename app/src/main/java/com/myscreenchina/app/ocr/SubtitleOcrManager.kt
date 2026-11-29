package com.myscreenchina.app.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.view.TextureView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.util.concurrent.atomic.AtomicBoolean

class SubtitleOcrManager {

    private val recognizer = TextRecognition.getClient(
        ChineseTextRecognizerOptions.Builder().build()
    )

    private val isBusy = AtomicBoolean(false)
    private val maskPaint = Paint().apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }

    // Default ROI tailored to Chinese drama hardcoded subtitles
    var roiTopPercent: Float = 0.78f
    var roiBottomPercent: Float = 0.97f
    var roiLeftPercent: Float = 0.06f
    var roiRightPercent: Float = 0.94f

    // Normalized (0f..1f) exclusion zones relative to the full video frame
    var exclusionZones: List<OcrExclusionZone> = emptyList()

    private data class CroppedFrame(
        val bitmap: Bitmap,
        val cropLeftPx: Int,
        val cropTopPx: Int,
        val fullWidthPx: Int,
        val fullHeightPx: Int,
        val localExclusionRects: List<Rect>
    )

    fun scanFrame(
        textureView: TextureView?,
        onResult: (chineseText: String, pinyinText: String) -> Unit,
        onError: ((String) -> Unit)? = null
    ) {
        if (textureView == null || !textureView.isAvailable || textureView.width <= 0 || textureView.height <= 0) {
            onError?.invoke("영상 화면이 아직 준비되지 않았습니다.")
            return
        }
        if (!isBusy.compareAndSet(false, true)) {
            return
        }

        val targetW = minOf(textureView.width, 960)
        val targetH = (textureView.height * (targetW.toFloat() / textureView.width)).toInt().coerceAtLeast(100)
        val fullBitmap = textureView.getBitmap(targetW, targetH)
        if (fullBitmap == null) {
            isBusy.set(false)
            onError?.invoke("프레임 캡처에 실패했습니다.")
            return
        }

        val frame = cropAndMaskSubtitleRegion(fullBitmap)
        fullBitmap.recycle()

        val inputImage = InputImage.fromBitmap(frame.bitmap, 0)
        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                val extracted = extractCleanChineseLines(visionText, frame.localExclusionRects)
                val pinyin = if (extracted.isNotEmpty()) PinyinConverter.toPinyin(extracted) else ""
                frame.bitmap.recycle()
                isBusy.set(false)
                onResult(extracted, pinyin)
            }
            .addOnFailureListener { e ->
                frame.bitmap.recycle()
                isBusy.set(false)
                onError?.invoke(e.localizedMessage ?: "자막 OCR 오류")
            }
    }

    private fun cropAndMaskSubtitleRegion(src: Bitmap): CroppedFrame {
        val w = src.width
        val h = src.height
        val left = (w * roiLeftPercent).toInt().coerceIn(0, w - 1)
        val right = (w * roiRightPercent).toInt().coerceIn(left + 1, w)
        val top = (h * roiTopPercent).toInt().coerceIn(0, h - 1)
        val bottom = (h * roiBottomPercent).toInt().coerceIn(top + 1, h)

        val cropW = right - left
        val cropH = bottom - top
        val rawCrop = Bitmap.createBitmap(src, left, top, cropW, cropH)
        val mutableCrop = if (rawCrop.isMutable) rawCrop else rawCrop.copy(Bitmap.Config.ARGB_8888, true).also {
            rawCrop.recycle()
        }

        val localExclusions = mutableListOf<Rect>()
        val activeZones = exclusionZones
        if (activeZones.isNotEmpty()) {
            val canvas = Canvas(mutableCrop)
            for (z in activeZones) {
                val n = z.normalized()
                val exLeft = ((w * n.left).toInt() - left).coerceIn(0, cropW)
                val exRight = ((w * n.right).toInt() - left).coerceIn(0, cropW)
                val exTop = ((h * n.top).toInt() - top).coerceIn(0, cropH)
                val exBottom = ((h * n.bottom).toInt() - top).coerceIn(0, cropH)
                if (exRight > exLeft && exBottom > exTop) {
                    val rect = Rect(exLeft, exTop, exRight, exBottom)
                    localExclusions.add(rect)
                    // Black out pixels inside excluded zone so ML Kit never reads logos/titles
                    canvas.drawRect(rect, maskPaint)
                }
            }
        }

        return CroppedFrame(
            bitmap = mutableCrop,
            cropLeftPx = left,
            cropTopPx = top,
            fullWidthPx = w,
            fullHeightPx = h,
            localExclusionRects = localExclusions
        )
    }

    private fun extractCleanChineseLines(visionText: Text, exclusions: List<Rect>): String {
        val keptLines = mutableListOf<String>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val lineText = if (exclusions.isEmpty()) {
                    line.text.trim()
                } else {
                    val sb = StringBuilder()
                    for (el in line.elements) {
                        val box = el.boundingBox
                        if (box != null && isInsideAnyExclusion(box, exclusions)) {
                            continue
                        }
                        sb.append(el.text)
                    }
                    sb.toString().trim()
                }
                if (lineText.isNotEmpty() && lineText.any { PinyinConverter.isChineseChar(it) }) {
                    keptLines.add(lineText)
                }
            }
        }
        return keptLines.joinToString(" ").replace(Regex("\\s+"), " ").trim()
    }

    private fun isInsideAnyExclusion(box: Rect, exclusions: List<Rect>): Boolean {
        val cx = box.centerX()
        val cy = box.centerY()
        return exclusions.any { ex -> ex.contains(cx, cy) }
    }

    fun close() {
        try {
            recognizer.close()
        } catch (_: Exception) {
        }
    }
}
