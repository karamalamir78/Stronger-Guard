package com.strongerguard.app

import android.app.*
import android.content.*
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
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

    override fun attachBaseContext(base: Context) {
        val lang = base.getSharedPreferences("settings", 0).getString("lang", "") ?: ""
        if (lang.isEmpty()) return super.attachBaseContext(base)
        val cfg = Configuration(base.resources.configuration).apply { setLocale(Locale(lang)) }
        super.attachBaseContext(base.createConfigurationContext(cfg))
    }

    override fun onCreate(state: Bundle?) {
        setTheme(listOf(R.style.Emerald, R.style.Sand, R.style.Indigo)[prefs.getInt("theme", 0)])
        super.onCreate(state)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        exporting = state?.getString("export")?.let { File(it) }
        show()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out); out.putString("export", exporting?.path)
    }

    override fun onStop() {
        super.onStop()
        if (!picking && !isChangingConfigurations) { master = null; show() }
    }

    private fun show() { if (master == null) lockScreen() else vaultScreen(); invalidateOptionsMenu() }

    private fun lockScreen() {
        val box = KeyStoreBox(this)
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = getString(if (box.exists) R.string.password else R.string.password_new)
        }
        val button = Button(this).apply { setText(if (box.exists) R.string.unlock else R.string.create) }
        button.setOnClickListener {
            val pw = input.text.toString().toCharArray()
            if (!box.exists && pw.size < 8) return@setOnClickListener toast(R.string.short_pw)
            work(R.string.wrong) {
                master = if (box.exists) box.unlock(pw) else box.create(pw)
                pw.fill(' ')
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(64, 64, 64, 64)
            addView(input, -1, -2); addView(button, -1, -2)
        })
    }

    private fun vaultScreen() {
        val files = dir.listFiles()?.filter { !it.name.endsWith(".tmp") }.orEmpty()
        val list = ListView(this)
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, files.map { it.name.substringAfter("__") })
        list.setOnItemClickListener { _, _, i, _ ->
            val f = files[i]
            AlertDialog.Builder(this).setTitle(f.name.substringAfter("__"))
                .setPositiveButton(R.string.export) { _, _ ->
                    exporting = f
                    pick(Intent(Intent.ACTION_CREATE_DOCUMENT).putExtra(Intent.EXTRA_TITLE, f.name.substringAfter("__")), 2)
                }
                .setNegativeButton(R.string.delete) { _, _ ->
                    AlertDialog.Builder(this).setMessage(R.string.confirm_delete)
                        .setPositiveButton(R.string.delete) { _, _ -> f.delete(); show() }.show()
                }.show()
        }
        val empty = TextView(this).apply { setText(R.string.empty); gravity = Gravity.CENTER }
        setContentView(FrameLayout(this).apply { addView(list); addView(empty) })
        list.emptyView = empty
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (master != null) {
            menu.add(0, 1, 0, R.string.add).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            menu.add(0, 3, 1, R.string.lock)
        }
        menu.add(0, 2, 2, R.string.settings)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            1 -> pick(Intent(Intent.ACTION_OPEN_DOCUMENT), 1)
            2 -> settings()
            3 -> { master = null; show() }
        }
        return true
    }

    private fun settings() {
        val names = arrayOf(getString(R.string.algorithm), getString(R.string.theme), getString(R.string.language))
        AlertDialog.Builder(this).setTitle(R.string.settings).setItems(names) { _, i ->
            when (i) {
                0 -> choose("algo", arrayOf("AES-256", "Threefish-512", "Paranoia")) {}
                1 -> choose("theme", arrayOf("Emerald", "Sand", "Indigo")) { recreate() }
                else -> {
                    val codes = arrayOf("", "ar", "en")
                    AlertDialog.Builder(this).setItems(arrayOf("System", "العربية", "English")) { _, n ->
                        prefs.edit().putString("lang", codes[n]).apply(); recreate()
                    }.show()
                }
            }
        }.show()
    }

    private fun choose(key: String, items: Array<String>, after: () -> Unit) {
        AlertDialog.Builder(this).setSingleChoiceItems(items, prefs.getInt(key, 0)) { d, i ->
            prefs.edit().putInt(key, i).apply(); d.dismiss(); after()
        }.show()
    }

    private fun pick(intent: Intent, code: Int) {
        picking = true
        startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), code)
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        picking = false
        val uri = data?.data ?: return
        val key = master?.copyOf() ?: return show()
        if (result != RESULT_OK) return
        if (code == 1) work(R.string.failed) { import(uri, key) }
        else exporting?.let { f -> work(R.string.failed) {
            contentResolver.openOutputStream(uri)!!.use { Crypto.decrypt(key, f, it) }
        } }
    }

    private fun import(uri: Uri, key: ByteArray) {
        val name = contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
        } ?: "file"
        val target = File(dir, "${UUID.randomUUID()}__${name.takeLast(80)}")
        val tmp = File(dir, target.name.take(36) + ".tmp")
        try {
            contentResolver.openInputStream(uri)!!.use { input ->
                tmp.outputStream().use { Crypto.encrypt(prefs.getInt("algo", 0), key, input, it) }
            }
            check(tmp.renameTo(target))
        } finally { tmp.delete() }
    }

    private fun work(error: Int, job: () -> Unit) {
        if (busy) return
        busy = true
        toast(R.string.working)
        Thread {
            val ok = runCatching(job).isSuccess
            runOnUiThread { busy = false; if (!ok) toast(error); show() }
        }.start()
    }

    private fun toast(id: Int) = Toast.makeText(this, id, Toast.LENGTH_SHORT).show()
}
