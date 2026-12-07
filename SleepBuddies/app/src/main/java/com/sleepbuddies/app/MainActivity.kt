package com.sleepbuddies.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {

    private lateinit var web: WebView
    @Volatile private var pendingShare: String? = null
    private val readSleepPermission: String =
        HealthPermission.getReadPermission(SleepSessionRecord::class)

    private val permissionLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { granted: Set<String> ->
        val result = JSONObject()
        result.put("granted", granted.contains(readSleepPermission))
        sendToJs("onHcPermission", result)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#1b1740")
        window.navigationBarColor = Color.parseColor("#241f55")

        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#1b1740"))
        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = true
        web.webViewClient = WebViewClient()
        web.addJavascriptInterface(Bridge(), "HC")
        setContentView(web)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) {
                    web.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        if (savedInstanceState != null) {
            web.restoreState(savedInstanceState)
        } else {
            web.loadUrl("file:///android_asset/index.html")
        }

        addOnNewIntentListener { handleShareIntent(it) }
        if (savedInstanceState == null) handleShareIntent(intent)
    }

    private fun handleShareIntent(i: Intent?) {
        if (i == null || i.action != Intent.ACTION_SEND) return
        val type = i.type ?: return
        if (type.startsWith("text/")) {
            val txt = i.getStringExtra(Intent.EXTRA_TEXT)
            if (!txt.isNullOrBlank()) {
                pendingShare = txt
                notifyShare()
            }
        } else if (type.startsWith("image/")) {
            val uri = IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)
            if (uri != null) runOcr(uri)
        }
    }

    private fun notifyShare() {
        runOnUiThread {
            web.evaluateJavascript("if (window.checkShare) { window.checkShare(); }", null)
        }
    }

    private fun runOcr(uri: Uri) {
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { loadBitmap(uri) }
            if (bmp == null) {
                pendingShare = "NOTEXT"
                notifyShare()
                return@launch
            }
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { result ->
                    pendingShare = if (result.text.isBlank()) "NOTEXT" else result.text
                    notifyShare()
                }
                .addOnFailureListener {
                    pendingShare = "NOTEXT"
                    notifyShare()
                }
        }
    }

    private fun loadBitmap(uri: Uri): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / sample > 2200) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        } catch (e: Exception) {
            null
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    private fun sendToJs(fn: String, obj: JSONObject) {
        runOnUiThread {
            web.evaluateJavascript("if (window.$fn) { window.$fn($obj); }", null)
        }
    }

    inner class Bridge {
        /** "ready", "update" (Health Connect needs updating) or "unavailable". */
        @JavascriptInterface
        fun status(): String {
            return when (HealthConnectClient.getSdkStatus(this@MainActivity)) {
                HealthConnectClient.SDK_AVAILABLE -> "ready"
                HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "update"
                else -> "unavailable"
            }
        }

        @JavascriptInterface
        fun takeShareText(): String {
            val t = pendingShare ?: ""
            pendingShare = null
            return t
        }

        @JavascriptInterface
        fun request() {
            runOnUiThread { permissionLauncher.launch(setOf(readSleepPermission)) }
        }

        @JavascriptInterface
        fun read() {
            lifecycleScope.launch {
                val result = try {
                    readSleep()
                } catch (e: Exception) {
                    JSONObject().put("error", "failed").put("message", e.message ?: "unknown")
                }
                sendToJs("onHc", result)
            }
        }
    }

    private suspend fun readSleep(): JSONObject {
        if (HealthConnectClient.getSdkStatus(this) != HealthConnectClient.SDK_AVAILABLE) {
            return JSONObject().put("error", "unavailable")
        }
        val client = HealthConnectClient.getOrCreate(this)
        val granted = client.permissionController.getGrantedPermissions()
        if (!granted.contains(readSleepPermission)) {
            return JSONObject().put("error", "permission")
        }

        val end = Instant.now()
        val start = end.minus(Duration.ofDays(4))
        val response = client.readRecords(
            ReadRecordsRequest(
                recordType = SleepSessionRecord::class,
                timeRangeFilter = TimeRangeFilter.between(start, end)
            )
        )

        val zone = ZoneId.systemDefault()
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")

        // One night per wake-up date: keep the longest session, ignore short naps.
        val best = HashMap<String, SleepSessionRecord>()
        for (r in response.records) {
            val length = Duration.between(r.startTime, r.endTime)
            if (length.toMinutes() < 60) continue
            val date = r.endTime.atZone(zone).toLocalDate().toString()
            val current = best[date]
            if (current == null ||
                Duration.between(current.startTime, current.endTime).compareTo(length) < 0
            ) {
                best[date] = r
            }
        }

        val entries = JSONArray()
        for ((date, r) in best) {
            var deep = 0L
            var rem = 0L
            var light = 0L
            var awake = 0L
            for (st in r.stages) {
                val m = Duration.between(st.startTime, st.endTime).toMinutes()
                when (st.stage) {
                    SleepSessionRecord.STAGE_TYPE_DEEP -> deep += m
                    SleepSessionRecord.STAGE_TYPE_REM -> rem += m
                    SleepSessionRecord.STAGE_TYPE_LIGHT,
                    SleepSessionRecord.STAGE_TYPE_SLEEPING -> light += m
                    SleepSessionRecord.STAGE_TYPE_AWAKE,
                    SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
                    SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> awake += m
                }
            }
            val hasStages = r.stages.isNotEmpty()
            val e = JSONObject()
            e.put("date", date)
            e.put("bedtime", r.startTime.atZone(zone).format(timeFmt))
            e.put("wake", r.endTime.atZone(zone).format(timeFmt))
            e.put("deep", if (hasStages) deep else JSONObject.NULL)
            e.put("rem", if (hasStages) rem else JSONObject.NULL)
            e.put("light", if (hasStages) light else JSONObject.NULL)
            e.put("awake", if (hasStages) awake else JSONObject.NULL)
            entries.put(e)
        }
        return JSONObject().put("entries", entries)
    }
}
