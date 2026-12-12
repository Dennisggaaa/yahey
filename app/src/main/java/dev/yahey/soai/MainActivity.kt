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
    private var tab = "reader"
    private var fileName = "No file selected"
    private var fileBytes: ByteArray? = null
    private var pendingPatch: ByteArray? = null
    private val history = JSONArray()
    private lateinit var chat: TextView
    private lateinit var prompt: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val master = MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        prefs = EncryptedSharedPreferences.create(
            this, "api_profiles", master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
        root = LinearLayout(this).apply {
            orientation = 1
            setPadding(24, 16, 24, 12)
            setBackgroundColor(0xFF10151D.toInt())
        }
        root.addView(TextView(this).apply {
            text = "SO AI TOOLKIT"
            textSize = 22f
            setTextColor(0xFF00D1B2.toInt())
            gravity = Gravity.CENTER
        })
        val tabs = LinearLayout(this).apply { orientation = 0 }
        tabs.addView(Button(this).apply {
            text = "AI-so-reader"
            setOnClickListener { showReader() }
        }, LinearLayout.LayoutParams(0, 52, 1f))
        tabs.addView(Button(this).apply {
            text = "AI-agent"
            setOnClickListener { showAgent() }
        }, LinearLayout.LayoutParams(0, 52, 1f))
        root.addView(tabs)
        body = LinearLayout(this).apply { orientation = 1 }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        showReader()
    }

    private fun heading(value: String) {
        body.addView(TextView(this).apply {
            text = value
            textSize = 19f
            setTextColor(-1)
            setPadding(0, 16, 0, 8)
        })
    }

    private fun info(value: String) {
        body.addView(TextView(this).apply {
            text = value
            textSize = 13f
            setTextColor(0xFFB7C2D0.toInt())
            setPadding(0, 5, 0, 8)
        })
    }

    private fun button(label: String, action: () -> Unit) {
        body.addView(Button(this).apply {
            text = label
            setOnClickListener { action() }
        })
    }

    private fun input(hintText: String, value: String = "", secret: Boolean = false): EditText {
        val edit = EditText(this).apply {
            hint = hintText
            setText(value)
            setTextColor(-1)
            setHintTextColor(0xFF8995A5.toInt())
        }
        if (secret) edit.inputType = 129
        body.addView(edit)
        return edit
    }

    private fun showReader() {
        tab = "reader"
        body.removeAllViews()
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
            val off = try {
                offset.text.toString().trim().removePrefix("0x").removePrefix("0X")
                    .toLong(16).let { if (it in 0..Int.MAX_VALUE.toLong()) it.toInt() else -1 }
            } catch (_: Exception) { -1 }
            val oldBytes = hex(expected.text.toString())
            val newBytes = hex(replacement.text.toString())
            if (data == null || off < 0 || oldBytes == null || newBytes == null ||
                oldBytes.isEmpty() || oldBytes.size != newBytes.size ||
                oldBytes.size > data.size || off > data.size - oldBytes.size ||
                !data.copyOfRange(off, off + oldBytes.size).contentEquals(oldBytes)) {
                toast("Patch validation failed: check offset and expected bytes")
                return@button
            }
            val changed = data.copyOf()
            System.arraycopy(newBytes, 0, changed, off, newBytes.size)
            pendingPatch = changed
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_TITLE, "patched-" + fileName.substringAfterLast('/'))
            }, REQUEST_SAVE_PATCH)
        }
        heading("Reader API settings")
        profileForm("reader")
        button("Test Reader API") { testApi("reader") }
    }

    private fun showAgent() {
        tab = "agent"
        body.removeAllViews()
        heading("AI-agent")
        info("Attach a file to provide ELF metadata. Binary contents are not uploaded automatically.")
        button("Attach file") { openFile() }
        button("File workspace — browse / create / delete") {
            startActivity(Intent(this, FileManagerActivity::class.java))
        }
        button("Open selected binary in patch workspace") { showReader() }
        info("Context: " + fileName)
        chat = TextView(this).apply {
            setTextColor(-1)
            textSize = 14f
            text = historyText()
        }
        body.addView(chat)
        prompt = input("Message the agent…")
        button("Send message") { sendAgentMessage() }
        button("Clear chat") {
            while (history.length() > 0) history.remove(0)
            chat.text = ""
        }
        heading("Agent API settings")
        profileForm("agent")
        button("Test Agent API") { testApi("agent") }
    }

    private fun sendAgentMessage() {
        val message = prompt.text.toString().trim()
        if (message.isEmpty()) return
        if (message.length > MAX_PROMPT_CHARS) {
            toast("Message is too long (maximum 8000 characters)")
            return
        }
        val api = profile("agent")
        if (api == null) {
            toast("Save Agent API settings first")
            return
        }
        prompt.setText("")
        while (history.length() >= MAX_HISTORY_MESSAGES) history.remove(0)
        history.put(JSONObject().put("role", "user").put("content", message))
        chat.text = historyText() + "\nThinking…"
        val context = fileBytes?.let { "\nSelected file: " + fileName + ". " + elfInfo(it) } ?: ""
        io.execute {
            try {
                val answer = callApi(api, history, context)
                history.put(JSONObject().put("role", "assistant").put("content", answer))
                while (history.length() > MAX_HISTORY_MESSAGES) history.remove(0)
                runOnUiThread { chat.text = historyText() }
            } catch (e: Exception) {
                runOnUiThread { toast("API error: " + (e.message ?: "request failed")) }
            }
        }
    }

    private fun profileForm(id: String) {
        val base = input("API Base URL (HTTPS)", prefs.getString(id + ".base", "https://api.openai.com/v1") ?: "")
        val key = input("API Key", prefs.getString(id + ".key", "") ?: "", true)
        val model = input("Model ID", prefs.getString(id + ".model", "") ?: "")
        val mode = Spinner(this)
        mode.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            listOf("OpenAI-compatible", "Anthropic Messages")
        )
        mode.setSelection(if (prefs.getString(id + ".mode", "openai") == "anthropic") 1 else 0)
        body.addView(mode)
        val headers = input("Custom headers as JSON object", prefs.getString(id + ".headers", "{}") ?: "{}")
        button("Save " + id + " profile") {
            if (!validBaseUrl(base.text.toString()) || model.text.isBlank()) {
                toast("Enter a valid HTTPS Base URL and model")
                return@button
            }
            try {
                val parsedHeaders = JSONObject(headers.text.toString())
                require(parsedHeaders.length() <= MAX_CUSTOM_HEADERS)
            } catch (_: Exception) {
                toast("Headers must be a JSON object with at most 20 entries")
                return@button
            }
            prefs.edit()
                .putString(id + ".base", base.text.toString().trimEnd('/'))
                .putString(id + ".key", key.text.toString())
                .putString(id + ".model", model.text.toString())
                .putString(id + ".mode", if (mode.selectedItemPosition == 1) "anthropic" else "openai")
                .putString(id + ".headers", headers.text.toString())
                .apply()
            toast("Saved in encrypted local storage")
        }
    }

    private data class ApiProfile(
        val base: String,
        val key: String,
        val model: String,
        val mode: String,
        val headers: JSONObject
    )

    private fun profile(id: String): ApiProfile? {
        val base = prefs.getString(id + ".base", null) ?: return null
        val model = prefs.getString(id + ".model", null) ?: return null
        return ApiProfile(
            base,
            prefs.getString(id + ".key", "") ?: "",
            model,
            prefs.getString(id + ".mode", "openai") ?: "openai",
            JSONObject(prefs.getString(id + ".headers", "{}") ?: "{}")
        )
    }

    private fun testApi(id: String) {
        val api = profile(id) ?: run {
            toast("Save profile first")
            return
        }
        io.execute {
            try {
                val result = callApi(
                    api,
                    JSONArray().put(JSONObject().put("role", "user").put("content", "Reply only: API connection successful")),
                    ""
                )
                runOnUiThread { toast("Connected: " + result.take(90)) }
            } catch (e: Exception) {
                runOnUiThread { toast("Connection failed: " + (e.message ?: "request failed")) }
            }
        }
    }

    private fun callApi(api: ApiProfile, messages: JSONArray, context: String): String {
        val anthropic = api.mode == "anthropic"
        val cleanBase = api.base.trimEnd('/')
        val endpoint = if (anthropic) {
            if (cleanBase.endsWith("/v1")) cleanBase + "/messages" else cleanBase + "/v1/messages"
        } else if (cleanBase.endsWith("/chat/completions")) cleanBase else cleanBase + "/chat/completions"
        val parsedUrl = URL(endpoint)
        require(parsedUrl.protocol == "https" && parsedUrl.host.isNotBlank() && parsedUrl.userInfo == null) {
            "Only HTTPS API endpoints are allowed"
        }
        val connection = parsedUrl.openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.requestMethod = "POST"
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        val headerKeys = api.headers.keys()
        while (headerKeys.hasNext()) {
            val name = headerKeys.next()
            val value = api.headers.optString(name)
            require(name.matches(Regex("[A-Za-z0-9-]{1,64}")) &&
                value.length <= 4096 && !value.contains("\r") && !value.contains("\n")) {
                "Invalid custom header"
            }
            require(!name.equals("Host", true) && !name.equals("Content-Length", true) &&
                !name.equals("Connection", true)) { "Restricted custom header: " + name }
            connection.setRequestProperty(name, value)
        }
        val payload = JSONObject()
        if (anthropic) {
            connection.setRequestProperty("x-api-key", api.key)
            connection.setRequestProperty("anthropic-version", "2023-06-01")
            payload.put("model", api.model).put("max_tokens", 2048)
            val apiMessages = JSONArray()
            for (i in 0 until messages.length()) {
                val item = messages.getJSONObject(i)
                if (item.optString("role") != "system") apiMessages.put(item)
            }
            payload.put("messages", apiMessages)
            payload.put("system", "You are an ELF analysis assistant. Explain findings and propose authorized patches. Do not claim to edit local files. " + context)
        } else {
            if (api.key.isNotBlank()) connection.setRequestProperty("Authorization", "Bearer " + api.key)
            val apiMessages = JSONArray().put(
                JSONObject().put("role", "system").put(
                    "content",
                    "You are an ELF analysis assistant. Help inspect ELF binaries and design authorized patches. You cannot directly edit local files. " + context
                )
            )
            for (i in 0 until messages.length()) apiMessages.put(messages.getJSONObject(i))
            payload.put("model", api.model).put("messages", apiMessages)
        }
        val requestBody = payload.toString().toByteArray(Charsets.UTF_8)
        require(requestBody.size <= MAX_REQUEST_BYTES) { "API request exceeds size limit" }
        try {
            connection.outputStream.use { it.write(requestBody) }
            val status = connection.responseCode
            val responseStream = if (status in 200..299) connection.inputStream
                else connection.errorStream ?: ByteArrayInputStream(ByteArray(0))
            val responseText = readLimited(responseStream, MAX_API_RESPONSE_BYTES).toString(Charsets.UTF_8)
            if (status !in 200..299) throw IllegalStateException("HTTP " + status + ": " + responseText.take(400))
            val json = JSONObject(responseText)
            return if (anthropic) {
                json.getJSONArray("content").getJSONObject(0).optString("text")
            } else {
                json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun openFile() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "*/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            },
            REQUEST_OPEN_FILE
        )
    }

    @Deprecated("Use Activity Result APIs")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == REQUEST_SAVE_PATCH) {
            val bytes = pendingPatch ?: return
            io.execute {
                try {
                    val output = contentResolver.openOutputStream(uri, "w")
                        ?: throw IllegalStateException("Cannot open output stream")
                    output.use { it.write(bytes) }
                    runOnUiThread { toast("Patched copy saved; original unchanged") }
                } catch (e: Exception) {
                    runOnUiThread { toast("Save failed: " + (e.message ?: "write failed")) }
                }
            }
        } else if (requestCode == REQUEST_OPEN_FILE) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) { }
            fileName = uri.lastPathSegment ?: "selected file"
            io.execute {
                val bytes = try {
                    contentResolver.openInputStream(uri)?.use { readLimited(it, MAX_FILE_BYTES) }
                } catch (e: Exception) {
                    runOnUiThread { toast("File read failed: " + (e.message ?: "read failed")) }
                    null
                }
                runOnUiThread {
                    fileBytes = bytes
                    if (tab == "reader") showReader() else showAgent()
                    toast(if (bytes == null) "Unable to read file" else "Loaded " + fileName + " (" + bytes.size + " bytes)")
                }
            }
        }
    }

    private fun validBaseUrl(value: String): Boolean = try {
        val parsed = URL(value.trim())
        parsed.protocol == "https" && parsed.host.isNotBlank() && parsed.userInfo == null &&
            parsed.query == null && parsed.ref == null && parsed.path.length <= 512 && value.length <= 2048
    } catch (_: Exception) { false }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= limit) { "Input exceeds configured size limit" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun elfInfo(bytes: ByteArray): String {
        if (bytes.size < 20 || bytes[0] != 0x7f.toByte() || bytes[1] != 0x45.toByte() ||
            bytes[2] != 0x4c.toByte() || bytes[3] != 0x46.toByte()) {
            return "Not ELF or truncated. Size: " + bytes.size
        }
        val littleEndian = bytes[5].toInt() == 1
        val machine = if (littleEndian) {
            (bytes[18].toInt() and 255) or ((bytes[19].toInt() and 255) shl 8)
        } else {
            ((bytes[18].toInt() and 255) shl 8) or (bytes[19].toInt() and 255)
        }
        val arch = when (machine) {
            183 -> "AArch64"
            40 -> "ARM"
            62 -> "x86_64"
            3 -> "x86"
            else -> "machine " + machine
        }
        return (if (bytes[4].toInt() == 2) "ELF64" else "ELF32") + " | " + arch +
            " | " + (if (littleEndian) "little-endian" else "big-endian") + " | " + bytes.size + " bytes"
    }

    private fun hex(value: String): ByteArray? = try {
        val cleaned = value.replace(Regex("[^0-9a-fA-F]"), "")
        if (cleaned.isEmpty() || cleaned.length % 2 != 0) null
        else ByteArray(cleaned.length / 2) { index ->
            cleaned.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    } catch (_: Exception) { null }

    private fun historyText(): String {
        val output = StringBuilder()
        for (i in 0 until history.length()) {
            val item = history.getJSONObject(i)
            output.append(if (item.optString("role") == "user") "YOU" else "AI")
                .append(": ").append(item.optString("content")).append("\n\n")
        }
        return output.toString()
    }

    private fun toast(message: String) {
        runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_OPEN_FILE = 41
        private const val REQUEST_SAVE_PATCH = 42
        private const val MAX_FILE_BYTES = 32 * 1024 * 1024
        private const val MAX_API_RESPONSE_BYTES = 1024 * 1024
        private const val MAX_REQUEST_BYTES = 512 * 1024
        private const val MAX_PROMPT_CHARS = 8000
        private const val MAX_HISTORY_MESSAGES = 40
        private const val MAX_CUSTOM_HEADERS = 20
    }
}
