package dev.yahey.soai

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream\nimport java.io.InputStream\nimport java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var root: LinearLayout
    private lateinit var body: LinearLayout
    private var tab = "reader"
    private var fileUri: Uri? = null
    private var fileName = "No file selected"
    private var fileBytes: ByteArray? = null
    private var pendingPatch: ByteArray? = null
    private val history = JSONArray()
    private lateinit var chat: TextView
    private lateinit var prompt: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val master = MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        prefs = EncryptedSharedPreferences.create(this, "api_profiles", master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
        root = LinearLayout(this).apply { orientation = 1; setPadding(24, 16, 24, 12); setBackgroundColor(0xFF10151D.toInt()) }
        root.addView(TextView(this).apply { text = "SO AI TOOLKIT"; textSize = 22f; setTextColor(0xFF00D1B2.toInt()); gravity = Gravity.CENTER })
        val tabs = LinearLayout(this).apply { orientation = 0 }
        tabs.addView(Button(this).apply { text = "AI-so-reader"; setOnClickListener { showReader() } }, LinearLayout.LayoutParams(0, 52, 1f))
        tabs.addView(Button(this).apply { text = "AI-agent"; setOnClickListener { showAgent() } }, LinearLayout.LayoutParams(0, 52, 1f))
        root.addView(tabs)
        body = LinearLayout(this).apply { orientation = 1 }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        showReader()
    }

    private fun heading(s: String) { body.addView(TextView(this).apply { text = s; textSize = 19f; setTextColor(-1); setPadding(0, 16, 0, 8) }) }
    private fun info(s: String) { body.addView(TextView(this).apply { text = s; textSize = 13f; setTextColor(0xFFB7C2D0.toInt()); setPadding(0, 5, 0, 8) }) }
    private fun button(s: String, f: () -> Unit) { body.addView(Button(this).apply { text = s; setOnClickListener { f() } }) }
    private fun input(h: String, v: String = "", secret: Boolean = false): EditText {
        val e = EditText(this).apply { hint = h; setText(v); setTextColor(-1); setHintTextColor(0xFF8995A5.toInt()) }
        if (secret) e.inputType = 129
        body.addView(e)
        return e
    }

    private fun showReader() {
        tab = "reader"; body.removeAllViews()
        heading("AI-so-reader")
        info("ELF inspector. Patches are written to a new file; the original is preserved.")
        button("Open .so / ELF file") { openFile() }
        info("Selected: " + fileName)
        fileBytes?.let { info(elfInfo(it)) }
        heading("Byte patch")
        info("Offset is hexadecimal. Expected and replacement bytes must have equal lengths.")
        val offset = input("Offset, e.g. 0x120")
        val expected = input("Expected bytes, e.g. 00 A1 FF")
        val replacement = input("Replacement bytes, e.g. 01 A1 FF")
        button("Validate and save patched copy") {
            val data = fileBytes
            val off = try { offset.text.toString().trim().removePrefix("0x").toLong(16).toInt() } catch (_: Exception) { -1 }
            val old = hex(expected.text.toString())
            val fresh = hex(replacement.text.toString())
            if (data == null || off < 0 || old == null || fresh == null || old.isEmpty() || old.size != fresh.size ||
                old.size > data.size || off > data.size - old.size || !data.copyOfRange(off, off + old.size).contentEquals(old)) {
                toast("Patch validation failed: check offset and expected bytes"); return@button
            }
            val changed = data.copyOf()
            System.arraycopy(fresh, 0, changed, off, fresh.size)
            pendingPatch = changed
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "application/octet-stream"
                putExtra(Intent.EXTRA_TITLE, "patched-" + fileName.substringAfterLast('/'))
            }, 42)
        }
        heading("Reader API settings")
        profileForm("reader")
        button("Test Reader API") { testApi("reader") }
    }

    private fun showAgent() {
        tab = "agent"; body.removeAllViews()
        heading("AI-agent")
        info("Chat with your configured model. Attach a file to send its ELF metadata; binary bytes are not uploaded automatically.")
        button("Attach file") { openFile() }
        button("File workspace — browse / create / delete") { startActivity(Intent(this, FileManagerActivity::class.java)) }
        button("Open selected binary in patch workspace") { showReader() }
        info("Context: " + fileName)
        chat = TextView(this).apply { setTextColor(-1); textSize = 14f; text = historyText() }
        body.addView(chat)
        prompt = input("Message the agent…")
        button("Send message") {
            val q = prompt.text.toString().trim()
            if (q.isNotEmpty()) {
                prompt.setText("")
                history.put(JSONObject().put("role", "user").put("content", q))
                chat.text = historyText() + "\nThinking…"
                val p = profile("agent")
                if (p == null) { toast("Save Agent API settings first"); return@button }
                val context = fileBytes?.let { "\nSelected file: " + fileName + ". " + elfInfo(it) } ?: ""
                io.execute {
                    try {
                        val answer = callApi(p, history, context)
                        history.put(JSONObject().put("role", "assistant").put("content", answer))
                        runOnUiThread { chat.text = historyText() }
                    } catch (e: Exception) { runOnUiThread { toast("API error: " + e.message) } }
                }
            }
        }
        button("Clear chat") { while (history.length() > 0) history.remove(0); chat.text = "" }
        heading("Agent API settings")
        profileForm("agent")
        button("Test Agent API") { testApi("agent") }
    }

    private fun profileForm(id: String) {
        val base = input("API Base URL (HTTPS)", prefs.getString(id + ".base", "https://api.openai.com/v1") ?: "")
        val key = input("API Key", prefs.getString(id + ".key", "") ?: "", true)
        val model = input("Model ID", prefs.getString(id + ".model", "") ?: "")
        val mode = Spinner(this)
        mode.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("OpenAI-compatible", "Anthropic Messages"))
        mode.setSelection(if (prefs.getString(id + ".mode", "openai") == "anthropic") 1 else 0)
        body.addView(mode)
        val headers = input("Custom headers as JSON object", prefs.getString(id + ".headers", "{}") ?: "{}")
        button("Save " + id + " profile") {
            if (!validBaseUrl(base.text.toString()) || model.text.isBlank()) { toast("Enter a valid HTTPS Base URL without credentials, query, or fragment, and a model"); return@button }
            try { JSONObject(headers.text.toString()) } catch (_: Exception) { toast("Headers must be valid JSON"); return@button }
            prefs.edit().putString(id + ".base", base.text.toString().trimEnd('/'))
                .putString(id + ".key", key.text.toString()).putString(id + ".model", model.text.toString())
                .putString(id + ".mode", if (mode.selectedItemPosition == 1) "anthropic" else "openai")
                .putString(id + ".headers", headers.text.toString()).apply()
            toast("Saved in encrypted local storage")
        }
    }

    private data class ApiProfile(val base: String, val key: String, val model: String, val mode: String, val headers: JSONObject)
    private fun profile(id: String): ApiProfile? {
        val base = prefs.getString(id + ".base", null) ?: return null
        val model = prefs.getString(id + ".model", null) ?: return null
        return ApiProfile(base, prefs.getString(id + ".key", "") ?: "", model,
            prefs.getString(id + ".mode", "openai") ?: "openai", JSONObject(prefs.getString(id + ".headers", "{}") ?: "{}"))
    }
    private fun testApi(id: String) {
        val p = profile(id) ?: run { toast("Save profile first"); return }
        io.execute {
            try {
                val result = callApi(p, JSONArray().put(JSONObject().put("role", "user").put("content", "Reply only: API connection successful")), "")
                runOnUiThread { toast("Connected: " + result.take(90)) }
            } catch (e: Exception) { runOnUiThread { toast("Connection failed: " + e.message) } }
        }
    }
    private fun callApi(p: ApiProfile, messages: JSONArray, context: String): String {
        val anthropic = p.mode == "anthropic"
        val endpoint = if (anthropic) p.base.trimEnd('/') + "/v1/messages"
            else if (p.base.endsWith("/chat/completions")) p.base else p.base.trimEnd('/') + "/chat/completions"
        val parsedUrl = URL(endpoint)
        require(parsedUrl.protocol == "https" && parsedUrl.host.isNotBlank() && parsedUrl.userInfo == null) { "Only HTTPS API endpoints are allowed" }
        val c = parsedUrl.openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 30000; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        val it = p.headers.keys()
        while (it.hasNext()) {
            val k = it.next()
            val v = p.headers.optString(k)
            require(k.matches(Regex("[A-Za-z0-9-]{1,64}")) && v.length <= 4096 && !v.contains("\\r") && !v.contains("\\n")) { "Invalid custom header" }
            require(!k.equals("Host", true) && !k.equals("Content-Length", true) && !k.equals("Connection", true)) { "Restricted custom header: $k" }
            c.setRequestProperty(k, v)
        }
        val payload = JSONObject()
        if (anthropic) {
            c.setRequestProperty("x-api-key", p.key); c.setRequestProperty("anthropic-version", "2023-06-01")
            payload.put("model", p.model).put("max_tokens", 2048)
            val arr = JSONArray()
            for (i in 0 until messages.length()) if (messages.getJSONObject(i).optString("role") != "system") arr.put(messages.getJSONObject(i))
            payload.put("messages", arr).put("system", "You are an ELF reverse-engineering assistant. Explain findings and propose authorized, safe patches. Do not claim to edit local files. " + context)
        } else {
            if (p.key.isNotBlank()) c.setRequestProperty("Authorization", "Bearer " + p.key)
            val arr = JSONArray().put(JSONObject().put("role", "system").put("content", "You are an ELF analysis assistant. Help inspect ELF binaries and design authorized patches. You cannot directly edit local files. " + context))
            for (i in 0 until messages.length()) arr.put(messages.getJSONObject(i))
            payload.put("model", p.model).put("messages", arr)
        }
        c.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val raw = try { readLimited(stream, 1024 * 1024).toString(Charsets.UTF_8) } finally { c.disconnect() }
        if (code !in 200..299) throw IllegalStateException("HTTP " + code + ": " + raw.take(400))
        val json = JSONObject(raw)
        return if (anthropic) json.getJSONArray("content").getJSONObject(0).optString("text")
            else json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
    }

    private fun openFile() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE) }, 41)
    }
    @Deprecated("Use Activity Result APIs")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == 42) {
            val bytes = pendingPatch ?: return
            io.execute {
                try {
                    contentResolver.openOutputStream(uri, "w")!!.use { it.write(bytes) }
                    runOnUiThread { toast("Patched copy saved; original unchanged") }
                } catch (e: Exception) { runOnUiThread { toast("Save failed: " + e.message) } }
            }
        } else if (requestCode == 41) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            fileUri = uri; fileName = uri.lastPathSegment ?: "selected file"
            io.execute {
                val bytes = contentResolver.openInputStream(uri)?.use { readLimited(it, MAX_FILE_BYTES) }
                runOnUiThread {
                    fileBytes = bytes
                    if (tab == "reader") showReader() else showAgent()
                    toast(if (bytes == null) "Unable to read file" else "Loaded " + fileName + " (" + bytes.size + " bytes)")
                }
            }
        }
    }
    private fun validBaseUrl(value: String): Boolean = try {
        val u = URL(value.trim())
        u.protocol == "https" && u.host.isNotBlank() && u.userInfo == null && u.query == null && u.ref == null &&
            u.path.length <= 512 && value.length <= 2048
    } catch (_: Exception) { false }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= limit) { "File or API response exceeds the configured size limit" }
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= limit) { "Input exceeds size limit" }
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    private fun elfInfo(b: ByteArray): String {
        if (b.size < 20 || b[0] != 0x7f.toByte() || b[1] != 0x45.toByte() || b[2] != 0x4c.toByte() || b[3] != 0x46.toByte()) return "Not ELF or truncated. Size: " + b.size
        val cls = if (b[4].toInt() == 2) "ELF64" else "ELF32"
        val machine = (b[18].toInt() and 255) or ((b[19].toInt() and 255) shl 8)
        val arch = when (machine) { 183 -> "AArch64"; 40 -> "ARM"; 62 -> "x86_64"; 3 -> "x86"; else -> "machine " + machine }
        return cls + " | " + arch + " | " + (if (b[5].toInt() == 1) "little-endian" else "big-endian") + " | " + b.size + " bytes"
    }
    private fun hex(s: String): ByteArray? = try {
        val t = s.replace(Regex("[^0-9a-fA-F]"), "")
        if (t.isEmpty() || t.length % 2 != 0) null else ByteArray(t.length / 2) { i -> t.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    } catch (_: Exception) { null }
    private fun historyText(): String {
        val b = StringBuilder()
        for (i in 0 until history.length()) { val m = history.getJSONObject(i); b.append(if (m.optString("role") == "user") "YOU" else "AI").append(": ").append(m.optString("content")).append("\n\n") }
        return b.toString()
    }
    private fun toast(s: String) = runOnUiThread { Toast.makeText(this, s, Toast.LENGTH_LONG).show() }
    companion object { private const val MAX_FILE_BYTES = 32 * 1024 * 1024 }\n    override fun onDestroy() { io.shutdownNow(); super.onDestroy() }
}
