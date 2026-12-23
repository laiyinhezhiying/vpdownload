package com.picvideodown.app

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var urlInput: EditText
    private lateinit var proxyInput: EditText
    private lateinit var modeSpinner: Spinner
    private lateinit var qualitySpinner: Spinner
    private lateinit var cookieStatusText: TextView
    private lateinit var statusText: TextView
    private lateinit var logText: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var progressBar: ProgressBar
    private lateinit var startBtn: Button
    private lateinit var stopBtn: Button

    private var downloadJob: Job? = null
    private val currentProcessId = "picvideodown_task"
    private val prefs by lazy { getSharedPreferences("picvideodown_prefs", Context.MODE_PRIVATE) }

    private val cookieFile: File
        get() = File(filesDir, "cookies.txt")

    private val pickCookieLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    cookieFile.outputStream().use { output -> input.copyTo(output) }
                }
                updateCookieLabel()
                appendLog("[设置] 已导入 cookies.txt")
            } catch (e: Exception) {
                Toast.makeText(this, "导入失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        urlInput = findViewById(R.id.urlInput)
        proxyInput = findViewById(R.id.proxyInput)
        modeSpinner = findViewById(R.id.modeSpinner)
        qualitySpinner = findViewById(R.id.qualitySpinner)
        cookieStatusText = findViewById(R.id.cookieStatusText)
        statusText = findViewById(R.id.statusText)
        logText = findViewById(R.id.logText)
        logScroll = findViewById(R.id.logScroll)
        progressBar = findViewById(R.id.progressBar)
        startBtn = findViewById(R.id.startBtn)
        stopBtn = findViewById(R.id.stopBtn)

        modeSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("auto (智能)", "video (视频)", "images (图集)", "audio (仅音频 MP3)")
        )
        qualitySpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("best", "1080p", "720p")
        )

        proxyInput.setText(prefs.getString("proxy", ""))
        updateCookieLabel()

        findViewById<Button>(R.id.pasteBtn).setOnClickListener { pasteFromClipboard() }
        findViewById<Button>(R.id.clearBtn).setOnClickListener { urlInput.setText("") }
        findViewById<Button>(R.id.importCookieBtn).setOnClickListener {
            pickCookieLauncher.launch(arrayOf("text/plain", "*/*"))
        }
        findViewById<Button>(R.id.clearCookieBtn).setOnClickListener {
            if (cookieFile.exists()) cookieFile.delete()
            updateCookieLabel()
            appendLog("[设置] 已清除 cookies.txt")
        }
        findViewById<Button>(R.id.updateEngineBtn).setOnClickListener { updateYtDlp() }
        startBtn.setOnClickListener { startDownload() }
        stopBtn.setOnClickListener { stopDownload() }

        handleShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) {
                val existing = urlInput.text.toString().trim()
                val combined = if (existing.isEmpty()) shared else "$existing\n$shared"
                urlInput.setText(combined)
                appendLog("[分享] 已接收系统分享内容，点击“开始下载”即可保存。")
            }
        }
    }

    private fun pasteFromClipboard() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
        if (!text.isNullOrBlank()) {
            urlInput.setText(text)
        } else {
            Toast.makeText(this, "剪贴板为空", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateCookieLabel() {
        cookieStatusText.text = if (cookieFile.exists() && cookieFile.length() > 0) {
            "Cookies: 已加载 (${cookieFile.length()} 字节)"
        } else {
            "Cookies: 未配置（遇到登录墙时导入）"
        }
    }

    private fun startDownload() {
        if (!App.engineReady) {
            val err = App.initError
            val msg = if (err != null) "引擎初始化失败: $err" else "引擎正在初始化，请稍等 2 秒再试..."
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            return
        }

        val urls = MediaEngine.extractUrls(urlInput.text.toString())
        if (urls.isEmpty()) {
            Toast.makeText(this, "未检测到有效链接", Toast.LENGTH_SHORT).show()
            return
        }

        val proxy = proxyInput.text.toString().trim()
        prefs.edit().putString("proxy", proxy).apply()

        val modeKey = when (modeSpinner.selectedItemPosition) {
            1 -> "video"
            2 -> "images"
            3 -> "audio"
            else -> "auto"
        }
        val qualityKey = qualitySpinner.selectedItem.toString()

        val config = DownloadConfig(
            mode = modeKey,
            quality = qualityKey,
            cookieFile = if (cookieFile.exists()) cookieFile else null,
            proxy = proxy
        )

        startBtn.isEnabled = false
        stopBtn.isEnabled = true
        progressBar.progress = 0
        statusText.text = "准备下载 ${urls.size} 个链接..."

        downloadJob = lifecycleScope.launch(Dispatchers.IO) {
            var success = 0
            urls.forEachIndexed { idx, url ->
                withContext(Dispatchers.Main) {
                    statusText.text = "正在下载 (${idx + 1}/${urls.size})..."
                    progressBar.progress = 0
                }
                val ok = MediaEngine.downloadOne(
                    context = applicationContext,
                    url = url,
                    config = config,
                    processId = currentProcessId,
                    onProgress = { pct ->
                        runOnUiThread { progressBar.progress = pct.toInt().coerceIn(0, 100) }
                    },
                    onLog = { line ->
                        runOnUiThread { appendLog(line) }
                    }
                )
                if (ok) success++
            }
            withContext(Dispatchers.Main) {
                startBtn.isEnabled = true
                stopBtn.isEnabled = false
                progressBar.progress = 100
                statusText.text = "已完成：成功 $success/${urls.size}（保存在 Download/PicVideoDown）"
            }
        }
    }

    private fun stopDownload() {
        YoutubeDL.getInstance().destroyProcessById(currentProcessId)
        downloadJob?.cancel()
        startBtn.isEnabled = true
        stopBtn.isEnabled = false
        statusText.text = "已停止"
        appendLog("[停止] 用户取消了当前任务")
    }

    private fun updateYtDlp() {
        if (!App.engineReady) {
            Toast.makeText(this, "引擎初始化中，请稍候...", Toast.LENGTH_SHORT).show()
            return
        }
        statusText.text = "正在更新 yt-dlp 引擎..."
        appendLog("[更新] 开始检查 yt-dlp 最新版本...")
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val status = YoutubeDL.getInstance().updateYoutubeDL(applicationContext, YoutubeDL.UpdateChannel.STABLE)
                withContext(Dispatchers.Main) {
                    statusText.text = "引擎更新结果: $status"
                    appendLog("[更新] 完成: $status")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    statusText.text = "更新失败"
                    appendLog("[更新] 失败: ${e.message}")
                }
            }
        }
    }

    private fun appendLog(line: String) {
        logText.append(line + "\n")
        logScroll.post { logScroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }
}
