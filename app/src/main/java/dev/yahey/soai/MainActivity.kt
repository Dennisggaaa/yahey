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
    private lateinit var root: LinearLayout
    private lateinit var body: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var prompt: EditText
    private lateinit var send: Button
    private lateinit var status: TextView
    private var tab = "reader"
    private var fileName = "Файл не выбран"
    private var fileBytes: ByteArray? = null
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
        render()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun glass(r: Int = 22) = GradientDrawable().apply {
        setColor(Color.argb(218, 255, 255, 255)); cornerRadius = dp(r).toFloat()
        setStroke(dp(1), Color.argb(210, 255, 255, 255))
    }
    private fun dark(r: Int = 22) = GradientDrawable(GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.rgb(88, 89, 98), Color.rgb(35, 36, 42))).apply { cornerRadius = dp(r).toFloat() }

    private fun buildUi() {
        root = LinearLayout(this).apply {
            orientation = 1; setPadding(dp(14), dp(10), dp(14), dp(8))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(248,248,250), Color.rgb(226,227,234), Color.rgb(244,244,248)))
        }
        val header = LinearLayout(this).apply {
            orientation = 0; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(15), dp(8), dp(12), dp(8)); background = glass(28)
        }
        header.addView(TextView(this).apply {
            text = "✦"; textSize = 22f; gravity = Gravity.CENTER; setTextColor(ink)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.WHITE, Color.rgb(180,182,193))).apply { shape = GradientDrawable.OVAL }
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        header.addView(TextView(this).apply {
            text = "Glass AI"; textSize = 18f; typeface = Typeface.DEFAULT_BOLD; setTextColor(ink)
            setPadding(dp(10),0,0,0)
        })
        header.addView(Space(this), LinearLayout.LayoutParams(0,1,1f))
        header.addView(TextView(this).apply {
            text = "● READY"; textSize = 11f; setTextColor(Color.rgb(47,157,101))
            setPadding(dp(10),dp(7),dp(10),dp(7)); background = glass(20)
        })
        root.addView(header, LinearLayout.LayoutParams(-1, dp(54)))
        val tabs = LinearLayout(this).apply { orientation = 0; setPadding(dp(4),dp(4),dp(4),dp(4)); background = glass(26) }
        tabs.addView(tabButton("AI-so-reader","reader"), LinearLayout.LayoutParams(0,dp(46),1f))
        tabs.addView(tabButton("AI-agent","agent"), LinearLayout.LayoutParams(0,dp(46),1f))
        val tp = LinearLayout.LayoutParams(-1,dp(56)); tp.topMargin = dp(12); root.addView(tabs,tp)
        scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false; setPadding(0,dp(10),0,dp(12)) }
        body = LinearLayout(this).apply { orientation = 1 }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1,0,1f))
        val dock = LinearLayout(this).apply { orientation = 1; setPadding(dp(8),dp(8),dp(8),dp(8)); background = glass(26) }
        val row = LinearLayout(this).apply { orientation = 0; gravity = Gravity.CENTER_VERTICAL }
        row.addView(Button(this).apply {
            text = "+"; textSize = 23f; setTextColor(ink); background = glass(20); setOnClickListener { openFile() }
        }, LinearLayout.LayoutParams(dp(46),dp(46)))
        prompt = EditText(this).apply {
            hint = "Напиши, что найти или изменить…"; textSize = 14f; setTextColor(ink); setHintTextColor(muted)
            minLines = 1; maxLines = 4; setPadding(dp(12),dp(8),dp(8),dp(8))
            background = GradientDrawable().apply { setColor(Color.argb(90,255,255,255)); cornerRadius = dp(18).toFloat() }
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_SEND) { sendMessage(); true } else false }
        }
        val pp = LinearLayout.LayoutParams(0,-2,1f); pp.marginStart = dp(8); row.addView(prompt,pp)
        send = Button(this).apply {
            text = "➤"; textSize = 18f; setTextColor(Color.WHITE); background = dark(24); setOnClickListener { sendMessage() }
        }
        val sp = LinearLayout.LayoutParams(dp(48),dp(48)); sp.marginStart = dp(8); row.addView(send,sp)
        dock.addView(row)
        status = TextView(this).apply { textSize = 11f; setTextColor(muted); setPadding(dp(4),dp(5),dp(4),0); setOnClickListener { openFile() } }
        dock.addView(status)
        val dockParams = LinearLayout.LayoutParams(-1,-2); dockParams.bottomMargin = dp(4); root.addView(dock,dockParams)
        setContentView(root)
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
        val base = field("API Base URL (HTTPS)",prefs.getString("$id.base","https://api.openai.com/v1") ?: "")
        val key = field("API key",prefs.getString("$id.key","") ?: "",true)
        val model = field("Model",prefs.getString("$id.model","") ?: "")
        val headers = field("Custom headers (JSON)",prefs.getString("$id.headers","{}") ?: "{}")
        val mode = Spinner(this)
        mode.adapter = ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,listOf("OpenAI-compatible","Anthropic Messages"))
        mode.setSelection(if (prefs.getString("$id.mode","openai") == "anthropic") 1 else 0)
        box.addView(mode)
        val dialog = AlertDialog.Builder(this).setTitle(if (id == "reader") "AI-so-reader API" else "AI-agent API")
            .setView(ScrollView(this).apply { addView(box) }).setNegativeButton("Закрыть",null).setPositiveButton("Сохранить",null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!validBase(base.text.toString()) || model.text.isBlank()) { toast("Нужен HTTPS Base URL и модель"); return@setOnClickListener }
                try {
                    val h = JSONObject(headers.text.toString()); require(h.length() <= 20)
                    val it = h.keys()
                    while (it.hasNext()) {
                        val n = it.next(); val v = h.optString(n)
                        require(n.matches(Regex("[A-Za-z0-9-]{1,64}")) && v.length <= 4096 && !v.contains("\\r") && !v.contains("\\n"))
                        require(!n.equals("Host",true) && !n.equals("Content-Length",true) && !n.equals("Connection",true))
                    }
                } catch (_: Exception) { toast("Некорректные custom headers"); return@setOnClickListener }
                prefs.edit().putString("$id.base",base.text.toString().trimEnd('/'))
                    .putString("$id.key",key.text.toString()).putString("$id.model",model.text.toString().trim())
                    .putString("$id.mode",if (mode.selectedItemPosition == 1) "anthropic" else "openai")
                    .putString("$id.headers",headers.text.toString()).apply()
                toast("Настройки сохранены"); dialog.dismiss()
            }
        }
        dialog.show()
    }

    private data class Profile(val base:String,val key:String,val model:String,val mode:String,val headers:JSONObject)
    private fun profile(id:String):Profile? {
        val b = prefs.getString("$id.base",null) ?: return null
        val m = prefs.getString("$id.model",null) ?: return null
        return Profile(b,prefs.getString("$id.key","") ?: "",m,prefs.getString("$id.mode","openai") ?: "openai",
            JSONObject(prefs.getString("$id.headers","{}") ?: "{}"))
    }

    private fun sendMessage() {
        if (busy) return
        val msg = prompt.text.toString().trim()
        if (msg.isEmpty()) return
        if (msg.length > 8000) return toast("Сообщение слишком длинное")
        val reader = tab == "reader"
        val history = if (reader) readerHistory else agentHistory
        val api = profile(if (reader) "reader" else "agent")
        if (api == null) { profileDialog(if (reader) "reader" else "agent"); toast("Сначала настрой API"); return }
        if (reader && fileBytes == null) return toast("Сначала прикрепи .so или ELF")
        prompt.setText("")
        while (history.length() >= 40) history.remove(0)
        history.put(JSONObject().put("role","user").put("content",msg))
        busy = true; send.isEnabled = false; render()
        val context = if (reader) readerContext(fileBytes!!) else ""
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
                runOnUiThread { busy = false; send.isEnabled = true; render() }
            } catch (e:Exception) {
                runOnUiThread {
                    busy = false; send.isEnabled = true
                    history.put(JSONObject().put("role","assistant").put("content","Ошибка: " + (e.message ?: "request failed")))
                    render()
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

    private fun callApi(api:Profile,messages:JSONArray,system:String):String {
        val anthropic = api.mode == "anthropic"
        val base = api.base.trimEnd('/')
        val endpoint = if (anthropic) { if (base.endsWith("/v1")) base+"/messages" else base+"/v1/messages" }
            else if (base.endsWith("/chat/completions")) base else base+"/chat/completions"
        val u = URL(endpoint)
        require(u.protocol == "https" && u.host.isNotBlank() && u.userInfo == null && u.query == null && u.ref == null)
        val c = u.openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false; c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 60000
        c.doOutput = true; c.setRequestProperty("Content-Type","application/json")
        if (api.key.isNotBlank()) c.setRequestProperty(if (anthropic) "x-api-key" else "Authorization",if (anthropic) api.key else "Bearer "+api.key)
        if (anthropic) c.setRequestProperty("anthropic-version","2023-06-01")
        val keys = api.headers.keys()
        while (keys.hasNext()) { val n=keys.next(); val v=api.headers.optString(n)
            require(n.matches(Regex("[A-Za-z0-9-]{1,64}")) && v.length<=4096 && !v.contains("\\r") && !v.contains("\\n"))
            require(!n.equals("Host",true) && !n.equals("Content-Length",true) && !n.equals("Connection",true))
            c.setRequestProperty(n,v)
        }
        val payload = JSONObject()
        if (anthropic) payload.put("model",api.model).put("max_tokens",4096).put("system",system).put("messages",messages)
        else {
            val ms = JSONArray().put(JSONObject().put("role","system").put("content",system))
            for (i in 0 until messages.length()) ms.put(messages.getJSONObject(i))
            payload.put("model",api.model).put("messages",ms).put("temperature",0.1)
        }
        val body = payload.toString().toByteArray(Charsets.UTF_8)
        require(body.size <= 512*1024) { "API request exceeds 512 KiB. Clear chat or use a smaller file." }
        try {
            c.outputStream.use { it.write(body) }
            val code=c.responseCode
            val stream=if (code in 200..299) c.inputStream else c.errorStream ?: ByteArrayInputStream(ByteArray(0))
            val text=readLimited(stream,1024*1024).toString(Charsets.UTF_8)
            if (code !in 200..299) throw IllegalStateException("HTTP "+code+": "+text.take(400))
            val json=JSONObject(text)
            return if (anthropic) {
                val a=json.getJSONArray("content")
                (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("text") }.joinToString("\n")
            } else json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
        } finally { c.disconnect() }
    }

    private fun openFile() {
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
                runOnUiThread { fileBytes=dataBytes; pendingPatch=null; render()
                    toast(if (dataBytes == null) "Не удалось прочитать файл" else "Загружено "+dataBytes.size+" bytes") }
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
    override fun onDestroy(){io.shutdownNow();super.onDestroy()}
}
