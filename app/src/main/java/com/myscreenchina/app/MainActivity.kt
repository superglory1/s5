package com.myscreenchina.app

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.materialswitch.MaterialSwitch
import com.myscreenchina.app.codec.CodecHelper
import com.myscreenchina.app.databinding.ActivityMainBinding
import com.myscreenchina.app.gemini.GeminiSearchBottomSheet
import com.myscreenchina.app.history.PlaybackHistoryStore
import com.myscreenchina.app.history.RecentHistoryBottomSheet
import com.myscreenchina.app.keyboard.KeyboardShortcutManager
import com.myscreenchina.app.keyboard.KeyboardShortcutsBottomSheet
import com.myscreenchina.app.keyboard.ShortcutAction
import com.myscreenchina.app.ocr.ChineseTokenizer
import com.myscreenchina.app.ocr.OcrExclusionZone
import com.myscreenchina.app.ocr.PinyinConverter
import com.myscreenchina.app.ocr.SubtitleOcrManager
import java.util.Locale

@OptIn(UnstableApi::class)
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var audioManager: AudioManager
    private lateinit var historyStore: PlaybackHistoryStore
    private lateinit var shortcutManager: KeyboardShortcutManager
    private val ocrManager = SubtitleOcrManager()

    private var player: ExoPlayer? = null
    private var currentVideoUri: Uri? = null
    private var currentVideoTitle: String = "MyScreenChina"
    private var autoResumeLastVideo: Boolean = true
    private var hasPreparedCurrentVideo: Boolean = false
    private var lastPositionSaveTimestamp: Long = 0L

    // Playback & Learning State
    private var jumpSeconds: Int = 5
    private var playbackSpeed: Float = 1.0f
    private var fineTuneMs: Long = 100L // 0.1s default
    private var abStartMs: Long? = null
    private var abEndMs: Long? = null
    private var abRepeatEnabled: Boolean = false
    private var isFullscreen: Boolean = false
    private var isUserSeeking: Boolean = false
    private var isMuted: Boolean = false
    private var volumeBeforeMute: Int = 5
    private var swDecoderFallbackEnabled: Boolean = true
    private var videoHeightDp: Int = DEFAULT_VIDEO_HEIGHT_DP
    private var sideAbWidthDp: Int = DEFAULT_SIDE_AB_WIDTH_DP
    private var showSideAbPanel: Boolean = true
    private var suppressAbSwitchListener: Boolean = false

    // Subtitle OCR, Exclusion Zones & Word Selection State
    private var autoOcrEnabled: Boolean = true
    private var charSelectionMode: Boolean = false
    private var isOcrEditMode: Boolean = false
    private val exclusionZones = mutableListOf<OcrExclusionZone>()
    private var currentSubtitleText: String = ""
    private var currentPinyinText: String = ""
    private var currentTokens: List<String> = emptyList()
    private val selectedTokenIndices = sortedSetOf<Int>()
    private var lastOcrScanTimestamp: Long = 0L

    private val prefs by lazy { getSharedPreferences("myscreenchina_prefs", Context.MODE_PRIVATE) }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val uiTicker = object : Runnable {
        override fun run() {
            updatePlaybackProgressAndLoop()
            mainHandler.postDelayed(this, 60L)
        }
    }
    private val hideTouchFeedbackRunnable = Runnable {
        binding.tvTouchFeedback.animate()
            .alpha(0f)
            .setDuration(200L)
            .withEndAction {
                binding.tvTouchFeedback.visibility = View.GONE
                binding.tvTouchFeedback.alpha = 1f
            }
            .start()
    }

    companion object {
        private const val MIN_VIDEO_HEIGHT_DP = 140
        private const val DEFAULT_VIDEO_HEIGHT_DP = 225
        private const val MIN_SIDE_AB_WIDTH_DP = 48
        private const val DEFAULT_SIDE_AB_WIDTH_DP = 78
        private const val PREF_EXCLUSION_ZONES = "ocr_exclusion_zones"
        private const val PREF_AUTO_RESUME = "auto_resume_last_video"
        private const val PREF_SIDE_AB_WIDTH = "side_ab_width_dp"
        private const val PREF_SHOW_SIDE_AB = "show_side_ab_panel"
        private const val POSITION_SAVE_INTERVAL_MS = 2500L

        private val JUMP_OPTIONS = listOf(1, 2, 3, 5, 10, 20, 30, 60)
        private val FINE_STEP_OPTIONS = listOf(100L, 200L, 500L)
        private val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    }

    private val openVideoLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            loadVideo(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        historyStore = PlaybackHistoryStore(this)
        shortcutManager = KeyboardShortcutManager(this)

        restorePreferences()
        initPlayer()
        setupTopBar()
        setupTransportControls()
        setupVolumeControls()
        setupJumpAndSpeedChips()
        setupSubtitleControls()
        setupOcrExclusionEditor()
        setupAbRepeatControls()
        setupSideAbPanel()
        setupVideoTouchZones()
        setupVideoResizeBar()
        setupBackNavigation()

        binding.videoContainer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            syncOverlayVideoBounds()
        }

        updateAbTimeLabels()
        updateFineTuneButtonLabels()
        updateJumpButtonLabels()
        updateExclusionButtonBadge()

        tryResumeLastWatchedVideo()
    }

    override fun onStart() {
        super.onStart()
        mainHandler.post(uiTicker)
    }

    override fun onPause() {
        super.onPause()
        saveCurrentPlaybackPosition(force = true)
    }

    override fun onStop() {
        super.onStop()
        saveCurrentPlaybackPosition(force = true)
        mainHandler.removeCallbacks(uiTicker)
        player?.pause()
    }

    override fun onDestroy() {
        saveCurrentPlaybackPosition(force = true)
        super.onDestroy()
        mainHandler.removeCallbacks(uiTicker)
        mainHandler.removeCallbacks(hideTouchFeedbackRunnable)
        ocrManager.close()
        player?.release()
        player = null
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (currentFocus !is EditText && !isOcrEditMode && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) {
            val action = shortcutManager.findActionForKeyCode(event.keyCode)
            if (action != null) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (event.repeatCount == 0 || action.allowRepeat) {
                        executeShortcutAction(action)
                    }
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            mainHandler.postDelayed({ syncVolumeSeekBarFromSystem() }, 80L)
        }
        return super.onKeyDown(keyCode, event)
    }

    // ---------------------------------------------------------
    // Preferences & Player Initialization
    // ---------------------------------------------------------
    private fun restorePreferences() {
        autoResumeLastVideo = prefs.getBoolean(PREF_AUTO_RESUME, true)
        jumpSeconds = prefs.getInt("jump_seconds", 5)
        fineTuneMs = prefs.getLong("fine_tune_ms", 100L)
        swDecoderFallbackEnabled = prefs.getBoolean("sw_fallback", true)

        ocrManager.roiTopPercent = prefs.getFloat("roi_top", 0.78f)
        ocrManager.roiBottomPercent = prefs.getFloat("roi_bottom", 0.97f)
        ocrManager.roiLeftPercent = prefs.getFloat("roi_left", 0.06f)
        ocrManager.roiRightPercent = prefs.getFloat("roi_right", 0.94f)

        exclusionZones.clear()
        exclusionZones.addAll(OcrExclusionZone.fromJson(prefs.getString(PREF_EXCLUSION_ZONES, null)))
        ocrManager.exclusionZones = exclusionZones.toList()

        val showGuide = prefs.getBoolean("show_roi_guide", false)
        binding.ocrOverlayView.setRoi(
            ocrManager.roiLeftPercent,
            ocrManager.roiTopPercent,
            ocrManager.roiRightPercent,
            ocrManager.roiBottomPercent
        )
        binding.ocrOverlayView.setExclusionZones(exclusionZones)
        binding.ocrOverlayView.showGuide = showGuide

        videoHeightDp = prefs.getInt("video_height_dp", DEFAULT_VIDEO_HEIGHT_DP)
        showSideAbPanel = prefs.getBoolean(PREF_SHOW_SIDE_AB, true)
        sideAbWidthDp = prefs.getInt(PREF_SIDE_AB_WIDTH, DEFAULT_SIDE_AB_WIDTH_DP)
        applyVideoHeight(videoHeightDp, save = false)
        applySideAbWidth(sideAbWidthDp, save = false)
        applySideAbVisibility()
    }

    private fun initPlayer() {
        player?.release()
        val renderersFactory = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(swDecoderFallbackEnabled)

        player = ExoPlayer.Builder(this, renderersFactory).build().also { exo ->
            binding.playerView.player = exo
            exo.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    val label = if (isPlaying) "⏸ 일시정지" else "▶ 재생"
                    binding.btnPlayPause.text = label
                    binding.btnFsPlayPause.text = label
                    if (isFullscreen) {
                        binding.fullscreenOverlay.visibility = if (isPlaying) View.GONE else View.VISIBLE
                        binding.btnFsFloatingExit.visibility = if (isPlaying) View.VISIBLE else View.GONE
                    }
                    if (!isPlaying) {
                        saveCurrentPlaybackPosition(force = true)
                        if (autoOcrEnabled && !isOcrEditMode) {
                            triggerSubtitleOcr(force = true)
                        }
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) {
                        val firstReady = !hasPreparedCurrentVideo
                        hasPreparedCurrentVideo = true
                        val dur = exo.duration.coerceAtLeast(0L)
                        val cur = exo.currentPosition.coerceAtLeast(0L)
                        binding.seekBarProgress.max = dur.toInt()
                        if (!isUserSeeking) {
                            binding.seekBarProgress.progress = cur.toInt()
                            binding.tvCurrentTime.text = formatTime(cur)
                        }
                        binding.tvTotalTime.text = formatTime(dur)
                        exo.setPlaybackSpeed(playbackSpeed)
                        syncOverlayVideoBounds()
                        if (firstReady) {
                            saveCurrentPlaybackPosition(force = true)
                            if (autoOcrEnabled && !isOcrEditMode) {
                                mainHandler.postDelayed({ triggerSubtitleOcr(force = false) }, 350L)
                            }
                        }
                    } else if (playbackState == Player.STATE_ENDED) {
                        saveCurrentPlaybackPosition(force = true)
                    }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    syncOverlayVideoBounds()
                }

                override fun onPlayerError(error: PlaybackException) {
                    handlePlaybackError(error)
                }
            })
        }
    }

    private fun tryResumeLastWatchedVideo() {
        if (!autoResumeLastVideo) return
        val lastUri = historyStore.getLastVideoUri() ?: return
        if (!isUriAccessible(lastUri)) {
            historyStore.clearLastVideoUri()
            Toast.makeText(
                this,
                "최근 본 영상 파일을 찾을 수 없습니다. [열기]에서 다시 선택해주세요.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val savedPos = historyStore.getSavedPosition(lastUri)
        loadVideo(uri = lastUri, resumePositionMs = savedPos, isAutoResume = true)
    }

    private fun isUriAccessible(uri: Uri): Boolean {
        return try {
            contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun saveCurrentPlaybackPosition(force: Boolean) {
        val uri = currentVideoUri ?: return
        val exo = player ?: return
        if (!hasPreparedCurrentVideo || exo.playbackState == Player.STATE_IDLE) return

        val now = System.currentTimeMillis()
        if (!force && now - lastPositionSaveTimestamp < POSITION_SAVE_INTERVAL_MS) return
        lastPositionSaveTimestamp = now

        val pos = exo.currentPosition.coerceAtLeast(0L)
        val dur = exo.duration.coerceAtLeast(0L)
        historyStore.savePosition(uri, currentVideoTitle, pos, dur)
    }

    private fun loadVideo(
        uri: Uri,
        resumePositionMs: Long? = null,
        isAutoResume: Boolean = false
    ) {
        // Save position of previously playing video before switching
        saveCurrentPlaybackPosition(force = true)

        hasPreparedCurrentVideo = false
        currentVideoUri = uri
        currentVideoTitle = resolveFileName(uri)
        historyStore.recordVideoOpened(uri, currentVideoTitle)

        val startPos = (resumePositionMs ?: historyStore.getSavedPosition(uri)).coerceAtLeast(0L)

        binding.tvVideoPlaceholder.visibility = View.GONE
        binding.tvFsVideoTitle.text = currentVideoTitle
        binding.tvCurrentTime.text = formatTime(startPos)

        abStartMs = null
        abEndMs = null
        abRepeatEnabled = false
        syncAbSwitchState(false)
        updateAbTimeLabels()

        val diagnosis = CodecHelper.inspectVideoCodecs(this, uri)
        if (diagnosis.hasUnsupportedTrack) {
            Toast.makeText(this, "미지원 코덱이 감지되었습니다. 코덱 진단을 확인하세요.", Toast.LENGTH_LONG).show()
            showCodecHelperDialog(diagnosis.summaryText)
        }

        player?.apply {
            setMediaItem(MediaItem.fromUri(uri), startPos)
            prepare()
            setPlaybackSpeed(playbackSpeed)
            playWhenReady = true
        }

        val toastMsg = when {
            isAutoResume && startPos > 0L -> "최근 영상 이어보기: $currentVideoTitle (${formatTime(startPos)})"
            isAutoResume -> "최근 영상 열기: $currentVideoTitle"
            startPos > 0L -> "이어보기: $currentVideoTitle (${formatTime(startPos)})"
            else -> "열기 완료: $currentVideoTitle"
        }
        Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
    }

    private fun handlePlaybackError(error: PlaybackException) {
        val isCodecIssue = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
            error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED

        val extra = if (isCodecIssue) {
            "동영상 재생에 필요한 코덱이 기기에 없거나 디코더 초기화에 실패했습니다.\n오류 코드: ${error.errorCodeName}"
        } else {
            "재생 오류: ${error.errorCodeName} (${error.localizedMessage})"
        }
        showCodecHelperDialog(extra)
    }

    // ---------------------------------------------------------
    // Top Bar, Codec Helper & Settings
    // ---------------------------------------------------------
    private fun setupTopBar() {
        binding.btnOpenVideo.setOnClickListener {
            openVideoLauncher.launch(arrayOf("video/*"))
        }
        binding.btnRecentHistory.setOnClickListener {
            showRecentHistoryPopup()
        }
        binding.btnCodecHelper.setOnClickListener {
            val report = currentVideoUri?.let {
                CodecHelper.inspectVideoCodecs(this, it).summaryText
            } ?: "현재 열린 동영상이 없습니다. [열기] 버튼으로 MP4 파일을 선택하면 코덱을 자동 진단합니다."
            showCodecHelperDialog(report)
        }
        binding.btnSettings.setOnClickListener {
            showSettingsDialog()
        }
    }

    private fun showRecentHistoryPopup() {
        saveCurrentPlaybackPosition(force = true)
        RecentHistoryBottomSheet.show(
            context = this,
            historyStore = historyStore,
            currentVideoUri = currentVideoUri,
            resolveFallbackTitle = { uri -> resolveFileName(uri) },
            onResumeVideo = { entry, startFromBeginning ->
                val targetUri = entry.uri
                if (!isUriAccessible(targetUri)) {
                    historyStore.removeEntry(entry.uriString)
                    Toast.makeText(
                        this,
                        "영상 파일에 접근할 수 없어 기록에서 제거했습니다. [열기]에서 다시 선택해주세요.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@show
                }
                val resumeMs = if (startFromBeginning) 0L else entry.positionMs
                if (currentVideoUri == targetUri && hasPreparedCurrentVideo) {
                    player?.seekTo(resumeMs)
                    player?.play()
                    val msg = if (startFromBeginning) {
                        "처음부터 다시 재생: $currentVideoTitle"
                    } else {
                        "이어서 재생: $currentVideoTitle (${formatTime(resumeMs)})"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                } else {
                    loadVideo(uri = targetUri, resumePositionMs = resumeMs, isAutoResume = false)
                }
            }
        )
    }

    private fun showCodecHelperDialog(reportText: String) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_codec_helper, null)
        val tvReport = view.findViewById<TextView>(R.id.tvCodecReport)
        val switchSw = view.findViewById<MaterialSwitch>(R.id.switchSwFallback)
        val btnRetry = view.findViewById<MaterialButton>(R.id.btnRetrySwDecoder)
        val btnFfmpeg = view.findViewById<MaterialButton>(R.id.btnDownloadFfmpegCodec)
        val btnArm = view.findViewById<MaterialButton>(R.id.btnDownloadArmCodec)
        val btnVlc = view.findViewById<MaterialButton>(R.id.btnInstallVlcCodec)

        tvReport.text = reportText
        switchSw.isChecked = swDecoderFallbackEnabled

        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .setNegativeButton("닫기", null)
            .create()

        switchSw.setOnCheckedChangeListener { _, isChecked ->
            swDecoderFallbackEnabled = isChecked
            prefs.edit().putBoolean("sw_fallback", isChecked).apply()
        }

        btnRetry.setOnClickListener {
            swDecoderFallbackEnabled = true
            switchSw.isChecked = true
            prefs.edit().putBoolean("sw_fallback", true).apply()
            val pos = player?.currentPosition ?: 0L
            initPlayer()
            currentVideoUri?.let { uri ->
                hasPreparedCurrentVideo = false
                player?.setMediaItem(MediaItem.fromUri(uri), pos)
                player?.prepare()
                player?.playWhenReady = true
            }
            dialog.dismiss()
            Toast.makeText(this, "소프트웨어 디코더 폴백 모드로 재시도합니다.", Toast.LENGTH_SHORT).show()
        }

        btnFfmpeg.setOnClickListener {
            CodecHelper.openCodecDownloadPage(this, CodecHelper.FFMPEG_CODEC_RELEASE_URL, "Media3 FFmpeg 코덱")
        }
        btnArm.setOnClickListener {
            CodecHelper.openCodecDownloadPage(this, CodecHelper.CUSTOM_CODEC_PACK_URL, "Android Custom Codec 팩")
        }
        btnVlc.setOnClickListener {
            CodecHelper.openCodecDownloadPage(this, CodecHelper.VLC_PLAY_STORE_URL, "VLC 코덱 패키지")
        }

        dialog.show()
    }

    private fun showSettingsDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null)
        val switchAutoResume = view.findViewById<MaterialSwitch>(R.id.switchAutoResume)
        val tvHeightLabel = view.findViewById<TextView>(R.id.tvVideoHeightSettingLabel)
        val seekHeight = view.findViewById<SeekBar>(R.id.seekVideoHeight)
        val switchShowSideAb = view.findViewById<MaterialSwitch>(R.id.switchShowSideAb)
        val tvSideAbWidthLabel = view.findViewById<TextView>(R.id.tvSideAbWidthLabel)
        val seekSideAbWidth = view.findViewById<SeekBar>(R.id.seekSideAbWidth)
        val btnOpenKeyboardShortcuts = view.findViewById<MaterialButton>(R.id.btnOpenKeyboardShortcuts)
        val tvTop = view.findViewById<TextView>(R.id.tvRoiTopLabel)
        val seekTop = view.findViewById<SeekBar>(R.id.seekRoiTop)
        val tvBottom = view.findViewById<TextView>(R.id.tvRoiBottomLabel)
        val seekBottom = view.findViewById<SeekBar>(R.id.seekRoiBottom)
        val tvLeft = view.findViewById<TextView>(R.id.tvRoiLeftLabel)
        val seekLeft = view.findViewById<SeekBar>(R.id.seekRoiLeft)
        val tvRight = view.findViewById<TextView>(R.id.tvRoiRightLabel)
        val seekRight = view.findViewById<SeekBar>(R.id.seekRoiRight)
        val switchGuide = view.findViewById<MaterialSwitch>(R.id.switchShowRoiGuide)
        val btnOpenEditor = view.findViewById<MaterialButton>(R.id.btnOpenExclusionEditor)
        val etApiKey = view.findViewById<EditText>(R.id.etGeminiApiKey)

        val maxH = getMaxVideoHeightDp()
        seekHeight.max = (maxH - MIN_VIDEO_HEIGHT_DP).coerceAtLeast(100)
        seekHeight.progress = (videoHeightDp - MIN_VIDEO_HEIGHT_DP).coerceIn(0, seekHeight.max)
        tvHeightLabel.text = "재생 화면 높이: ${videoHeightDp}dp"

        val maxSideW = getMaxSideAbWidthDp()
        seekSideAbWidth.max = (maxSideW - MIN_SIDE_AB_WIDTH_DP).coerceAtLeast(60)
        seekSideAbWidth.progress = (sideAbWidthDp - MIN_SIDE_AB_WIDTH_DP).coerceIn(0, seekSideAbWidth.max)
        switchShowSideAb.isChecked = showSideAbPanel
        tvSideAbWidthLabel.text = "우측 구간반복 창 너비: ${sideAbWidthDp}dp"

        val curTop = (ocrManager.roiTopPercent * 100).toInt()
        val curBottom = (ocrManager.roiBottomPercent * 100).toInt()
        val curLeft = (ocrManager.roiLeftPercent * 100).toInt()
        val curRight = (ocrManager.roiRightPercent * 100).toInt()

        seekTop.progress = curTop
        seekBottom.progress = curBottom
        seekLeft.progress = curLeft
        seekRight.progress = curRight
        tvTop.text = "자막 상단 시작: $curTop%"
        tvBottom.text = "자막 하단 끝: $curBottom%"
        tvLeft.text = "자막 좌측 시작: $curLeft%"
        tvRight.text = "자막 우측 끝: $curRight%"
        switchAutoResume.isChecked = autoResumeLastVideo
        switchGuide.isChecked = prefs.getBoolean("show_roi_guide", false)
        etApiKey.setText(prefs.getString("gemini_api_key", ""))

        seekHeight.setOnSeekBarChangeListener(simpleSeekListener { p ->
            tvHeightLabel.text = "재생 화면 높이: ${MIN_VIDEO_HEIGHT_DP + p}dp"
        })
        seekSideAbWidth.setOnSeekBarChangeListener(simpleSeekListener { p ->
            tvSideAbWidthLabel.text = "우측 구간반복 창 너비: ${MIN_SIDE_AB_WIDTH_DP + p}dp"
        })
        seekTop.setOnSeekBarChangeListener(simpleSeekListener { p -> tvTop.text = "자막 상단 시작: $p%" })
        seekBottom.setOnSeekBarChangeListener(simpleSeekListener { p -> tvBottom.text = "자막 하단 끝: $p%" })
        seekLeft.setOnSeekBarChangeListener(simpleSeekListener { p -> tvLeft.text = "자막 좌측 시작: $p%" })
        seekRight.setOnSeekBarChangeListener(simpleSeekListener { p -> tvRight.text = "자막 우측 끝: $p%" })

        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .setPositiveButton("저장") { _, _ ->
                val newHeightDp = MIN_VIDEO_HEIGHT_DP + seekHeight.progress
                applyVideoHeight(newHeightDp, save = true)

                showSideAbPanel = switchShowSideAb.isChecked
                prefs.edit().putBoolean(PREF_SHOW_SIDE_AB, showSideAbPanel).apply()
                applySideAbVisibility()
                val newSideW = MIN_SIDE_AB_WIDTH_DP + seekSideAbWidth.progress
                applySideAbWidth(newSideW, save = true)

                val topVal = seekTop.progress.coerceIn(50, 92)
                val bottomVal = seekBottom.progress.coerceIn(topVal + 5, 100)
                val leftVal = seekLeft.progress.coerceIn(0, 45)
                val rightVal = seekRight.progress.coerceIn(leftVal + 20, 100)

                ocrManager.roiTopPercent = topVal / 100f
                ocrManager.roiBottomPercent = bottomVal / 100f
                ocrManager.roiLeftPercent = leftVal / 100f
                ocrManager.roiRightPercent = rightVal / 100f

                autoResumeLastVideo = switchAutoResume.isChecked
                val showGuide = switchGuide.isChecked
                binding.ocrOverlayView.setRoi(
                    ocrManager.roiLeftPercent,
                    ocrManager.roiTopPercent,
                    ocrManager.roiRightPercent,
                    ocrManager.roiBottomPercent
                )
                binding.ocrOverlayView.showGuide = showGuide
                syncOverlayVideoBounds()

                prefs.edit()
                    .putBoolean(PREF_AUTO_RESUME, autoResumeLastVideo)
                    .putFloat("roi_top", ocrManager.roiTopPercent)
                    .putFloat("roi_bottom", ocrManager.roiBottomPercent)
                    .putFloat("roi_left", ocrManager.roiLeftPercent)
                    .putFloat("roi_right", ocrManager.roiRightPercent)
                    .putBoolean("show_roi_guide", showGuide)
                    .putString("gemini_api_key", etApiKey.text.toString().trim())
                    .apply()
                Toast.makeText(this, "설정이 저장되었습니다.", Toast.LENGTH_SHORT).show()
                if (currentVideoUri != null) {
                    triggerSubtitleOcr(force = true)
                }
            }
            .setNegativeButton("취소", null)
            .create()

        btnOpenEditor.setOnClickListener {
            dialog.dismiss()
            setOcrEditMode(true)
        }

        btnOpenKeyboardShortcuts.setOnClickListener {
            dialog.dismiss()
            KeyboardShortcutsBottomSheet.show(this, shortcutManager)
        }

        dialog.show()
    }

    // ---------------------------------------------------------
    // Interactive OCR Exclusion Zone Editor
    // ---------------------------------------------------------
    private fun setupOcrExclusionEditor() {
        binding.ocrOverlayView.onZonesChanged = { updated ->
            exclusionZones.clear()
            exclusionZones.addAll(updated)
            persistAndApplyExclusions()
            Toast.makeText(this, "제외 영역 ${exclusionZones.size}개 적용됨", Toast.LENGTH_SHORT).show()
        }

        binding.btnEditExclusion.setOnClickListener {
            setOcrEditMode(!isOcrEditMode)
        }

        binding.btnPresetBottomRight.setOnClickListener {
            exclusionZones.add(OcrExclusionZone.PRESET_BOTTOM_RIGHT)
            persistAndApplyExclusions()
            Toast.makeText(this, "우측 하단 제외 영역이 추가되었습니다.", Toast.LENGTH_SHORT).show()
        }

        binding.btnPresetBottomLeft.setOnClickListener {
            exclusionZones.add(OcrExclusionZone.PRESET_BOTTOM_LEFT)
            persistAndApplyExclusions()
            Toast.makeText(this, "좌측 하단 제외 영역이 추가되었습니다.", Toast.LENGTH_SHORT).show()
        }

        binding.btnUndoExclusion.setOnClickListener {
            if (exclusionZones.isNotEmpty()) {
                exclusionZones.removeAt(exclusionZones.lastIndex)
                persistAndApplyExclusions()
                Toast.makeText(this, "마지막 제외 영역을 취소했습니다.", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnClearExclusions.setOnClickListener {
            exclusionZones.clear()
            persistAndApplyExclusions()
            Toast.makeText(this, "모든 제외 영역을 삭제했습니다.", Toast.LENGTH_SHORT).show()
        }

        binding.btnDoneExclusion.setOnClickListener {
            setOcrEditMode(false)
            if (currentVideoUri != null) {
                triggerSubtitleOcr(force = true)
            }
        }
    }

    private fun setOcrEditMode(enable: Boolean) {
        if (enable && isFullscreen) {
            setFullscreenMode(false)
        }
        isOcrEditMode = enable
        binding.ocrOverlayView.isEditMode = enable
        binding.layoutOcrEditBar.visibility = if (enable) View.VISIBLE else View.GONE
        syncOverlayVideoBounds()

        if (enable) {
            player?.pause()
            binding.btnEditExclusion.text = "편집중 ✓"
        } else {
            updateExclusionButtonBadge()
        }
    }

    private fun persistAndApplyExclusions() {
        ocrManager.exclusionZones = exclusionZones.toList()
        binding.ocrOverlayView.setExclusionZones(exclusionZones)
        prefs.edit().putString(PREF_EXCLUSION_ZONES, OcrExclusionZone.toJson(exclusionZones)).apply()
        if (!isOcrEditMode) {
            updateExclusionButtonBadge()
        }
    }

    private fun updateExclusionButtonBadge() {
        val count = exclusionZones.size
        binding.btnEditExclusion.text = if (count > 0) "🚫 제외($count)" else "🚫 제외영역"
    }

    private fun syncOverlayVideoBounds() {
        binding.videoContainer.post {
            val surface = binding.playerView.videoSurfaceView
            if (surface != null && surface.width > 0 && surface.height > 0) {
                val containerLoc = IntArray(2)
                val surfaceLoc = IntArray(2)
                binding.videoContainer.getLocationInWindow(containerLoc)
                surface.getLocationInWindow(surfaceLoc)
                val left = (surfaceLoc[0] - containerLoc[0]).toFloat()
                val top = (surfaceLoc[1] - containerLoc[1]).toFloat()
                binding.ocrOverlayView.setVideoBounds(
                    left,
                    top,
                    left + surface.width,
                    top + surface.height
                )
            } else if (binding.videoContainer.width > 0 && binding.videoContainer.height > 0) {
                binding.ocrOverlayView.setVideoBounds(
                    0f,
                    0f,
                    binding.videoContainer.width.toFloat(),
                    binding.videoContainer.height.toFloat()
                )
            }
        }
    }

    // ---------------------------------------------------------
    // Playback Transport, Volume, Jump Unit & Speed Controls
    // ---------------------------------------------------------
    private fun setupTransportControls() {
        binding.btnPlayPause.setOnClickListener { togglePlayPause() }
        binding.btnFsPlayPause.setOnClickListener { togglePlayPause() }

        binding.btnJumpBack.setOnClickListener { jumpBySeconds(-jumpSeconds) }
        binding.btnFsJumpBack.setOnClickListener { jumpBySeconds(-jumpSeconds) }

        binding.btnJumpForward.setOnClickListener { jumpBySeconds(jumpSeconds) }
        binding.btnFsJumpForward.setOnClickListener { jumpBySeconds(jumpSeconds) }

        binding.btnFullscreen.setOnClickListener { setFullscreenMode(true) }
        binding.btnFsExit.setOnClickListener { setFullscreenMode(false) }
        binding.btnFsFloatingExit.setOnClickListener { setFullscreenMode(false) }
        binding.btnFsScan.setOnClickListener { triggerSubtitleOcr(force = true) }

        binding.seekBarProgress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    binding.tvCurrentTime.text = formatTime(progress.toLong())
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = false
                val target = seekBar?.progress?.toLong() ?: 0L
                player?.seekTo(target)
                saveCurrentPlaybackPosition(force = true)
                if (autoOcrEnabled) {
                    mainHandler.postDelayed({ triggerSubtitleOcr(force = true) }, 250L)
                }
            }
        })
    }

    private fun togglePlayPause() {
        val exo = player ?: return
        if (currentVideoUri == null) {
            openVideoLauncher.launch(arrayOf("video/*"))
            return
        }
        if (exo.isPlaying) {
            exo.pause()
        } else {
            exo.play()
        }
    }

    private fun jumpBySeconds(deltaSec: Int) {
        val exo = player ?: return
        val dur = exo.duration.coerceAtLeast(0L)
        val target = (exo.currentPosition + deltaSec * 1000L).coerceIn(0L, if (dur > 0) dur else Long.MAX_VALUE)
        exo.seekTo(target)
        binding.tvCurrentTime.text = formatTime(target)
        saveCurrentPlaybackPosition(force = true)
        if (autoOcrEnabled) {
            mainHandler.postDelayed({ triggerSubtitleOcr(force = true) }, 220L)
        }
    }

    private fun setupVolumeControls() {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        binding.seekBarVolume.max = maxVol
        syncVolumeSeekBarFromSystem()

        binding.seekBarVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
                    isMuted = progress == 0
                    updateVolumeUi(progress, maxVol)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.btnMute.setOnClickListener {
            val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (isMuted || cur == 0) {
                val restore = if (volumeBeforeMute > 0) volumeBeforeMute else (maxVol / 2).coerceAtLeast(1)
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, restore, 0)
                isMuted = false
                updateVolumeUi(restore, maxVol)
            } else {
                volumeBeforeMute = cur
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                isMuted = true
                updateVolumeUi(0, maxVol)
            }
        }
    }

    private fun syncVolumeSeekBarFromSystem() {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        isMuted = curVol == 0
        updateVolumeUi(curVol, maxVol)
    }

    private fun updateVolumeUi(curVol: Int, maxVol: Int) {
        binding.seekBarVolume.progress = curVol
        val pct = ((curVol * 100f) / maxVol.coerceAtLeast(1)).toInt()
        binding.tvVolumePercent.text = "$pct%"
        binding.btnMute.text = if (curVol == 0) "🔇" else "🔊"
    }

    private fun setupJumpAndSpeedChips() {
        val jumpMap = mapOf(
            R.id.chipJump1 to 1,
            R.id.chipJump2 to 2,
            R.id.chipJump3 to 3,
            R.id.chipJump5 to 5,
            R.id.chipJump10 to 10,
            R.id.chipJump20 to 20,
            R.id.chipJump30 to 30,
            R.id.chipJump60 to 60
        )

        jumpMap.entries.firstOrNull { it.value == jumpSeconds }?.let {
            binding.chipGroupJumpUnit.check(it.key)
        }

        binding.chipGroupJumpUnit.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            jumpSeconds = jumpMap[id] ?: 5
            prefs.edit().putInt("jump_seconds", jumpSeconds).apply()
            updateJumpButtonLabels()
        }

        val speedMap = mapOf(
            R.id.chipSpeed05 to 0.5f,
            R.id.chipSpeed075 to 0.75f,
            R.id.chipSpeed1 to 1.0f,
            R.id.chipSpeed125 to 1.25f,
            R.id.chipSpeed15 to 1.5f,
            R.id.chipSpeed2 to 2.0f
        )

        binding.chipGroupSpeed.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            playbackSpeed = speedMap[id] ?: 1.0f
            player?.setPlaybackSpeed(playbackSpeed)
        }
    }

    private fun updateJumpButtonLabels() {
        binding.btnJumpBack.text = "⏪ -${jumpSeconds}s"
        binding.btnJumpForward.text = "+${jumpSeconds}s ⏩"
        binding.btnFsJumpBack.text = "⏪ -${jumpSeconds}s"
        binding.btnFsJumpForward.text = "+${jumpSeconds}s ⏩"
    }

    // ---------------------------------------------------------
    // Subtitle OCR + Pinyin + Word Selection + Copy + Gemini
    // ---------------------------------------------------------
    private fun setupSubtitleControls() {
        binding.switchAutoOcr.setOnCheckedChangeListener { _, isChecked ->
            autoOcrEnabled = isChecked
        }

        binding.btnScanNow.setOnClickListener {
            triggerSubtitleOcr(force = true)
        }

        binding.cardFullSubtitle.setOnClickListener {
            copyFullSubtitle(openGeminiHint = true)
        }

        binding.btnCopyFull.setOnClickListener {
            copyFullSubtitle(openGeminiHint = false)
        }

        binding.btnGeminiFull.setOnClickListener {
            if (currentSubtitleText.isBlank()) {
                Toast.makeText(this, "먼저 자막을 인식시켜 주세요.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            openGeminiSearch(currentSubtitleText)
        }

        binding.btnToggleWordMode.setOnClickListener {
            charSelectionMode = !charSelectionMode
            binding.btnToggleWordMode.text = if (charSelectionMode) "글자모드" else "단어모드"
            rebuildWordChips()
        }

        binding.btnCopyWord.setOnClickListener {
            val selected = getSelectedWordText()
            if (selected.isNotEmpty()) {
                copyTextToClipboard(selected)
                Toast.makeText(this, "단어 복사됨: $selected", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnGeminiWord.setOnClickListener {
            val selected = getSelectedWordText()
            if (selected.isNotEmpty()) {
                openGeminiSearch(selected)
            }
        }

        binding.btnClearWord.setOnClickListener {
            selectedTokenIndices.clear()
            for (i in 0 until binding.chipGroupWords.childCount) {
                (binding.chipGroupWords.getChildAt(i) as? Chip)?.isChecked = false
            }
            updateSelectedWordBar()
        }
    }

    private fun triggerSubtitleOcr(force: Boolean) {
        if (currentVideoUri == null) return
        val now = System.currentTimeMillis()
        if (!force && now - lastOcrScanTimestamp < 650L) return
        lastOcrScanTimestamp = now

        val textureView = binding.playerView.videoSurfaceView as? TextureView
        ocrManager.scanFrame(
            textureView = textureView,
            onResult = { chinese, pinyin ->
                if (chinese.isBlank()) {
                    if (force) {
                        Toast.makeText(this, "하단 영역에서 중국어 자막을 찾지 못했습니다. [⚙ 설정] 또는 [🚫 제외영역]을 확인해보세요.", Toast.LENGTH_SHORT).show()
                    }
                    return@scanFrame
                }
                if (chinese != currentSubtitleText || force) {
                    currentSubtitleText = chinese
                    currentPinyinText = pinyin
                    binding.tvFullSubtitle.text = chinese
                    binding.tvFullPinyin.text = pinyin
                    binding.tvFsChinese.text = chinese
                    binding.tvFsPinyin.text = pinyin
                    binding.layoutFsSubtitle.visibility = View.VISIBLE
                    rebuildWordChips()
                }
            },
            onError = { msg ->
                if (force) {
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    private fun rebuildWordChips() {
        selectedTokenIndices.clear()
        binding.chipGroupWords.removeAllViews()
        currentTokens = ChineseTokenizer.tokenize(currentSubtitleText, charMode = charSelectionMode)

        currentTokens.forEachIndexed { index, token ->
            val tokenPinyin = PinyinConverter.toPinyin(token)
            val chip = Chip(this).apply {
                text = if (tokenPinyin.isNotBlank()) "$token ($tokenPinyin)" else token
                isCheckable = true
                isClickable = true
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                chipBackgroundColor = ContextCompat.getColorStateList(context, R.color.surface_elevated)
                setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked) {
                        selectedTokenIndices.add(index)
                    } else {
                        selectedTokenIndices.remove(index)
                    }
                    updateSelectedWordBar()
                }
            }
            binding.chipGroupWords.addView(chip)
        }
        updateSelectedWordBar()
    }

    private fun getSelectedWordText(): String {
        if (selectedTokenIndices.isEmpty()) return ""
        return selectedTokenIndices
            .mapNotNull { currentTokens.getOrNull(it) }
            .joinToString("")
    }

    private fun updateSelectedWordBar() {
        val selected = getSelectedWordText()
        if (selected.isEmpty()) {
            binding.layoutSelectedWordBar.visibility = View.GONE
        } else {
            val py = PinyinConverter.toPinyin(selected)
            binding.tvSelectedWordInfo.text = "선택: $selected  [$py]"
            binding.layoutSelectedWordBar.visibility = View.VISIBLE
        }
    }

    private fun copyFullSubtitle(openGeminiHint: Boolean) {
        if (currentSubtitleText.isBlank()) {
            Toast.makeText(this, "복사할 자막이 아직 없습니다.", Toast.LENGTH_SHORT).show()
            return
        }
        copyTextToClipboard(currentSubtitleText)
        val msg = if (openGeminiHint) {
            "전체 자막 복사됨! [✨ 전체 자막 제미나이] 버튼으로 바로 풀이할 수 있습니다."
        } else {
            "전체 자막 복사됨: $currentSubtitleText"
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun openGeminiSearch(chineseText: String) {
        player?.pause()
        val apiKey = prefs.getString("gemini_api_key", "") ?: ""
        GeminiSearchBottomSheet.show(
            context = this,
            scope = lifecycleScope,
            chineseContent = chineseText,
            geminiApiKey = apiKey
        )
    }

    // ---------------------------------------------------------
    // Large & Intuitive A-B Segment Repeat + Fine-Tuning Controls
    // ---------------------------------------------------------
    private fun setupAbRepeatControls() {
        val stepMap = mapOf(
            R.id.chipStep01 to 100L,
            R.id.chipStep02 to 200L,
            R.id.chipStep05 to 500L
        )
        stepMap.entries.firstOrNull { it.value == fineTuneMs }?.let {
            binding.chipGroupFineStep.check(it.key)
        }

        binding.chipGroupFineStep.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            fineTuneMs = stepMap[id] ?: 100L
            prefs.edit().putLong("fine_tune_ms", fineTuneMs).apply()
            updateFineTuneButtonLabels()
        }

        binding.switchAbRepeat.setOnCheckedChangeListener { _, isChecked ->
            if (suppressAbSwitchListener) return@setOnCheckedChangeListener
            setAbRepeatEnabled(isChecked)
        }

        binding.btnClearAb.setOnClickListener {
            abStartMs = null
            abEndMs = null
            abRepeatEnabled = false
            syncAbSwitchState(false)
            updateAbTimeLabels()
        }

        // Big Start (A) & End (B) Selection Buttons
        binding.btnSetA.setOnClickListener { setAbStartPoint() }
        binding.btnSetB.setOnClickListener { setAbEndPoint() }

        // Tap timestamps to jump straight to A or preview just before B
        binding.tvStartTime.setOnClickListener {
            abStartMs?.let { start ->
                player?.seekTo(start)
                Toast.makeText(this, "시작점 A(${formatTime(start)})로 이동", Toast.LENGTH_SHORT).show()
            }
        }
        binding.tvEndTime.setOnClickListener {
            abEndMs?.let { end ->
                val preview = (end - 1200L).coerceAtLeast(abStartMs ?: 0L)
                player?.seekTo(preview)
                Toast.makeText(this, "끝점 B(${formatTime(end)}) 직전으로 이동", Toast.LENGTH_SHORT).show()
            }
        }

        // Big Fine-Tune Buttons (0.1s / 0.2s / 0.5s)
        binding.btnAMinus.setOnClickListener { adjustStartPoint(-fineTuneMs) }
        binding.btnAPlus.setOnClickListener { adjustStartPoint(fineTuneMs) }
        binding.btnBMinus.setOnClickListener { adjustEndPoint(-fineTuneMs) }
        binding.btnBPlus.setOnClickListener { adjustEndPoint(fineTuneMs) }
    }

    private fun syncAbSwitchState(checked: Boolean) {
        suppressAbSwitchListener = true
        binding.switchAbRepeat.isChecked = checked
        suppressAbSwitchListener = false
    }

    private fun setAbRepeatEnabled(enable: Boolean): Boolean {
        if (enable && (abStartMs == null || abEndMs == null)) {
            Toast.makeText(this, "먼저 A(시작점)과 B(끝점)을 모두 지정해주세요.", Toast.LENGTH_SHORT).show()
            abRepeatEnabled = false
            syncAbSwitchState(false)
            updateSideAbUi()
            return false
        }
        if (enable && (abStartMs!! >= abEndMs!!)) {
            Toast.makeText(this, "끝점(B)이 시작점(A)보다 뒤에 있어야 합니다.", Toast.LENGTH_SHORT).show()
            abRepeatEnabled = false
            syncAbSwitchState(false)
            updateSideAbUi()
            return false
        }
        abRepeatEnabled = enable
        syncAbSwitchState(enable)
        updateSideAbUi()
        if (enable && abStartMs != null) {
            player?.seekTo(abStartMs!!)
            player?.play()
        }
        return true
    }

    private fun toggleAbRepeat(): Boolean {
        return setAbRepeatEnabled(!abRepeatEnabled)
    }

    private fun setAbStartPoint() {
        val pos = player?.currentPosition ?: 0L
        abStartMs = pos
        if (abEndMs != null && abEndMs!! <= pos) {
            abEndMs = null
            abRepeatEnabled = false
            syncAbSwitchState(false)
        }
        updateAbTimeLabels()
        Toast.makeText(this, "시작점 A 지정: ${formatTime(pos)}", Toast.LENGTH_SHORT).show()
    }

    private fun setAbEndPoint(): Boolean {
        val pos = player?.currentPosition ?: 0L
        if (abStartMs == null) {
            abStartMs = 0L
        }
        if (pos <= abStartMs!!) {
            Toast.makeText(this, "끝점은 시작점(${formatTime(abStartMs!!)})보다 커야 합니다.", Toast.LENGTH_SHORT).show()
            return false
        }
        abEndMs = pos
        abRepeatEnabled = true
        syncAbSwitchState(true)
        updateAbTimeLabels()
        player?.seekTo(abStartMs!!)
        Toast.makeText(this, "구간 반복 시작: ${formatTime(abStartMs!!)} ~ ${formatTime(pos)}", Toast.LENGTH_SHORT).show()
        return true
    }

    private fun updateFineTuneButtonLabels() {
        val stepText = formatFineStepLabel(fineTuneMs)
        binding.btnAMinus.text = "◀ −$stepText"
        binding.btnAPlus.text = "+$stepText ▶"
        binding.btnBMinus.text = "◀ −$stepText"
        binding.btnBPlus.text = "+$stepText ▶"
    }

    private fun formatFineStepLabel(stepMs: Long): String = when (stepMs) {
        200L -> "0.2초"
        500L -> "0.5초"
        else -> "0.1초"
    }

    private fun adjustStartPoint(deltaMs: Long) {
        val dur = player?.duration?.coerceAtLeast(0L) ?: Long.MAX_VALUE
        val base = abStartMs ?: player?.currentPosition ?: 0L
        val maxAllowed = (abEndMs?.minus(100L) ?: dur).coerceAtLeast(0L)
        val updated = (base + deltaMs).coerceIn(0L, maxAllowed)
        abStartMs = updated
        updateAbTimeLabels()
        player?.seekTo(updated)
    }

    private fun adjustEndPoint(deltaMs: Long) {
        val dur = player?.duration?.takeIf { it > 0 } ?: Long.MAX_VALUE
        val base = abEndMs ?: player?.currentPosition ?: 0L
        val minAllowed = (abStartMs?.plus(100L) ?: 100L)
        val updated = (base + deltaMs).coerceIn(minAllowed, dur)
        abEndMs = updated
        updateAbTimeLabels()
    }

    private fun updateAbTimeLabels() {
        binding.tvStartTime.text = abStartMs?.let { formatTime(it) } ?: "--:--.-"
        binding.tvEndTime.text = abEndMs?.let { formatTime(it) } ?: "--:--.-"

        val start = abStartMs
        val end = abEndMs
        binding.tvAbSummary.text = when {
            start != null && end != null && end > start -> {
                val spanSec = (end - start) / 1000.0
                String.format(
                    Locale.US,
                    "반복 구간: %s ~ %s (%.1f초)",
                    formatTime(start),
                    formatTime(end),
                    spanSec
                )
            }
            start != null -> "시작점 지정됨 (${formatTime(start)}) · 끝점 B를 눌러주세요"
            else -> "시작점과 끝점을 눌러 반복 구간을 지정하세요"
        }
        updateSideAbUi()
    }

    // ---------------------------------------------------------
    // Right-Side Quick A-B Panel (Resizable Width)
    // ---------------------------------------------------------
    @SuppressLint("ClickableViewAccessibility")
    private fun setupSideAbPanel() {
        binding.btnSideAbToggle.setOnClickListener {
            toggleAbRepeat()
        }
        binding.btnSideSetA.setOnClickListener {
            setAbStartPoint()
        }
        binding.btnSideSetB.setOnClickListener {
            setAbEndPoint()
        }

        var dragStartRawX = 0f
        var dragStartWidthPx = 0

        binding.sideAbResizeHandle.setOnTouchListener { _, event ->
            if (isFullscreen || !showSideAbPanel) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartRawX = event.rawX
                    dragStartWidthPx = binding.sideAbPanel.width
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    // Dragging left widens the right-side panel; dragging right narrows it
                    val deltaX = (dragStartRawX - event.rawX).toInt()
                    val targetPx = dragStartWidthPx + deltaX
                    val targetDp = (targetPx / resources.displayMetrics.density).toInt()
                    applySideAbWidth(targetDp, save = false)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    prefs.edit().putInt(PREF_SIDE_AB_WIDTH, sideAbWidthDp).apply()
                    true
                }
                else -> false
            }
        }
    }

    private fun getMaxSideAbWidthDp(): Int {
        val screenWidthDp = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
        return (screenWidthDp * 0.45f).toInt().coerceAtLeast(160)
    }

    private fun applySideAbWidth(targetDp: Int, save: Boolean) {
        val clampedDp = targetDp.coerceIn(MIN_SIDE_AB_WIDTH_DP, getMaxSideAbWidthDp())
        sideAbWidthDp = clampedDp

        val lp = binding.sideAbPanel.layoutParams
        lp.width = dpToPx(clampedDp)
        binding.sideAbPanel.layoutParams = lp

        val textSp = when {
            clampedDp < 62 -> 10f
            clampedDp < 96 -> 11.5f
            else -> 13f
        }
        binding.btnSideAbToggle.textSize = textSp
        binding.btnSideSetA.textSize = textSp
        binding.btnSideSetB.textSize = textSp

        syncOverlayVideoBounds()
        if (save) {
            prefs.edit().putInt(PREF_SIDE_AB_WIDTH, clampedDp).apply()
        }
    }

    private fun applySideAbVisibility() {
        val visible = !isFullscreen && showSideAbPanel
        val vis = if (visible) View.VISIBLE else View.GONE
        binding.sideAbResizeHandle.visibility = vis
        binding.sideAbPanel.visibility = vis
        syncOverlayVideoBounds()
    }

    private fun updateSideAbUi() {
        if (abRepeatEnabled) {
            binding.btnSideAbToggle.text = "반복\nON"
            binding.btnSideAbToggle.setTextColor(ContextCompat.getColor(this, R.color.black))
            binding.btnSideAbToggle.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.brand_gold))
            binding.btnSideAbToggle.strokeColor =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.brand_gold))
        } else {
            binding.btnSideAbToggle.text = "반복\nOFF"
            binding.btnSideAbToggle.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            binding.btnSideAbToggle.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.surface_elevated))
            binding.btnSideAbToggle.strokeColor =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.border_subtle))
        }

        binding.btnSideSetA.text = abStartMs?.let { "A\n${formatCompactClock(it)}" } ?: "A\n시작점"
        binding.btnSideSetB.text = abEndMs?.let { "B\n${formatCompactClock(it)}" } ?: "B\n끝점"
    }

    private fun formatCompactClock(ms: Long): String {
        val totalSec = ms.coerceAtLeast(0L) / 1000L
        val minutes = totalSec / 60L
        val seconds = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    // ---------------------------------------------------------
    // Bluetooth Keyboard Shortcut Execution
    // ---------------------------------------------------------
    private fun executeShortcutAction(action: ShortcutAction) {
        when (action) {
            ShortcutAction.PLAY_PAUSE -> {
                val exo = player
                if (exo == null || currentVideoUri == null) {
                    togglePlayPause()
                } else if (exo.isPlaying) {
                    exo.pause()
                    showTouchFeedback("⏸ 일시정지", Gravity.CENTER)
                } else {
                    exo.play()
                    showTouchFeedback("▶ 재생", Gravity.CENTER)
                }
            }
            ShortcutAction.TOGGLE_FULLSCREEN -> {
                setFullscreenMode(!isFullscreen)
                showTouchFeedback(if (isFullscreen) "⛶ 전체화면" else "축소 화면", Gravity.CENTER)
            }
            ShortcutAction.JUMP_BACK -> {
                jumpBySeconds(-jumpSeconds)
                showTouchFeedback("⏪ -${jumpSeconds}초", Gravity.CENTER_VERTICAL or Gravity.START)
            }
            ShortcutAction.JUMP_FORWARD -> {
                jumpBySeconds(jumpSeconds)
                showTouchFeedback("+${jumpSeconds}초 ⏩", Gravity.CENTER_VERTICAL or Gravity.END)
            }
            ShortcutAction.VOLUME_UP -> adjustSystemVolumeByStep(+1)
            ShortcutAction.VOLUME_DOWN -> adjustSystemVolumeByStep(-1)
            ShortcutAction.SET_AB_START -> {
                setAbStartPoint()
                abStartMs?.let { showTouchFeedback("A 시작: ${formatTime(it)}", Gravity.CENTER) }
            }
            ShortcutAction.MOVE_AB_START_BACK -> {
                adjustStartPoint(-fineTuneMs)
                abStartMs?.let { showTouchFeedback("A ◀ ${formatTime(it)}", Gravity.CENTER) }
            }
            ShortcutAction.MOVE_AB_START_FORWARD -> {
                adjustStartPoint(fineTuneMs)
                abStartMs?.let { showTouchFeedback("A ▶ ${formatTime(it)}", Gravity.CENTER) }
            }
            ShortcutAction.SET_AB_END -> {
                if (setAbEndPoint()) {
                    abEndMs?.let { showTouchFeedback("B 끝점: ${formatTime(it)}", Gravity.CENTER) }
                }
            }
            ShortcutAction.MOVE_AB_END_BACK -> {
                adjustEndPoint(-fineTuneMs)
                abEndMs?.let { showTouchFeedback("B ◀ ${formatTime(it)}", Gravity.CENTER) }
            }
            ShortcutAction.MOVE_AB_END_FORWARD -> {
                adjustEndPoint(fineTuneMs)
                abEndMs?.let { showTouchFeedback("B ▶ ${formatTime(it)}", Gravity.CENTER) }
            }
            ShortcutAction.TOGGLE_AB_REPEAT -> {
                if (toggleAbRepeat()) {
                    showTouchFeedback(
                        if (abRepeatEnabled) "🔁 구간반복 ON" else "🔁 구간반복 OFF",
                        Gravity.CENTER
                    )
                }
            }
            ShortcutAction.JUMP_UNIT_DECREASE -> stepJumpUnit(-1)
            ShortcutAction.JUMP_UNIT_INCREASE -> stepJumpUnit(+1)
            ShortcutAction.FINE_STEP_DECREASE -> stepFineTuneUnit(-1)
            ShortcutAction.FINE_STEP_INCREASE -> stepFineTuneUnit(+1)
            ShortcutAction.SPEED_DECREASE -> stepPlaybackSpeed(-1)
            ShortcutAction.SPEED_INCREASE -> stepPlaybackSpeed(+1)
            ShortcutAction.GEMINI_FULL_SUBTITLE -> {
                if (currentSubtitleText.isBlank()) {
                    Toast.makeText(this, "먼저 자막을 인식시켜 주세요.", Toast.LENGTH_SHORT).show()
                } else {
                    openGeminiSearch(currentSubtitleText)
                }
            }
            ShortcutAction.COPY_FULL_SUBTITLE -> {
                if (currentSubtitleText.isNotBlank()) {
                    copyFullSubtitle(openGeminiHint = false)
                    showTouchFeedback("📋 전체 자막 복사됨", Gravity.CENTER)
                } else {
                    Toast.makeText(this, "복사할 자막이 아직 없습니다.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun adjustSystemVolumeByStep(delta: Int) {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val target = (curVol + delta).coerceIn(0, maxVol)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        isMuted = target == 0
        if (target > 0) {
            volumeBeforeMute = target
        }
        updateVolumeUi(target, maxVol)
        val pct = ((target * 100f) / maxVol).toInt()
        val label = if (target == 0) "🔇 음소거 (0%)" else "🔊 음량 $pct%"
        showTouchFeedback(label, Gravity.CENTER)
    }

    private fun stepJumpUnit(delta: Int) {
        val idx = JUMP_OPTIONS.indexOf(jumpSeconds).takeIf { it >= 0 } ?: 3
        val nextIdx = (idx + delta).coerceIn(0, JUMP_OPTIONS.lastIndex)
        val nextVal = JUMP_OPTIONS[nextIdx]
        jumpSeconds = nextVal
        prefs.edit().putInt("jump_seconds", jumpSeconds).apply()

        val chipId = when (nextVal) {
            1 -> R.id.chipJump1
            2 -> R.id.chipJump2
            3 -> R.id.chipJump3
            5 -> R.id.chipJump5
            10 -> R.id.chipJump10
            20 -> R.id.chipJump20
            30 -> R.id.chipJump30
            else -> R.id.chipJump60
        }
        binding.chipGroupJumpUnit.check(chipId)
        updateJumpButtonLabels()
        showTouchFeedback("점프 단위: ${jumpSeconds}초", Gravity.CENTER)
    }

    private fun stepFineTuneUnit(delta: Int) {
        val idx = FINE_STEP_OPTIONS.indexOf(fineTuneMs).takeIf { it >= 0 } ?: 0
        val nextIdx = (idx + delta).coerceIn(0, FINE_STEP_OPTIONS.lastIndex)
        val nextVal = FINE_STEP_OPTIONS[nextIdx]
        fineTuneMs = nextVal
        prefs.edit().putLong("fine_tune_ms", fineTuneMs).apply()

        val chipId = when (nextVal) {
            200L -> R.id.chipStep02
            500L -> R.id.chipStep05
            else -> R.id.chipStep01
        }
        binding.chipGroupFineStep.check(chipId)
        updateFineTuneButtonLabels()
        showTouchFeedback("미세조정 단위: ${formatFineStepLabel(fineTuneMs)}", Gravity.CENTER)
    }

    private fun stepPlaybackSpeed(delta: Int) {
        val idx = SPEED_OPTIONS.indexOfFirst { kotlin.math.abs(it - playbackSpeed) < 0.01f }
            .takeIf { it >= 0 } ?: 2
        val nextIdx = (idx + delta).coerceIn(0, SPEED_OPTIONS.lastIndex)
        val nextSpeed = SPEED_OPTIONS[nextIdx]
        playbackSpeed = nextSpeed
        player?.setPlaybackSpeed(playbackSpeed)

        val chipId = when (nextIdx) {
            0 -> R.id.chipSpeed05
            1 -> R.id.chipSpeed075
            2 -> R.id.chipSpeed1
            3 -> R.id.chipSpeed125
            4 -> R.id.chipSpeed15
            else -> R.id.chipSpeed2
        }
        binding.chipGroupSpeed.check(chipId)
        val label = if (nextSpeed == 1.0f || nextSpeed == 2.0f) {
            "x${nextSpeed.toInt()}"
        } else {
            "x$nextSpeed"
        }
        showTouchFeedback("⚡ 재생속도: $label", Gravity.CENTER)
    }

    // ---------------------------------------------------------
    // Periodic Progress Tick + A-B Repeat Enforcement + Auto OCR
    // ---------------------------------------------------------
    private fun updatePlaybackProgressAndLoop() {
        val exo = player ?: return
        if (exo.playbackState == Player.STATE_IDLE) return

        val pos = exo.currentPosition.coerceAtLeast(0L)
        if (!isUserSeeking) {
            binding.seekBarProgress.progress = pos.toInt()
            binding.tvCurrentTime.text = formatTime(pos)
        }

        val start = abStartMs
        val end = abEndMs
        if (abRepeatEnabled && start != null && end != null && end > start) {
            if (pos >= end || pos < start - 150L) {
                exo.seekTo(start)
            }
        }

        if (exo.isPlaying) {
            saveCurrentPlaybackPosition(force = false)
            if (autoOcrEnabled && !isOcrEditMode) {
                triggerSubtitleOcr(force = false)
            }
        }
    }

    // ---------------------------------------------------------
    // Video Touch Zones (Left 1/4: Back, Center: Pause/Play, Right 1/4: Forward)
    // ---------------------------------------------------------
    @SuppressLint("ClickableViewAccessibility")
    private fun setupVideoTouchZones() {
        val touchListener = createVideoZoneTouchListener()
        binding.playerView.setOnTouchListener(touchListener)
        binding.fsTouchSpacer.setOnTouchListener(touchListener)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createVideoZoneTouchListener(): View.OnTouchListener {
        var tapX = 0f
        var targetWidth = 1f
        val gestureDetector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true

                override fun onSingleTapUp(e: MotionEvent): Boolean {
                    handleVideoZoneTap(tapX, targetWidth)
                    return true
                }
            }
        )
        return View.OnTouchListener { v, event ->
            if (isOcrEditMode) return@OnTouchListener false
            tapX = event.x
            targetWidth = v.width.toFloat().coerceAtLeast(1f)
            gestureDetector.onTouchEvent(event)
        }
    }

    private fun handleVideoZoneTap(x: Float, width: Float) {
        val exo = player ?: return
        if (currentVideoUri == null) {
            openVideoLauncher.launch(arrayOf("video/*"))
            return
        }

        val ratio = (x / width).coerceIn(0f, 1f)
        when {
            ratio < 0.25f -> {
                jumpBySeconds(-jumpSeconds)
                showTouchFeedback("⏪ -${jumpSeconds}초", Gravity.CENTER_VERTICAL or Gravity.START)
            }
            ratio > 0.75f -> {
                jumpBySeconds(jumpSeconds)
                showTouchFeedback("+${jumpSeconds}초 ⏩", Gravity.CENTER_VERTICAL or Gravity.END)
            }
            else -> {
                if (exo.isPlaying) {
                    exo.pause()
                    showTouchFeedback("⏸ 일시정지", Gravity.CENTER)
                    if (isFullscreen) {
                        binding.fullscreenOverlay.visibility = View.VISIBLE
                        binding.btnFsFloatingExit.visibility = View.GONE
                    }
                } else {
                    exo.play()
                    showTouchFeedback("▶ 재생", Gravity.CENTER)
                    if (isFullscreen) {
                        binding.fullscreenOverlay.visibility = View.GONE
                        binding.btnFsFloatingExit.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    private fun showTouchFeedback(message: String, gravity: Int) {
        mainHandler.removeCallbacks(hideTouchFeedbackRunnable)
        binding.tvTouchFeedback.animate().cancel()

        val lp = (binding.tvTouchFeedback.layoutParams as FrameLayout.LayoutParams).apply {
            this.gravity = gravity
            marginStart = if (gravity and Gravity.START == Gravity.START) dpToPx(20) else 0
            marginEnd = if (gravity and Gravity.END == Gravity.END) dpToPx(20) else 0
        }
        binding.tvTouchFeedback.layoutParams = lp
        binding.tvTouchFeedback.text = message
        binding.tvTouchFeedback.alpha = 1f
        binding.tvTouchFeedback.visibility = View.VISIBLE
        mainHandler.postDelayed(hideTouchFeedbackRunnable, 650L)
    }

    // ---------------------------------------------------------
    // Adjustable Video Player Height (Drag Handle + Quick Buttons)
    // ---------------------------------------------------------
    @SuppressLint("ClickableViewAccessibility")
    private fun setupVideoResizeBar() {
        var dragStartRawY = 0f
        var dragStartHeightPx = 0

        binding.dragResizeHandle.setOnTouchListener { _, event ->
            if (isFullscreen) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartRawY = event.rawY
                    dragStartHeightPx = binding.videoRowContainer.height
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaY = (event.rawY - dragStartRawY).toInt()
                    val targetPx = dragStartHeightPx + deltaY
                    val targetDp = (targetPx / resources.displayMetrics.density).toInt()
                    applyVideoHeight(targetDp, save = false)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    prefs.edit().putInt("video_height_dp", videoHeightDp).apply()
                    true
                }
                else -> false
            }
        }

        binding.btnHeightMinus.setOnClickListener {
            applyVideoHeight(videoHeightDp - 25, save = true)
        }
        binding.btnHeightPlus.setOnClickListener {
            applyVideoHeight(videoHeightDp + 25, save = true)
        }
        binding.btnHeightReset.setOnClickListener {
            applyVideoHeight(DEFAULT_VIDEO_HEIGHT_DP, save = true)
            Toast.makeText(this, "화면 높이를 기본값(${DEFAULT_VIDEO_HEIGHT_DP}dp)으로 복원했습니다.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun getMaxVideoHeightDp(): Int {
        val screenHeightDp = (resources.displayMetrics.heightPixels / resources.displayMetrics.density).toInt()
        return (screenHeightDp * 0.72f).toInt().coerceAtLeast(360)
    }

    private fun applyVideoHeight(targetDp: Int, save: Boolean) {
        val clampedDp = targetDp.coerceIn(MIN_VIDEO_HEIGHT_DP, getMaxVideoHeightDp())
        videoHeightDp = clampedDp
        binding.tvVideoHeightLabel.text = "화면 높이 ${clampedDp}dp · 드래그 조절"

        if (!isFullscreen) {
            binding.videoRowContainer.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dpToPx(clampedDp)
            )
            syncOverlayVideoBounds()
        }
        if (save) {
            prefs.edit().putInt("video_height_dp", clampedDp).apply()
        }
    }

    private fun dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    // ---------------------------------------------------------
    // Fullscreen Handling
    // ---------------------------------------------------------
    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    isOcrEditMode -> setOcrEditMode(false)
                    isFullscreen -> setFullscreenMode(false)
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    private fun setFullscreenMode(enable: Boolean) {
        if (enable && isOcrEditMode) {
            setOcrEditMode(false)
        }
        isFullscreen = enable
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (enable) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            binding.topBar.visibility = View.GONE
            binding.videoResizeBar.visibility = View.GONE
            binding.layoutOcrEditBar.visibility = View.GONE
            binding.learningPanel.visibility = View.GONE
            val playing = player?.isPlaying == true
            binding.fullscreenOverlay.visibility = if (playing) View.GONE else View.VISIBLE
            binding.btnFsFloatingExit.visibility = if (playing) View.VISIBLE else View.GONE
            binding.sideAbResizeHandle.visibility = View.GONE
            binding.sideAbPanel.visibility = View.GONE
            binding.videoRowContainer.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            syncOverlayVideoBounds()
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            controller.show(WindowInsetsCompat.Type.systemBars())
            binding.topBar.visibility = View.VISIBLE
            binding.videoResizeBar.visibility = View.VISIBLE
            binding.learningPanel.visibility = View.VISIBLE
            binding.fullscreenOverlay.visibility = View.GONE
            binding.btnFsFloatingExit.visibility = View.GONE
            applySideAbVisibility()
            applyVideoHeight(videoHeightDp, save = false)
        }
    }

    // ---------------------------------------------------------
    // Utilities
    // ---------------------------------------------------------
    private fun copyTextToClipboard(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("MyScreenChina", text))
    }

    private fun resolveFileName(uri: Uri): String {
        var name = "선택된 동영상"
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                name = cursor.getString(idx) ?: name
            }
        }
        return name
    }

    private fun formatTime(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val totalSeconds = clamped / 1000L
        val tenths = (clamped % 1000L) / 100L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d.%d", hours, minutes, seconds, tenths)
        } else {
            String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
        }
    }

    private fun simpleSeekListener(onChanged: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            onChanged(progress)
        }
        override fun onStartTrackingTouch(seekBar: SeekBar?) {}
        override fun onStopTrackingTouch(seekBar: SeekBar?) {}
    }
}
