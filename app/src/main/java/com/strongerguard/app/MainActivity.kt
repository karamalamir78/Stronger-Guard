package com.strongerguard.app

import android.app.*
import android.content.*
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.*
import android.provider.OpenableColumns
import android.text.InputType
import android.view.*
import android.widget.*
import java.io.File
import java.util.*

class MainActivity : Activity() {
    companion object { private var master: ByteArray? = null }
    private val prefs by lazy { getSharedPreferences("settings", 0) }
    private val dir by lazy { File(filesDir, "vault").apply { mkdirs() } }
    private var picking = false
    private var busy = false
    private var exporting: File? = null
    private var category = "images"
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(state: Bundle?) {
        setTheme(listOf(R.style.Emerald, R.style.Sand, R.style.Indigo)[prefs.getInt("theme", 0)])
        super.onCreate(state)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        showSplash()
    }

    private fun showSplash() {
        val logo = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val title = TextView(this).apply {
            text = getString(R.string.app_name); textSize = 30f; gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt()); setTypeface(null, android.graphics.Typeface.BOLD)
        }
        val body = TextView(this).apply {
            text = getString(R.string.splash_rights) + "\n" + getString(R.string.contact_email) +
                "\n\n" + getString(R.string.splash_love) + "\n\n" +
                getString(R.string.donate_line1) + "\n" + getString(R.string.donate_line2)
            gravity = Gravity.CENTER; textSize = 14f; setTextColor(0xFFE7EEFF.toInt())
        }
        val donate = Button(this).apply { setText(R.string.buy_coffee); setOnClickListener { openCoffee() } }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(28, 32, 28, 32); setBackgroundColor(0xFF173783.toInt())
            addView(logo, LinearLayout.LayoutParams(150, 150))
            addView(title, LinearLayout.LayoutParams(-1, -2))
            addView(body, LinearLayout.LayoutParams(-1, -2))
            addView(donate, LinearLayout.LayoutParams(-1, -2))
        })
        handler.postDelayed({ if (!isFinishing) show() }, 7000)
    }

    private fun show() { if (master == null) lockScreen() else vaultScreen(); invalidateOptionsMenu() }

    private fun lockScreen() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = getString(if (KeyStoreBox(this@MainActivity).exists) R.string.password else R.string.password_new)
        }
        val logo = ImageView(this).apply { setImageResource(R.mipmap.ic_launcher); scaleType = ImageView.ScaleType.FIT_CENTER }
        val name = TextView(this).apply {
            text = getString(R.string.app_name); textSize = 27f; gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt()); setTypeface(null, android.graphics.Typeface.BOLD)
        }
        val button = Button(this).apply { setText(if (KeyStoreBox(this@MainActivity).exists) R.string.unlock else R.string.create) }
        button.setOnClickListener {
            val pw = input.text.toString().toCharArray()
            val box = KeyStoreBox(this)
            if (!box.exists && pw.size < 8) return@setOnClickListener toast(R.string.short_pw)
            work(R.string.wrong) {
                try { master = if (box.exists) box.unlock(pw) else box.create(pw) }
                finally { pw.fill(' ') }
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(36, 40, 36, 40)
            setBackgroundColor(0xFF173783.toInt())
            addView(logo, LinearLayout.LayoutParams(132, 132))
            addView(name, LinearLayout.LayoutParams(-1, -2))
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.vault_subtitle); gravity = Gravity.CENTER
                textSize = 16f; setTextColor(0xFFFFFFFF.toInt())
            }, LinearLayout.LayoutParams(-1, -2))
            addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 30 })
            addView(button, LinearLayout.LayoutParams(-1, -2))
        })
    }

    private fun vaultScreen() {
        val all = dir.listFiles()?.filter { !it.name.endsWith(".tmp") }?.sortedByDescending { it.lastModified() }.orEmpty()
        val files = all.filter { categoryOf(it.name.substringAfter("__", it.name)) == category }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFFF7F8FC.toInt()) }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(14, 10, 14, 10); setBackgroundColor(0xFF173783.toInt())
        }
        header.addView(TextView(this).apply {
            text = getString(R.string.app_name); textSize = 21f; setTextColor(-1); setTypeface(null, 1)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(Button(this).apply { text = "⚙"; contentDescription = getString(R.string.settings); setOnClickListener { settings() } })
        root.addView(header)
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        listOf("images" to R.string.photos, "videos" to R.string.videos, "files" to R.string.files).forEach { (key, label) ->
            tabs.addView(Button(this).apply {
                text = getString(label); isAllCaps = false
                setOnClickListener { category = key; vaultScreen() }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(tabs)
        val list = ListView(this)
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, files.map {
            "🔒  " + it.name.substringAfter("__", it.name)
        })
        list.setOnItemClickListener { _, _, i, _ -> fileActions(files[i]) }
        val empty = TextView(this).apply {
            text = getString(R.string.empty); gravity = Gravity.CENTER; textSize = 17f
        }
        val frame = FrameLayout(this)
        frame.addView(list); frame.addView(empty); list.emptyView = empty
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(Button(this).apply {
            setText(R.string.add); setOnClickListener { chooseImportType() }
        })
        root.addView(Button(this).apply {
            setText(R.string.buy_coffee); setOnClickListener { openCoffee() }
        })
        setContentView(root)
    }

    private fun categoryOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext in setOf("jpg","jpeg","png","gif","webp","bmp","heic","heif")) return "images"
        if (ext in setOf("mp4","m4v","3gp","mkv","webm","mov","avi")) return "videos"
        return "files"
    }

    private fun chooseImportType() {
        AlertDialog.Builder(this).setTitle(R.string.add).setItems(
            arrayOf(getString(R.string.photos), getString(R.string.videos), getString(R.string.files))
        ) { _, which ->
            val type = when (which) { 0 -> "image/*"; 1 -> "video/*"; else -> "*/*" }
            pick(Intent(Intent.ACTION_OPEN_DOCUMENT).setType(type), 1)
        }.show()
    }

    private fun fileActions(file: File) {
        val title = file.name.substringAfter("__", file.name)
        val options = if (categoryOf(title) == "images" || categoryOf(title) == "videos")
            arrayOf(getString(R.string.preview), getString(R.string.export), getString(R.string.delete))
        else arrayOf(getString(R.string.preview), getString(R.string.export), getString(R.string.delete))
        AlertDialog.Builder(this).setTitle(title).setItems(options) { _, which ->
            when (which) {
                0 -> preview(file, title)
                1 -> export(file, title)
                2 -> AlertDialog.Builder(this).setMessage(R.string.confirm_delete)
                    .setPositiveButton(R.string.delete) { _, _ -> file.delete(); vaultScreen() }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
        }.show()
    }

    private fun preview(file: File, name: String) {
        val key = master?.copyOf() ?: return
        val temp = File(cacheDir, "preview_" + UUID.randomUUID().toString())
        work(R.string.failed) {
            try {
                temp.outputStream().use { Crypto.decrypt(key, file, it) }
                runOnUiThread {
                    if (categoryOf(name) == "images") {
                        val bitmap = BitmapFactory.decodeFile(temp.absolutePath)
                        if (bitmap == null) { temp.delete(); toast(R.string.preview_failed); return@runOnUiThread }
                        val view = ImageView(this).apply { setImageBitmap(bitmap); adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER }
                        AlertDialog.Builder(this).setTitle(name).setView(view).setPositiveButton(android.R.string.ok) { _, _ -> temp.delete(); bitmap.recycle() }
                            .setOnCancelListener { temp.delete(); bitmap.recycle() }.show()
                    } else if (categoryOf(name) == "videos") {
                        val video = VideoView(this).apply { setVideoPath(temp.absolutePath); setMediaController(MediaController(this@MainActivity).also { it.setAnchorView(this) }) }
                        AlertDialog.Builder(this).setTitle(name).setView(video).setPositiveButton(android.R.string.ok) { _, _ -> video.stopPlayback(); temp.delete() }
                            .setOnCancelListener { video.stopPlayback(); temp.delete() }.show().also { video.start() }
                    } else {
                        val message = TextView(this).apply {
                            text = getString(R.string.file_preview_info) + "\n" + name + "\n" + android.text.format.Formatter.formatFileSize(this@MainActivity, temp.length())
                            setPadding(24,24,24,24)
                        }
                        AlertDialog.Builder(this).setTitle(R.string.preview).setView(message)
                            .setPositiveButton(R.string.export) { _, _ -> export(file, name) }.setNegativeButton(android.R.string.cancel, null)
                            .setOnDismissListener { temp.delete() }.show()
                    }
                }
            } finally { key.fill(0) }
        }
    }

    private fun export(file: File, name: String) {
        exporting = file
        pick(Intent(Intent.ACTION_CREATE_DOCUMENT).putExtra(Intent.EXTRA_TITLE, name), 2)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (master != null) menu.add(0, 3, 0, R.string.lock)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == 3) { master?.fill(0); master = null; show(); return true }
        return super.onOptionsItemSelected(item)
    }

    private fun settings() {
        val labels = arrayOf(R.string.contact_us, R.string.rate_app, R.string.share_app, R.string.buy_coffee, R.string.about, R.string.algorithm, R.string.theme, R.string.language)
        AlertDialog.Builder(this).setTitle(R.string.settings).setItems(labels.map { getString(it) }.toTypedArray()) { _, i ->
            when (i) {
                0 -> startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + getString(R.string.contact_email))))
                1 -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))) }
                2 -> {
                    val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, getString(R.string.app_name) + " https://play.google.com/store/apps/details?id=$packageName")
                    startActivity(Intent.createChooser(intent, getString(R.string.share_app)))
                }
                3 -> openCoffee()
                4 -> AlertDialog.Builder(this).setTitle(R.string.about).setMessage(
                    getString(R.string.app_name) + "\n" + getString(R.string.version) + " " + packageManager.getPackageInfo(packageName, 0).versionName +
                    "\n" + getString(R.string.splash_rights) + "\n" + getString(R.string.contact_email)
                ).setPositiveButton(android.R.string.ok, null).show()
                5 -> choose("algo", arrayOf("AES-256", "Threefish-512", "Paranoia")) {}
                6 -> choose("theme", arrayOf("Emerald", "Sand", "Indigo")) { recreate() }
                else -> AlertDialog.Builder(this).setItems(arrayOf("System", "العربية", "English")) { _, n ->
                    prefs.edit().putString("lang", arrayOf("", "ar", "en")[n]).apply(); recreate()
                }.show()
            }
        }.show()
    }

    private fun openCoffee() {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.buymeacoffee.com/")))
    }

    private fun pick(intent: Intent, code: Int) {
        picking = true
        startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), code)
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        picking = false
        if (result != RESULT_OK) return
        val uri = data?.data ?: return
        val key = master?.copyOf() ?: return show()
        if (code == 1) work(R.string.failed) { try { import(uri, key) } finally { key.fill(0) } }
        else if (code == 2) exporting?.let { f -> work(R.string.failed) {
            try { contentResolver.openOutputStream(uri)?.use { Crypto.decrypt(key, f, it) } ?: error("Cannot open destination") }
            finally { key.fill(0) }
        } }
    }

    private fun import(uri: Uri, key: ByteArray) {
        val name = contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
        } ?: "file"
        val target = File(dir, "${UUID.randomUUID()}__${name.takeLast(80)}")
        val tmp = File(dir, target.name.take(36) + ".tmp")
        try {
            contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { Crypto.encrypt(prefs.getInt("algo", 0), key, input, it) }
            } ?: error("Cannot read source")
            check(tmp.renameTo(target))
        } finally { tmp.delete() }
    }

    private fun work(error: Int, job: () -> Unit) {
        if (busy) return
        busy = true
        toast(R.string.working)
        Thread {
            val ok = runCatching(job).isSuccess
            runOnUiThread { busy = false; if (!ok) toast(error); if (master != null) vaultScreen() }
        }.start()
    }

    override fun onStop() {
        super.onStop()
        if (!picking && !isChangingConfigurations) { master?.fill(0); master = null }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun choose(key: String, choices: Array<String>, after: () -> Unit) {
        val current = prefs.getInt(key, 0).coerceIn(0, choices.lastIndex)
        AlertDialog.Builder(this).setTitle(if (key == "algo") R.string.algorithm else R.string.theme)
            .setSingleChoiceItems(choices, current) { dialog, which ->
                prefs.edit().putInt(key, which).apply()
                dialog.dismiss()
                after()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun toast(id: Int) = Toast.makeText(this, id, Toast.LENGTH_SHORT).show()
}
