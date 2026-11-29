package com.myscreenchina.app.keyboard

import android.content.Context
import android.view.KeyEvent
import android.view.LayoutInflater
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.myscreenchina.app.R

object KeyboardShortcutsBottomSheet {

    fun show(
        context: Context,
        shortcutManager: KeyboardShortcutManager,
        onShortcutsUpdated: (() -> Unit)? = null
    ) {
        val dialog = BottomSheetDialog(context)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_keyboard_shortcuts, null)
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

        val btnReset = view.findViewById<MaterialButton>(R.id.btnResetShortcuts)
        val btnClose = view.findViewById<MaterialButton>(R.id.btnCloseShortcuts)
        val listContainer = view.findViewById<LinearLayout>(R.id.layoutShortcutList)

        lateinit var renderList: () -> Unit

        fun applyBinding(action: ShortcutAction, newKeyCode: Int) {
            val displaced = shortcutManager.setKeyCode(action, newKeyCode)
            renderList()
            onShortcutsUpdated?.invoke()
            val keyLabel = KeyboardShortcutManager.keyCodeToDisplayName(newKeyCode)
            val msg = when {
                newKeyCode == KeyboardShortcutManager.KEYCODE_UNASSIGNED ->
                    "'${action.label}' 단축키를 해제했습니다."
                displaced != null ->
                    "'${action.label}' → [$keyLabel] 변경 ('${displaced.label}' 해제됨)"
                else ->
                    "'${action.label}' → [$keyLabel] 저장됨"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }

        fun showManualKeyPicker(action: ShortcutAction) {
            val keys = KeyboardShortcutManager.SELECTABLE_KEYS
            val labels = Array(keys.size) { i ->
                KeyboardShortcutManager.keyCodeToDisplayName(keys[i])
            }
            AlertDialog.Builder(context)
                .setTitle("'${action.label}' 키 선택")
                .setItems(labels) { _, which ->
                    applyBinding(action, keys[which])
                }
                .setNegativeButton("취소", null)
                .show()
        }

        fun showKeyCaptureDialog(action: ShortcutAction) {
            val currentName = KeyboardShortcutManager.keyCodeToDisplayName(shortcutManager.getKeyCode(action))
            val captureDialog = AlertDialog.Builder(context)
                .setTitle(action.label)
                .setMessage(
                    "블루투스 키보드에서 지정할 키를 누르세요.\n\n" +
                        "현재 단축키: [ $currentName ]\n" +
                        "(키보드가 연결되지 않은 경우 아래 '목록에서 선택'을 이용하세요)"
                )
                .setPositiveButton("목록에서 선택") { _, _ ->
                    showManualKeyPicker(action)
                }
                .setNeutralButton("단축키 해제") { _, _ ->
                    applyBinding(action, KeyboardShortcutManager.KEYCODE_UNASSIGNED)
                }
                .setNegativeButton("취소", null)
                .create()

            captureDialog.setOnKeyListener { dlg, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                        dlg.dismiss()
                        return@setOnKeyListener true
                    }
                    val normalized = KeyboardShortcutManager.normalizeKeyCode(keyCode)
                    if (KeyboardShortcutManager.isBindableKey(normalized)) {
                        applyBinding(action, normalized)
                        dlg.dismiss()
                        return@setOnKeyListener true
                    }
                }
                false
            }
            captureDialog.show()
        }

        renderList = {
            listContainer.removeAllViews()
            val inflater = LayoutInflater.from(context)

            for (action in ShortcutAction.values()) {
                val row = inflater.inflate(R.layout.item_keyboard_shortcut, listContainer, false)
                val tvLabel = row.findViewById<TextView>(R.id.tvShortcutActionName)
                val tvKeyBadge = row.findViewById<TextView>(R.id.tvShortcutKeyBadge)

                val code = shortcutManager.getKeyCode(action)
                val keyName = KeyboardShortcutManager.keyCodeToDisplayName(code)
                val isDefault = code == action.defaultKeyCode

                tvLabel.text = action.label
                tvKeyBadge.text = keyName
                tvKeyBadge.setTextColor(
                    ContextCompat.getColor(
                        context,
                        when {
                            code == KeyboardShortcutManager.KEYCODE_UNASSIGNED -> R.color.text_secondary
                            isDefault -> R.color.brand_gold
                            else -> R.color.accent_teal
                        }
                    )
                )

                row.setOnClickListener {
                    showKeyCaptureDialog(action)
                }
                listContainer.addView(row)
            }
        }

        btnClose.setOnClickListener { dialog.dismiss() }

        btnReset.setOnClickListener {
            AlertDialog.Builder(context)
                .setTitle("단축키 기본값 복원")
                .setMessage("모든 블루투스 키보드 단축키를 기본 설정으로 되돌릴까요?")
                .setPositiveButton("복원") { _, _ ->
                    shortcutManager.resetDefaults()
                    renderList()
                    onShortcutsUpdated?.invoke()
                    Toast.makeText(context, "모든 단축키를 기본값으로 복원했습니다.", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("취소", null)
                .show()
        }

        renderList()
        dialog.show()
    }
}
