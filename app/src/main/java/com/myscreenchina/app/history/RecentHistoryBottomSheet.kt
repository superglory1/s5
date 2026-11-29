package com.myscreenchina.app.history

import android.content.Context
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.myscreenchina.app.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object RecentHistoryBottomSheet {

    fun show(
        context: Context,
        historyStore: PlaybackHistoryStore,
        currentVideoUri: Uri?,
        resolveFallbackTitle: (Uri) -> String,
        onResumeVideo: (entry: PlaybackHistoryStore.HistoryEntry, startFromBeginning: Boolean) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_recent_history, null)
        dialog.setContentView(view)

        dialog.setOnShowListener {
            val bottomSheet = dialog.findViewById<FrameLayout>(
                com.google.android.material.R.id.design_bottom_sheet
            )
            bottomSheet?.let { sheet ->
                val behavior = BottomSheetBehavior.from(sheet)
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
                behavior.skipCollapsed = true
            }
        }

        val tvHeader = view.findViewById<TextView>(R.id.tvHistoryHeader)
        val btnClearAll = view.findViewById<MaterialButton>(R.id.btnClearAllHistory)
        val btnClose = view.findViewById<MaterialButton>(R.id.btnCloseHistory)
        val tvEmpty = view.findViewById<TextView>(R.id.tvEmptyHistory)
        val scrollList = view.findViewById<ScrollView>(R.id.scrollHistoryList)
        val listContainer = view.findViewById<LinearLayout>(R.id.layoutHistoryList)

        fun renderList() {
            val entries = historyStore.getHistoryList()
            tvHeader.text = if (entries.isNotEmpty()) {
                "🕒 최근 시청 기록 (${entries.size})"
            } else {
                "🕒 최근 시청 기록"
            }

            btnClearAll.visibility = if (entries.isNotEmpty()) View.VISIBLE else View.GONE
            if (entries.isEmpty()) {
                tvEmpty.visibility = View.VISIBLE
                scrollList.visibility = View.GONE
                return
            }

            tvEmpty.visibility = View.GONE
            scrollList.visibility = View.VISIBLE
            listContainer.removeAllViews()

            val inflater = LayoutInflater.from(context)
            val currentUriStr = currentVideoUri?.toString()

            for (entry in entries) {
                val itemView = inflater.inflate(R.layout.item_recent_history, listContainer, false)
                val card = itemView.findViewById<LinearLayout>(R.id.historyItemCard)
                val tvBadge = itemView.findViewById<TextView>(R.id.tvHistoryActiveBadge)
                val tvTitle = itemView.findViewById<TextView>(R.id.tvHistoryTitle)
                val btnDelete = itemView.findViewById<MaterialButton>(R.id.btnDeleteHistoryItem)
                val progressBar = itemView.findViewById<ProgressBar>(R.id.progressHistoryItem)
                val tvProgress = itemView.findViewById<TextView>(R.id.tvHistoryProgress)
                val tvDate = itemView.findViewById<TextView>(R.id.tvHistoryDate)

                val isCurrent = currentUriStr != null && currentUriStr == entry.uriString
                tvBadge.visibility = if (isCurrent) View.VISIBLE else View.GONE
                card.setBackgroundResource(
                    if (isCurrent) R.drawable.bg_history_item_active else R.drawable.bg_history_item
                )

                val displayTitle = entry.title.ifBlank { resolveFallbackTitle(entry.uri) }
                tvTitle.text = displayTitle

                if (entry.durationMs > 0L) {
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = entry.progressPercent
                    tvProgress.text = "▶ ${formatClock(entry.positionMs)} / ${formatClock(entry.durationMs)} (${entry.progressPercent}%)"
                } else {
                    progressBar.visibility = View.GONE
                    tvProgress.text = if (entry.positionMs > 0L) {
                        "▶ ${formatClock(entry.positionMs)} 부터 이어보기"
                    } else {
                        "▶ 처음부터 재생"
                    }
                }

                tvDate.text = formatRelativeTime(entry.lastWatchedAt)

                // Tap to resume right away
                card.setOnClickListener {
                    dialog.dismiss()
                    onResumeVideo(entry, false)
                }

                // Long press for extra actions (resume / restart / delete)
                card.setOnLongClickListener {
                    val options = arrayOf(
                        "마지막 위치(${formatClock(entry.positionMs)})부터 이어보기",
                        "처음(00:00)부터 다시 보기",
                        "기록에서 삭제"
                    )
                    AlertDialog.Builder(context)
                        .setTitle(displayTitle)
                        .setItems(options) { _, which ->
                            when (which) {
                                0 -> {
                                    dialog.dismiss()
                                    onResumeVideo(entry, false)
                                }
                                1 -> {
                                    dialog.dismiss()
                                    onResumeVideo(entry, true)
                                }
                                2 -> {
                                    historyStore.removeEntry(entry.uriString)
                                    renderList()
                                    Toast.makeText(context, "기록에서 삭제했습니다.", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        .show()
                    true
                }

                btnDelete.setOnClickListener {
                    historyStore.removeEntry(entry.uriString)
                    renderList()
                    Toast.makeText(context, "기록에서 삭제했습니다.", Toast.LENGTH_SHORT).show()
                }

                listContainer.addView(itemView)
            }
        }

        btnClose.setOnClickListener { dialog.dismiss() }

        btnClearAll.setOnClickListener {
            AlertDialog.Builder(context)
                .setTitle("최근 시청 기록 전체 삭제")
                .setMessage("저장된 모든 최근 시청 기록과 재생 위치를 삭제할까요?")
                .setPositiveButton("삭제") { _, _ ->
                    historyStore.clearAll()
                    renderList()
                    Toast.makeText(context, "최근 시청 기록을 모두 삭제했습니다.", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("취소", null)
                .show()
        }

        renderList()
        dialog.show()
    }

    private fun formatClock(ms: Long): String {
        val totalSec = ms.coerceAtLeast(0L) / 1000L
        val hours = totalSec / 3600L
        val minutes = (totalSec % 3600L) / 60L
        val seconds = totalSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    private fun formatRelativeTime(timestampMs: Long): String {
        if (timestampMs <= 0L) return ""
        val diff = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
        val minutes = diff / 60_000L
        val hours = diff / 3_600_000L
        return when {
            minutes < 1L -> "방금 전"
            minutes < 60L -> "${minutes}분 전"
            hours < 24L -> "${hours}시간 전"
            else -> SimpleDateFormat("MM/dd HH:mm", Locale.KOREA).format(Date(timestampMs))
        }
    }
}
