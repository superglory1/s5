package com.myscreenchina.app.gemini

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.myscreenchina.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object GeminiSearchBottomSheet {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()

    @SuppressLint("SetJavaScriptEnabled")
    fun show(
        context: Context,
        scope: CoroutineScope,
        chineseContent: String,
        geminiApiKey: String
    ) {
        val query = "${chineseContent.trim()} 병음 뜻 예문"

        // Always copy query to clipboard so pasting into Gemini app takes 1 tap if needed
        copyToClipboard(context, query)

        val dialog = BottomSheetDialog(context)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_gemini_search, null)
        dialog.setContentView(view)

        // Expand bottom sheet cleanly for reading
        dialog.setOnShowListener {
            val bottomSheet = dialog.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
            bottomSheet?.let { sheet ->
                val behavior = BottomSheetBehavior.from(sheet)
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
                behavior.skipCollapsed = true
            }
        }

        val tvQuery = view.findViewById<TextView>(R.id.tvGeminiQuery)
        val btnClose = view.findViewById<MaterialButton>(R.id.btnCloseGemini)
        val btnCopyQuery = view.findViewById<MaterialButton>(R.id.btnCopyQuery)
        val btnOpenGeminiApp = view.findViewById<MaterialButton>(R.id.btnOpenGeminiApp)
        val scrollApiResult = view.findViewById<ScrollView>(R.id.scrollApiResult)
        val tvApiResult = view.findViewById<TextView>(R.id.tvApiResult)
        val webContainer = view.findViewById<FrameLayout>(R.id.webContainer)
        val webView = view.findViewById<WebView>(R.id.webViewGemini)
        val progress = view.findViewById<ProgressBar>(R.id.progressGemini)

        tvQuery.text = "검색어: $query"
        btnClose.setOnClickListener { dialog.dismiss() }
        btnCopyQuery.setOnClickListener {
            copyToClipboard(context, query)
            Toast.makeText(context, "검색어가 복사되었습니다: $query", Toast.LENGTH_SHORT).show()
        }
        btnOpenGeminiApp.setOnClickListener {
            openGeminiExternal(context, query)
        }

        if (geminiApiKey.isNotBlank()) {
            // Native instant Gemini API mode
            scrollApiResult.visibility = View.VISIBLE
            webContainer.visibility = View.GONE
            tvApiResult.text = "✨ Gemini가 '$chineseContent'의 병음, 뜻, 예문을 정리하는 중입니다..."

            scope.launch {
                val answer = callGeminiApi(geminiApiKey.trim(), query)
                tvApiResult.text = answer
            }
        } else {
            // Zero-setup Embedded Google AI / Gemini Search WebView
            scrollApiResult.visibility = View.GONE
            webContainer.visibility = View.VISIBLE
            progress.visibility = View.VISIBLE

            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                loadWithOverviewMode = true
                useWideViewPort = true
            }
            webView.webChromeClient = WebChromeClient()
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    progress.visibility = View.GONE
                }
            }

            val encoded = URLEncoder.encode(query, "UTF-8")
            // Google AI Mode / Search with AI Overview directly renders Pinyin, Meaning & Examples
            val searchUrl = "https://www.google.com/search?q=$encoded&udm=50&hl=ko"
            webView.loadUrl(searchUrl)
        }

        dialog.setOnDismissListener {
            try {
                webView.destroy()
            } catch (_: Exception) {
            }
        }

        dialog.show()
    }

    private suspend fun callGeminiApi(apiKey: String, query: String): String = withContext(Dispatchers.IO) {
        try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
            val prompt = "$query\n\n한국어 학습자를 위해 보기 좋게 [병음(성조 포함)], [한국어 뜻], [실생활 예문 2개(중국어+병음+한국어 해석)] 형식으로 깔끔하게 알려주세요."

            val bodyJson = JSONObject().apply {
                put("contents", JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(
                        JSONObject().put("text", prompt)
                    ))
                ))
            }

            val req = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val respStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext "Gemini API 호출 실패 (${resp.code})\n설정에서 API 키를 확인하거나 위 [Gemini 앱/웹 열기] 버튼을 사용하세요.\n\n$respStr"
                }
                val root = JSONObject(respStr)
                val candidates = root.optJSONArray("candidates")
                val text = candidates
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text")
                text ?: "응답을 파싱하지 못했습니다."
            }
        } catch (e: Exception) {
            "네트워크 오류: ${e.localizedMessage}\n위 [Gemini 앱/웹 열기] 버튼으로 바로 검색할 수 있습니다."
        }
    }

    private fun openGeminiExternal(context: Context, query: String) {
        copyToClipboard(context, query)
        Toast.makeText(context, "검색어가 복사되었습니다! Gemini에 바로 붙여넣기 하세요.", Toast.LENGTH_LONG).show()

        // Try launching Google Gemini Android app first, then fallback to Gemini web
        val geminiIntent = context.packageManager.getLaunchIntentForPackage("com.google.android.apps.bard")
        if (geminiIntent != null) {
            geminiIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(geminiIntent)
            return
        }

        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://gemini.google.com/app")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(webIntent)
        } catch (_: Exception) {
            val encoded = URLEncoder.encode(query, "UTF-8")
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$encoded&hl=ko")))
        }
    }

    private fun copyToClipboard(context: Context, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("MyScreenChina Gemini Query", text))
    }
}
