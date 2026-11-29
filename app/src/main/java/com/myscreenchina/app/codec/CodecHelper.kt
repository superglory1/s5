package com.myscreenchina.app.codec

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Environment
import android.widget.Toast

object CodecHelper {

    data class TrackCodecInfo(
        val trackType: String,
        val mimeType: String,
        val isSupportedByDevice: Boolean
    )

    data class CodecDiagnosis(
        val tracks: List<TrackCodecInfo>,
        val hasUnsupportedTrack: Boolean,
        val summaryText: String
    )

    // Trusted open-source codec download / reference endpoints
    const val FFMPEG_CODEC_RELEASE_URL = "https://github.com/androidx/media/releases"
    const val CUSTOM_CODEC_PACK_URL = "https://github.com/USBhost/MX_FFmpeg/releases"
    const val VLC_PLAY_STORE_URL = "https://play.google.com/store/apps/details?id=org.videolan.vlc"

    fun inspectVideoCodecs(context: Context, uri: Uri): CodecDiagnosis {
        val extractor = MediaExtractor()
        val tracks = mutableListOf<TrackCodecInfo>()
        return try {
            extractor.setDataSource(context, uri, null)
            val codecList = MediaCodecList(MediaCodecList.ALL_CODECS)
            val count = extractor.trackCount
            for (i in 0 until count) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: "unknown"
                val kind = when {
                    mime.startsWith("video/") -> "비디오"
                    mime.startsWith("audio/") -> "오디오"
                    else -> "기타"
                }
                val supported = isMimeSupported(codecList, format, mime)
                tracks.add(TrackCodecInfo(kind, mime, supported))
            }

            val unsupported = tracks.any { !it.isSupportedByDevice && (it.trackType == "비디오" || it.trackType == "오디오") }
            val report = buildString {
                if (tracks.isEmpty()) {
                    append("트랙 정보를 읽을 수 없습니다. (컨테이너 포맷 미지원 가능)")
                } else {
                    tracks.forEach { t ->
                        val badge = if (t.isSupportedByDevice) "✅ 지원됨" else "⚠ 코덱 필요"
                        append("[${t.trackType}] ${t.mimeType} -> $badge\n")
                    }
                    if (unsupported) {
                        append("\n⚠ 기기에 일부 코덱이 없습니다. 소프트웨어 디코더 폴백을 켜거나 아래 코덱 팩을 다운로드하세요.")
                    } else {
                        append("\n✅ 모든 비디오/오디오 코덱이 정상적으로 지원됩니다.")
                    }
                }
            }.trim()
            CodecDiagnosis(tracks, unsupported, report)
        } catch (e: Exception) {
            CodecDiagnosis(
                emptyList(),
                true,
                "코덱 분석 중 오류 발생: ${e.localizedMessage}\n기기가 해당 컨테이너/코덱을 기본 지원하지 않을 수 있습니다."
            )
        } finally {
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun isMimeSupported(codecList: MediaCodecList, format: MediaFormat, mime: String): Boolean {
        val decoderName = try {
            codecList.findDecoderForFormat(format)
        } catch (_: Exception) {
            null
        }
        if (decoderName != null) return true
        return codecList.codecInfos.any { info ->
            !info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
        }
    }

    fun openCodecDownloadPage(context: Context, url: String, title: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            Toast.makeText(context, "$title 페이지로 이동합니다.", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(context, "브라우저를 열 수 없습니다: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
        }
    }

    fun enqueueDirectCodecDownload(context: Context, fileUrl: String, fileName: String) {
        try {
            val req = DownloadManager.Request(Uri.parse(fileUrl))
                .setTitle("MyScreenChina 코덱 다운로드")
                .setDescription(fileName)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(req)
            Toast.makeText(context, "다운로드 폴더에 코덱 다운로드를 시작했습니다.", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            openCodecDownloadPage(context, fileUrl, fileName)
        }
    }
}
