package dev.yahey.soai

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class FileManagerActivity : AppCompatActivity() {
    private lateinit var pathLabel: TextView
    private lateinit var listing: LinearLayout
    private val storageRoot = Environment.getExternalStorageDirectory().canonicalFile\n    private var current = storageRoot

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = 1; setPadding(20, 20, 20, 20) }
        root.addView(TextView(this).apply { text = "SO AI — File Workspace"; textSize = 20f })
        pathLabel = TextView(this).apply { textSize = 12f }
        root.addView(pathLabel)
        val actions = LinearLayout(this).apply { orientation = 0 }
        actions.addView(Button(this).apply { text = "Up"; setOnClickListener { if (current != storageRoot) { current.parentFile?.let { parent -> if (isInsideRoot(parent)) { current = parent; refresh() } } } } })
        actions.addView(Button(this).apply { text = "New file"; setOnClickListener { createFile() } })
        actions.addView(Button(this).apply { text = "New folder"; setOnClickListener { createFolder() } })
        root.addView(actions)
        listing = LinearLayout(this).apply { orientation = 1 }
        root.addView(ScrollView(this).apply { addView(listing) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            AlertDialog.Builder(this).setTitle("Allow file access")
                .setMessage("Android requires a separate system permission for broad shared-storage access. Grant it only if you want this workspace to manage shared files. App-private and protected system folders remain inaccessible.")
                .setNegativeButton("Not now") { _, _ -> finish() }
                .setPositiveButton("Open settings") { _, _ ->
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
                    startActivity(intent)
                }.show()
        } else refresh()
    }

    override fun onResume() { super.onResume(); if (Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()) refresh() }

    private fun refresh() {
        pathLabel.text = current.absolutePath
        listing.removeAllViews()
        val files = current.listFiles()?.filter { isInsideRoot(it) && !isRestricted(it) }?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
        if (files == null) { listing.addView(TextView(this).apply { text = "Cannot list this directory (permission denied or inaccessible)." }); return }
        files.forEach { f ->
            val row = LinearLayout(this).apply { orientation = 0; gravity = android.view.Gravity.CENTER_VERTICAL }
            val open = Button(this).apply {
                text = (if (f.isDirectory) "📁 " else "📄 ") + f.name
                isAllCaps = false
                setOnClickListener {
                    if (f.isDirectory && isInsideRoot(f) && !isRestricted(f)) { current = f.canonicalFile; refresh() }
                    else Toast.makeText(this@FileManagerActivity, "File: " + f.absolutePath + " (" + f.length() + " bytes)", Toast.LENGTH_LONG).show()
                }
            }
            row.addView(open, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Button(this).apply {
                text = "Delete"
                setOnClickListener {
                    AlertDialog.Builder(this@FileManagerActivity).setTitle("Delete " + f.name + "?")
                        .setMessage("This action cannot be undone.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete") { _, _ ->
                            val ok = if (f.isDirectory) f.deleteRecursively() else f.delete()
                            Toast.makeText(this@FileManagerActivity, if (ok) "Deleted" else "Delete failed", Toast.LENGTH_SHORT).show()
                            refresh()
                        }.show()
                }
            })
            listing.addView(row)
        }
    }

    private fun createFile() = askName("Create file") { name ->
        if (!safeName(name)) return@askName
        val f = File(current, name)
        if (f.exists()) { toast("Already exists"); return@askName }
        try { f.createNewFile(); refresh() } catch (e: Exception) { toast(e.message ?: "Create failed") }
    }
    private fun createFolder() = askName("Create folder") { name ->
        if (!safeName(name)) return@askName
        val f = File(current, name)
        if (f.exists()) { toast("Already exists"); return@askName }
        if (!f.mkdir()) toast("Could not create folder") else refresh()
    }
    private fun isInsideRoot(file: File): Boolean = try {
        val path = file.canonicalFile.toPath()
        val root = storageRoot.toPath()
        path.startsWith(root)
    } catch (_: Exception) { false }

    private fun isRestricted(file: File): Boolean {
        val relative = try { storageRoot.toPath().relativize(file.canonicalFile.toPath()).toString().replace('\\\\', '/') } catch (_: Exception) { return true }
        return relative == "Android/data" || relative.startsWith("Android/data/") ||
            relative == "Android/obb" || relative.startsWith("Android/obb/")
    }

    private fun safeName(s: String) = s.isNotBlank() && s != "." && s != ".." && !s.contains("/") && !s.contains("\\")
    private fun askName(title: String, done: (String) -> Unit) {
        val edit = EditText(this).apply { hint = "Name" }
        AlertDialog.Builder(this).setTitle(title).setView(edit).setNegativeButton("Cancel", null)
            .setPositiveButton("Create") { _, _ -> done(edit.text.toString().trim()) }.show()
    }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
