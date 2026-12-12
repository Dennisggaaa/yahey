package dev.yahey.soai

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.*
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var webView: WebView
    private var pickerTab = "reader"
    private lateinit var root: LinearLayout
    private lateinit var body: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var prompt: EditText
    private lateinit var send: Button
    private lateinit var status: TextView
    private var tab = "reader"
    private var fileName = "Файл не выбран"
    private var fileBytes: ByteArray? = null
    private var agentFileBytes: ByteArray? = null
    private var agentFileName = "Файл не выбран"
    private var pendingPatch: ByteArray? = null
    private var pendingName = "patched-library.so"
    private var busy = false
    private val readerHistory = JSONArray()
    private val agentHistory = JSONArray()
    private val ink = Color.rgb(31, 32, 37)
    private val muted = Color.rgb(111, 113, 122)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(237, 238, 243)
        window.navigationBarColor = Color.rgb(237, 238, 243)
        window.decorView.systemUiVisibility = 0x2000 or 0x10
        val master = MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        prefs = EncryptedSharedPreferences.create(this, "api_profiles", master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
        buildUi()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun glass(r: Int = 22) = GradientDrawable().apply {
        setColor(Color.argb(218, 255, 255, 255)); cornerRadius = dp(r).toFloat()
        setStroke(dp(1), Color.argb(210, 255, 255, 255))
    }
    private fun dark(r: Int = 22) = GradientDrawable(GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.rgb(88, 89, 98), Color.rgb(35, 36, 42))).apply { cornerRadius = dp(r).toFloat() }

    private fun buildUi() {
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.allowFileAccess = true
            settings.allowContentAccess = false
            settings.allowFileAccessFromFileURLs = false
            settings.allowUniversalAccessFromFileURLs = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                    return !url.startsWith("file:///android_asset/")
                }
                override fun onPageFinished(view: WebView, url: String) {
                    jsCall("onNativeReady", "Настройки API")
                }
            }
            addJavascriptInterface(Bridge(), "Native")
        }
        setContentView(webView)
        webView.loadUrl("file:///android_asset/glass_ai.html")
    }

    private inner class Bridge {
        @JavascriptInterface fun send(tabId: String, message: String) {
            runOnUiThread {
                tab = if (tabId == "agent") "agent" else "reader"
                sendMessage(message)
            }
        }
        @JavascriptInterface fun openFile(tabId: String) {
            runOnUiThread {
                tab = if (tabId == "agent") "agent" else "reader"
                this@MainActivity.openFile()
            }
        }
        @JavascriptInterface fun settings(tabId: String) {
            runOnUiThread { profileDialog(if (tabId == "agent") "agent" else "reader") }
        }
        @JavascriptInterface fun clearChat(tabId: String) {
            runOnUiThread {
                val target = if (tabId == "agent") agentHistory else readerHistory
                while (target.length() > 0) target.remove(0)
                if (tabId != "agent") pendingPatch = null
            }
        }
        @JavascriptInterface fun savePatch() {
            runOnUiThread { this@MainActivity.savePatch() }
        }
    }

    private fun jsCall(name: String, vararg values: String) {
        val args = JSONArray()
        values.forEach { args.put(it) }
        webView.post { webView.evaluateJavascript("window." + name + ".apply(null," + args.toString() + ")", null) }
    }

    private fun jsCallRaw(name: String, rawArgs: String) {
        webView.post { webView.evaluateJavascript("window." + name + "(" + rawArgs + ")", null) }
    }

    private fun tabButton(label: String, id: String) = Button(this).apply {
        text = label; textSize = 13f; isAllCaps = false
        setTextColor(if (tab == id) Color.WHITE else muted)
        background = if (tab == id) dark(22) else GradientDrawable().apply { setColor(Color.TRANSPARENT); cornerRadius = dp(22).toFloat() }
        setOnClickListener { tab = id; refreshTabs(); render() }
    }

    private fun refreshTabs() {
        val tabs = root.getChildAt(1) as LinearLayout
        tabs.removeAllViews()
        tabs.addView(tabButton("AI-so-reader","reader"), LinearLayout.LayoutParams(0,dp(46),1f))
        tabs.addView(tabButton("AI-agent","agent"), LinearLayout.LayoutParams(0,dp(46),1f))
    }

    private fun render() {
        body.removeAllViews()
        val reader = tab == "reader"
        title(if (reader) "AI-so-reader" else "AI-agent",
            if (reader) "Загрузи .so и опиши задачу обычным языком. ИИ исследует доступный бинарный контекст и подготовит проверяемый патч."
            else "Отдельный чат для общих задач, кода и работы с файлами.")
        val card = LinearLayout(this).apply { orientation = 1; setPadding(dp(14),dp(12),dp(14),dp(12)); background = glass(20) }
        card.addView(TextView(this).apply { text = if (fileBytes == null) "БИНАРНЫЙ ФАЙЛ" else "ВЫБРАННЫЙ ФАЙЛ"; textSize = 10f; setTextColor(muted) })
        card.addView(TextView(this).apply { text = fileName; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(ink); setPadding(0,dp(4),0,dp(2)) })
        card.addView(TextView(this).apply { text = fileBytes?.let { elfInfo(it) } ?: "Оригинал не изменяется. Результат будет сохранён отдельным файлом."; textSize = 11f; setTextColor(muted) })
        val cp = LinearLayout.LayoutParams(-1,-2); cp.topMargin = dp(10); body.addView(card,cp)
        val actions = LinearLayout(this).apply { orientation = 0 }
        actions.addView(smallButton(if (fileBytes == null) "Открыть .so" else "Заменить файл") { openFile() },
            LinearLayout.LayoutParams(0,dp(42),1f))
        val setp = LinearLayout.LayoutParams(0,dp(42),1f); setp.marginStart = dp(8)
        actions.addView(smallButton("Настройки API") { profileDialog(if (reader) "reader" else "agent") },setp)
        val ap = LinearLayout.LayoutParams(-1,-2); ap.topMargin = dp(8); body.addView(actions,ap)

        val history = if (reader) readerHistory else agentHistory
        if (history.length() == 0) {
            val welcome = if (reader)
                "Привет! Я помогу исследовать ELF/.so.\\n\\n• Найди нужную строку или функцию\\n• Покажи связанные смещения\\n• Предложи точечный патч\\n\\nВыбери файл и напиши, что нужно найти."
            else "Привет! Я AI-agent. Задавай вопросы, разбирай код или прикрепляй файлы для контекста."
            val w = TextView(this).apply { text = welcome; textSize = 14f; setTextColor(ink); setPadding(dp(15),dp(14),dp(15),dp(14)); background = glass(20) }
            val wp = LinearLayout.LayoutParams(-1,-2); wp.topMargin = dp(16); body.addView(w,wp)
        } else for (i in 0 until history.length()) {
            val item = history.getJSONObject(i)
            bubble(item.optString("role"), item.optString("content"))
        }
        if (reader && pendingPatch != null) {
            val save = Button(this).apply {
                text = "↓  Сохранить пропатченный .so"; isAllCaps = false; setTextColor(Color.WHITE); background = dark(18)
                setOnClickListener { savePatch() }
            }
            val bp = LinearLayout.LayoutParams(-1,dp(50)); bp.topMargin = dp(10); body.addView(save,bp)
            label("Подготовлена копия " + pendingName + ". Исходный файл не затронут.",11,muted)
        }
        val clear = smallButton("Очистить историю чата") {
            while (history.length() > 0) history.remove(0)
            if (reader) pendingPatch = null
            render()
        }
        val clp = LinearLayout.LayoutParams(-1,dp(40)); clp.topMargin = dp(18); body.addView(clear,clp)
        status.text = if (fileBytes == null) "＋ Прикрепи .so или ELF-файл" else "Прикреплён: " + fileName + " · " + fileBytes!!.size + " bytes"
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun title(t: String, sub: String) {
        label(t,25,ink,true)
        label(sub,12,muted)
    }
    private fun label(t: String, size: Int, color: Int, bold: Boolean = false) {
        val v = TextView(this).apply { text = t; textSize = size.toFloat(); setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD }
        body.addView(v)
    }
    private fun smallButton(t: String, action: () -> Unit) = Button(this).apply {
        text = t; textSize = 12f; isAllCaps = false; setTextColor(ink); background = glass(17); setOnClickListener { action() }
    }
    private fun bubble(role: String, text: String) {
        val row = LinearLayout(this).apply { orientation = 0; gravity = if (role == "user") Gravity.END else Gravity.START }
        val v = TextView(this).apply {
            this.text = text; textSize = 14f; setTextColor(if (role == "user") Color.WHITE else ink)
            setPadding(dp(14),dp(11),dp(14),dp(11)); background = if (role == "user") dark(20) else glass(20)
        }
        val lp = LinearLayout.LayoutParams((resources.displayMetrics.widthPixels * .82f).toInt(),-2); lp.bottomMargin = dp(9)
        row.addView(v,lp); body.addView(row)
    }

    private fun profileDialog(id: String) {
        val box = LinearLayout(this).apply { orientation = 1; setPadding(dp(20),dp(8),dp(20),dp(4)) }
        fun field(caption: String, value: String, secret: Boolean = false): EditText {
            box.addView(TextView(this).apply { text = caption; textSize = 12f; setTextColor(muted) })
            return EditText(this).apply {
                setText(value); textSize = 14f; setTextColor(ink); setSingleLine(true)
                if (secret) inputType = 129
                box.addView(this,LinearLayout.LayoutParams(-1,dp(48)))
            }
        }
        val base = field("Base URL",prefs.getString("api.base","https://api.openai.com/v1") ?: "")
        val key = field("API Key",prefs.getString("api.key","") ?: "",true)
        val dialog = AlertDialog.Builder(this).setTitle("Настройки API")
            .setView(ScrollView(this).apply { addView(box) }).setNegativeButton("Отмена",null).setPositiveButton("Сохранить",null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val normalized = base.text.toString().trim().trimEnd('/')
                if (!validBase(normalized) || key.text.isNullOrBlank()) {
                    toast("Укажи HTTPS Base URL и API Key"); return@setOnClickListener
                }
                prefs.edit().putString("api.base",normalized).putString("api.key",key.text.toString().trim())
                    .remove("api.detected_model").apply()
                toast("Настройки API сохранены"); dialog.dismiss()
            }
        }
        dialog.show()
    }

    private data class Profile(val base:String,val key:String)
    private fun profile():Profile? {
        val b = prefs.getString("api.base",null) ?: return null
        val k = prefs.getString("api.key","") ?: ""
        if (k.isBlank()) return null
        return Profile(b,k)
    }

    private fun apiHeaders(c: HttpURLConnection, api: Profile) {
        c.setRequestProperty("Content-Type","application/json")
        c.setRequestProperty("Authorization","Bearer " + api.key)
    }

    private fun discoverModel(api: Profile):String {
        val base = api.base.trimEnd('/')
        val endpoint = if (base.endsWith("/v1")) base + "/models" else base + "/v1/models"
        val u = URL(endpoint)
        require(u.protocol == "https" && u.host.isNotBlank() && u.userInfo == null && u.query == null && u.ref == null)
        val c = u.openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false; c.requestMethod = "GET"; c.connectTimeout = 15000; c.readTimeout = 30000
        apiHeaders(c,api)
        try {
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream ?: ByteArrayInputStream(ByteArray(0))
            val raw = readLimited(stream,1024*1024).toString(Charsets.UTF_8)
            if (code !in 200..299) throw IllegalStateException("Не удалось получить модели API (HTTP $code): " + raw.take(300))
            val data = JSONObject(raw).optJSONArray("data") ?: throw IllegalStateException("API не вернул список моделей через /models")
            val models = (0 until data.length()).mapNotNull { data.optJSONObject(it) }
            run {
                val textOnly = models.filter { model ->
                    val modes = model.optJSONObject("architecture")?.optJSONArray("output_modalities")
                    modes != null && (0 until modes.length()).any { modes.optString(it).equals("text", true) } &&
                        (0 until modes.length()).none { modes.optString(it).equals("image", true) || modes.optString(it).equals("video", true) }
                }
                val candidates = if (textOnly.isNotEmpty()) textOnly else models.filter {
                    val id = it.optString("id").lowercase()
                    id.isNotBlank() && !Regex("image|video|audio|tts|whisper|embed|rerank|moderation|transcri").containsMatchIn(id)
                }
                val chosen = candidates.firstOrNull { it.optString("id") == "openai/gpt-4o-mini" }
                    ?: candidates.firstOrNull { it.optString("id").contains("gpt-4o-mini", true) }
                    ?: candidates.firstOrNull { it.optString("id").contains("gpt-4.1-mini", true) }
                    ?: candidates.firstOrNull { it.optString("id").contains("claude", true) || it.optString("id").contains("deepseek", true) }
                    ?: candidates.firstOrNull()
                    ?: throw IllegalStateException("Не найдено ни одной текстовой модели. Проверь доступные модели API.")
                val id = chosen.optString("id")
                require(id.isNotBlank()) { "Провайдер вернул модель без ID" }
                prefs.edit().putString("api.detected_model",id).apply()
                return id
            }
        } finally { c.disconnect() }
    }
    private fun sendMessage(input: String) {
        if (busy) return
        val msg = input.trim()
        if (msg.isEmpty()) return
        if (msg.length > 8000) { jsCallRaw("onNativeBusy", "false"); jsCall("onNativeError", if (tab == "agent") "agent" else "reader", "Сообщение слишком длинное"); return toast("Сообщение слишком длинное") }
        val reader = tab == "reader"
        val chatId = if (reader) "reader" else "agent"
        val history = if (reader) readerHistory else agentHistory
        val api = profile()
        if (api == null) { jsCallRaw("onNativeBusy", "false"); jsCall("onNativeError", chatId, "Сначала укажи Base URL и API Key в настройках."); profileDialog(chatId); toast("Настрой Base URL и API Key"); return }
        if (reader && fileBytes == null) { jsCallRaw("onNativeBusy", "false"); jsCall("onNativeError", chatId, "Сначала прикрепи .so или ELF-файл."); return toast("Сначала прикрепи .so или ELF") }
        while (history.length() >= 40) history.remove(0)
        history.put(JSONObject().put("role","user").put("content",msg))
        busy = true; jsCallRaw("onNativeBusy", "true")
        if (reader) { pendingPatch = null; jsCall("onNativePatchClear") }
        val context = if (reader) readerContext(fileBytes!!) else agentContext()
        val system = if (reader)
            "You are an ELF shared-library analysis and patch planning assistant. The user is authorized to modify this file. Analyze only supplied bytes and metadata; never invent offsets or bytes. If evidence is insufficient, ask for more data. Return STRICT JSON only: {\"message\":\"answer\",\"patches\":[{\"offset\":\"0x1234\",\"expected\":\"AA BB\",\"replacement\":\"90 90\",\"reason\":\"why\"}]}. Empty patches array unless exact offsets and expected bytes are grounded in supplied context. Expected and replacement lengths must match. Keep patches minimal. " + context
        else "You are a helpful AI-agent. Answer in the user's language."
        io.execute {
            try {
                val answer = callApi(api,history,system)
                var shown = answer
                if (reader) {
                    val plan = parsePlan(answer)
                    if (plan != null) {
                        shown = plan.first
                        if (plan.second.isNotEmpty()) {
                            pendingPatch = applyPlan(fileBytes!!,plan.second)
                            pendingName = "patched-" + fileName.substringAfterLast('/').ifBlank { "library.so" }
                            shown += "\n\nПроверка пройдена: " + plan.second.size + " патч(ей) применено к копии. Сохрани результат кнопкой ниже."
                        }
                    }
                }
                history.put(JSONObject().put("role","assistant").put("content",shown))
                while (history.length() > 40) history.remove(0)
                runOnUiThread {
                    busy = false
                    if (reader && pendingPatch != null) jsCall("onNativePatch", pendingName)
                    jsCallRaw("onNativeBusy", "false")
                    jsCall("onNativeMessage", chatId, "assistant", shown)
                }
            } catch (e:Exception) {
                runOnUiThread {
                    busy = false
                    val errorText = "Ошибка: " + (e.message ?: "request failed")
                    history.put(JSONObject().put("role","assistant").put("content",errorText))
                    jsCallRaw("onNativeBusy", "false")
                    jsCall("onNativeError", chatId, errorText)
                }
            }
        }
    }

    private fun parsePlan(raw:String):Pair<String,List<JSONObject>>? {
        return try {
            val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
            if (a < 0 || b <= a) null else {
                val obj = JSONObject(raw.substring(a,b+1))
                val arr = obj.optJSONArray("patches") ?: JSONArray()
                require(arr.length() <= 128)
                Pair(obj.optString("message",raw),(0 until arr.length()).map { arr.getJSONObject(it) })
            }
        } catch (_:Exception) { null }
    }

    private fun bytesHex(s:String):ByteArray {
        val h = s.replace(Regex("[^0-9a-fA-F]"),"")
        require(h.isNotEmpty() && h.length % 2 == 0)
        return ByteArray(h.length/2) { h.substring(it*2,it*2+2).toInt(16).toByte() }
    }

    private fun applyPlan(src:ByteArray, patches:List<JSONObject>):ByteArray {
        require(patches.isNotEmpty())
        val out = src.copyOf()
        val ranges = ArrayList<IntRange>()
        for (p in patches) {
            val off = p.getString("offset").trim().removePrefix("0x").removePrefix("0X").toLong(16)
            val old = bytesHex(p.getString("expected")); val new = bytesHex(p.getString("replacement"))
            require(old.size == new.size && old.size <= 4096 && off >= 0 && off <= src.size-old.size)
            val start = off.toInt(); val range = start until (start+old.size)
            require(ranges.none { it.first <= range.last && range.first <= it.last }) { "Overlapping patches" }
            require(src.copyOfRange(start,start+old.size).contentEquals(old)) { "Expected bytes mismatch at 0x" + start.toString(16) }
            ranges.add(range); System.arraycopy(new,0,out,start,new.size)
        }
        return out
    }

    private fun readerContext(bytes:ByteArray):String {
        val strings = Regex("[\\x20-\\x7E]{5,}").findAll(bytes.toString(Charsets.ISO_8859_1))
            .map { it.value.take(160) }.distinct().take(100).toList()
        val head = bytes.take(2048).joinToString(" ") { "%02X".format(it) }
        val full = if (bytes.size <= 96*1024) "\nBase64 binary: " + android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP)
            else "\nFile exceeds inline binary limit; only strings and first 2048 bytes are supplied."
        return "File: " + fileName + "\n" + elfInfo(bytes) + "\nPrintable strings:\n" +
            strings.joinToString("\n") + "\nFirst 2048 bytes hex: " + head + full
    }

    private fun agentContext():String {
        val bytes = agentFileBytes ?: return ""
        val name = agentFileName
        val preview = if (bytes.size <= 96*1024) {
            val text = bytes.toString(Charsets.UTF_8)
            if (text.count { it == '\uFFFD' } < maxOf(2,text.length/100)) "\nAttachment text:\n" + text.take(60000)
            else "\nAttachment base64:\n" + android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP)
        } else "\nAttachment preview (first 4096 bytes, base64):\n" + android.util.Base64.encodeToString(bytes.copyOfRange(0,minOf(bytes.size,4096)),android.util.Base64.NO_WRAP)
        return "\nUser attached file: " + name + " (" + bytes.size + " bytes)." + preview
    }

    private fun callApi(api:Profile,messages:JSONArray,system:String):String {
        val model = discoverModel(api)
        val base = api.base.trimEnd('/')
        val endpoint = if (base.endsWith("/v1")) base + "/chat/completions" else base + "/v1/chat/completions"
        val u = URL(endpoint)
        require(u.protocol == "https" && u.host.isNotBlank() && u.userInfo == null && u.query == null && u.ref == null)
        val c = u.openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false; c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 60000
        c.doOutput = true; apiHeaders(c,api)
        val payload = JSONObject()
        val ms = JSONArray().put(JSONObject().put("role","system").put("content",system))
        for (i in 0 until messages.length()) ms.put(messages.getJSONObject(i))
        payload.put("model",model).put("messages",ms).put("temperature",0.1).put("modalities",JSONArray().put("text"))
        val body = payload.toString().toByteArray(Charsets.UTF_8)
        require(body.size <= 512*1024) { "API request exceeds 512 KiB. Clear chat or use a smaller file." }
        try {
            c.outputStream.use { it.write(body) }
            val code=c.responseCode
            val stream=if (code in 200..299) c.inputStream else c.errorStream ?: ByteArrayInputStream(ByteArray(0))
            val text=readLimited(stream,1024*1024).toString(Charsets.UTF_8)
            if (code !in 200..299) throw IllegalStateException("HTTP "+code+": "+text.take(700) + if (code == 402 && (text.contains("image",true) || text.contains("video",true))) "\nПровайдер отклонил выбранную модель как image/video output. Запрос принудительно ограничен text; проверь Base URL и доступные текстовые модели." else "")
            val json=JSONObject(text)
            val message=json.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
            val content=message.optString("content")
            if (content.isNotBlank()) return content
            val refusal=message.optString("refusal")
            throw IllegalStateException(if(refusal.isNotBlank()) refusal else "API вернул пустой ответ")
        } finally { c.disconnect() }
    }

    private fun openFile() {
        pickerTab = tab
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type="*/*"; addCategory(Intent.CATEGORY_OPENABLE) },41)
    }
    private fun savePatch() {
        if (pendingPatch == null) return
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type="application/octet-stream"; putExtra(Intent.EXTRA_TITLE,pendingName)
        },42)
    }
    @Deprecated("Use Activity Result APIs")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (resultCode != Activity.RESULT_OK) return
        val uri=data?.data ?: return
        if (requestCode == 42) {
            val bytes=pendingPatch ?: return
            io.execute { try {
                (contentResolver.openOutputStream(uri,"w") ?: error("Cannot open output")).use { it.write(bytes) }
                runOnUiThread { toast("Сохранена копия. Оригинал не изменён.") }
            } catch(e:Exception) { toast("Ошибка сохранения: "+(e.message ?: "write failed")) } }
        } else if (requestCode == 41) {
            try { contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_:Exception) {}
            fileName=uri.lastPathSegment ?: "library.so"
            io.execute {
                val dataBytes=try { contentResolver.openInputStream(uri)?.use { readLimited(it,32*1024*1024) } }
                    catch(e:Exception) { null }
                runOnUiThread {
                    if (pickerTab == "reader") { fileBytes=dataBytes; fileName=uri.lastPathSegment ?: "library.so"; pendingPatch=null }
                    else { agentFileBytes=dataBytes; agentFileName=uri.lastPathSegment ?: "attachment" }
                    if (dataBytes != null) jsCall("onNativeFile", pickerTab, if (pickerTab == "reader") fileName else agentFileName, if (pickerTab == "reader") elfInfo(dataBytes) else dataBytes.size.toString() + " bytes")
                    toast(if (dataBytes == null) "Не удалось прочитать файл" else "Загружено "+dataBytes.size+" bytes")
                }
            }
        }
    }

    private fun validBase(s:String)=try { val u=URL(s.trim()); u.protocol=="https" && u.host.isNotBlank() && u.userInfo==null && u.query==null && u.ref==null && s.length<=2048 } catch(_:Exception){false}
    private fun readLimited(input:InputStream,limit:Int):ByteArray {
        val out=ByteArrayOutputStream(); val b=ByteArray(8192); var total=0
        while(true){ val n=input.read(b); if(n<0)break; total+=n; require(total<=limit){"Input exceeds size limit"}; out.write(b,0,n) }
        return out.toByteArray()
    }
    private fun elfInfo(b:ByteArray):String {
        if(b.size<20 || b[0]!=0x7f.toByte() || b[1]!=0x45.toByte() || b[2]!=0x4c.toByte() || b[3]!=0x46.toByte()) return "Not ELF or truncated · "+b.size+" bytes"
        val le=b[5].toInt()==1
        val m=if(le)(b[18].toInt() and 255) or ((b[19].toInt() and 255) shl 8) else ((b[18].toInt() and 255) shl 8) or (b[19].toInt() and 255)
        val arch=when(m){183->"AArch64";40->"ARM";62->"x86_64";3->"x86";else->"machine "+m}
        return (if(b[4].toInt()==2)"ELF64" else "ELF32")+" · "+arch+" · "+(if(le)"little-endian" else "big-endian")+" · "+b.size+" bytes"
    }
    private fun toast(s:String){runOnUiThread{Toast.makeText(this,s,Toast.LENGTH_LONG).show()}}
    override fun onDestroy(){io.shutdownNow(); if (::webView.isInitialized) { webView.stopLoading(); webView.destroy() }; super.onDestroy()}
}
