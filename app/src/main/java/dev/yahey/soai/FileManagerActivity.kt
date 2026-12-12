package dev.yahey.soai

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class FileManagerActivity : AppCompatActivity() {
    private val storageRoot: File by lazy { Environment.getExternalStorageDirectory().canonicalFile }
    private var current: File = Environment.getExternalStorageDirectory().canonicalFile
    private lateinit var pathLabel: TextView
    private lateinit var listing: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = 1; setPadding(20, 20, 20, 20) }
        root.addView(TextView(this).apply { text = "SO AI — File Workspace"; textSize = 20f })
        pathLabel = TextView(this).apply { textSize = 12f }
        root.addView(pathLabel)
        val actions = LinearLayout(this).apply { orientation = 0 }
        actions.addView(Button(this).apply {
            text = "Up"
            setOnClickListener {
                if (current != storageRoot) current.parentFile?.takeIf { isInsideRoot(it) }?.let { current = it; refresh() }
            }
        })
        actions.addView(Button(this).apply { text = "New file"; setOnClickListener { createFile() } })
        actions.addView(Button(this).apply { text = "New folder"; setOnClickListener { createFolder() } })
        root.addView(actions)
        listing = LinearLayout(this).apply { orientation = 1 }
        root.addView(ScrollView(this).apply { addView(listing) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        requestStorageAccess()
    }

    private fun requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            if (!Environment.isExternalStorageManager()) {
                AlertDialog.Builder(this).setTitle("Allow shared-storage access")
                    .setMessage("Android requires a separate permission for broad shared-storage access. Protected app and system directories remain unavailable.")
                    .setNegativeButton("Not now") { _, _ -> finish() }
                    .setPositiveButton("Open settings") { _, _ ->
                        startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + packageName)))
                    }.show()
            } else refresh()
        } else if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 51)
        } else refresh()
    }

    override fun onResume() {
        super.onResume()
        if (::listing.isInitialized && hasStorageAccess()) refresh()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 51) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) refresh()
            else toast("Storage permission denied")
        }
    }

    private fun hasStorageAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun isInsideRoot(file: File): Boolean = try {
        file.canonicalFile.toPath().startsWith(storageRoot.toPath())
    } catch (_: Exception) { false }

    private fun isRestricted(file: File): Boolean {
        val relative = try {
            storageRoot.toPath().relativize(file.canonicalFile.toPath()).toString().replace('\\', '/')
        } catch (_: Exception) { return true }
        return relative == "Android" || relative == "Android/data" || relative.startsWith("Android/data/") ||
            relative == "Android/obb" || relative.startsWith("Android/obb/")
    }

    private fun refresh() {
        if (!hasStorageAccess()) return
        if (!isInsideRoot(current) || isRestricted(current)) current = storageRoot
        pathLabel.text = current.absolutePath
        listing.removeAllViews()
        val files = current.listFiles()?.asSequence()?.filter { isInsideRoot(it) && !isRestricted(it) }
            ?.take(500)?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))?.toList()
        if (files == null) {
            listing.addView(TextView(this).apply { text = "Cannot list this folder (permission denied)." })
            return
        }
        files.forEach { file ->
            val row = LinearLayout(this).apply { orientation = 0; gravity = Gravity.CENTER_VERTICAL }
            row.addView(Button(this).apply {
                text = (if (file.isDirectory) "DIR  " else "FILE  ") + file.name
                isAllCaps = false
                setOnClickListener {
                    if (file.isDirectory) { current = file.canonicalFile; refresh() }
                    else toast(file.name + " • " + file.length() + " bytes")
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Button(this).apply {
                text = "Delete"
                setOnClickListener {
                    AlertDialog.Builder(this@FileManagerActivity).setTitle("Delete " + file.name + "?")
                        .setMessage(if (file.isDirectory) "Only empty folders can be deleted." else "This action cannot be undone.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete") { _, _ ->
                            val allowed = isInsideRoot(file) && !isRestricted(file) && file.canonicalFile != storageRoot
                            val deleted = allowed && file.delete()
                            toast(if (deleted) "Deleted" else "Delete failed. Folders must be empty.")
                            refresh()
                        }.show()
                }
            })
            listing.addView(row)
        }
    }

    private fun safeChild(name: String): File? {
        if (name.isBlank() || name == "." || name == ".." || name.contains("/") || name.contains("\\")) return null
        val child = File(current, name)
        return child.takeIf { isInsideRoot(it) && !isRestricted(it) && it.parentFile?.canonicalFile == current.canonicalFile }
    }

    private fun createFile() = askName("Create file") { name ->
        val file = safeChild(name) ?: run { toast("Invalid or protected path"); return@askName }
        if (file.exists()) { toast("Already exists"); return@askName }
        try { if (!file.createNewFile()) toast("Create failed") else refresh() }
        catch (e: Exception) { toast(e.message ?: "Create failed") }
    }

    private fun createFolder() = askName("Create folder") { name ->
        val file = safeChild(name) ?: run { toast("Invalid or protected path"); return@askName }
        if (file.exists()) { toast("Already exists"); return@askName }
        if (!file.mkdir()) toast("Create failed") else refresh()
    }

    private fun askName(title: String, done: (String) -> Unit) {
        val edit = EditText(this).apply { hint = "Name" }
        AlertDialog.Builder(this).setTitle(title).setView(edit).setNegativeButton("Cancel", null)
            .setPositiveButton("Create") { _, _ -> done(edit.text.toString().trim()) }.show()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
