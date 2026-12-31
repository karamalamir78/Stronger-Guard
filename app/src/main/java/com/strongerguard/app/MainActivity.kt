package com.strongerguard.app

import android.app.*
import android.content.*
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.*
import android.provider.OpenableColumns
import android.provider.MediaStore
import android.text.InputType
import android.view.*
import android.widget.*
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import javax.crypto.Cipher
import java.io.File
import java.util.*
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.util.concurrent.Executor

class MainActivity : FragmentActivity() {
    companion object { private var master: ByteArray? = null }
    private val prefs by lazy { getSharedPreferences("settings", 0) }
    private val dir by lazy { File(filesDir, "vault").apply { mkdirs() } }
    private val trash by lazy { File(dir, ".trash").apply { mkdirs() } }
    private val handler = Handler(Looper.getMainLooper())
    private val executor: Executor by lazy { ContextCompat.getMainExecutor(this) }
    private var picking = false
    private var busy = false
    private var pendingMove = false
    private var pendingExport: List<File> = emptyList()
    private var category = "images"
    private var selecting = false
    private val selected = linkedSetOf<File>()
    private var inTrash = false
    private var currentScreen = "splash"
    private var settingsReturnScreen = "home"
    private val autoLockRunnable = Runnable { master?.fill(0); master = null; if (!isFinishing) lockScreen() }

    override fun onCreate(state: Bundle?) {
        setTheme(listOf(R.style.Emerald, R.style.Sand, R.style.Indigo)[prefs.getInt("theme", 0).coerceIn(0,2)])
        super.onCreate(state)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        showSplash()
    }
    override fun onStart() { super.onStart(); handler.removeCallbacks(autoLockRunnable) }
    override fun onStop() {
        super.onStop()
        if (!picking && !isChangingConfigurations && master != null) {
            val delay = prefs.getInt("auto_lock_delay", 30)
            if (delay <= 0) autoLockRunnable.run() else handler.postDelayed(autoLockRunnable, delay * 1000L)
        }
    }

    private fun showSplash() {
        currentScreen = "splash"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(28, 28, 28, 28)
            setBackgroundColor(0xFF173783.toInt())
        }
        root.addView(ImageView(this).apply { setImageResource(R.mipmap.ic_launcher); scaleType = ImageView.ScaleType.FIT_CENTER },
            LinearLayout.LayoutParams(170,170))
        root.addView(label(getString(R.string.app_name), 30f, true, -1))
        root.addView(label(getString(R.string.splash_rights)+"\n"+getString(R.string.contact_email)+"\n\n"+
            getString(R.string.splash_love)+"\n\n"+getString(R.string.donate_line1)+"\n"+getString(R.string.donate_line2),15f,false,-1))
        root.addView(primary(R.string.buy_coffee) { openCoffee() })
        setContentView(root)
        handler.postDelayed({ if (!isFinishing) show() }, 7000)
    }

    private fun show() {
        if (master == null) lockScreen() else addScreen()
        invalidateOptionsMenu()
    }

    private fun label(text: String, size: Float, bold: Boolean, color: Int): TextView =
        TextView(this).apply {
            this.text=text; textSize=size; gravity=Gravity.CENTER; setTextColor(color)
            if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(12,12,12,12)
        }

    private fun primary(id: Int, action: () -> Unit) = Button(this).apply {
        setText(id); isAllCaps=false; setOnClickListener { action() }
    }

    private fun secondary(text: String, action: () -> Unit) = TextView(this).apply {
        this.text=text; textSize=14f; setPadding(12,10,12,10); setTextColor(0xFF526078.toInt())
        setOnClickListener { action() }
    }

    private fun header(title: String): LinearLayout = LinearLayout(this).apply {
        gravity=Gravity.CENTER_VERTICAL; setPadding(12,8,12,8); setBackgroundColor(0xFF173783.toInt())
        addView(TextView(this@MainActivity).apply {
            text=title; textSize=20f; setTextColor(-1); setTypeface(null,1)
        },LinearLayout.LayoutParams(0,-2,1f))
        addView(ImageView(this@MainActivity).apply {
            setImageResource(R.mipmap.ic_launcher); scaleType=ImageView.ScaleType.FIT_CENTER
        },LinearLayout.LayoutParams(46,46))
    }

    private fun addScreen() {
        currentScreen = "home"
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER; setPadding(24,20,24,24) }
        val top=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
        top.addView(secondary("←  "+getString(R.string.back)) {
            master?.fill(0); master=null; lockScreen()
        })
        top.addView(secondary("⚙  "+getString(R.string.settings)) { settingsScreen() })
        root.addView(top)
        root.addView(Space(this),LinearLayout.LayoutParams(1,0,1f))
        root.addView(ImageView(this).apply { setImageResource(R.mipmap.ic_launcher); scaleType=ImageView.ScaleType.FIT_CENTER },
            LinearLayout.LayoutParams(150,150))
        root.addView(primary(R.string.add_photos_videos) { chooseMedia() },LinearLayout.LayoutParams(-1,-2))
        root.addView(primary(R.string.add_files_folders) { chooseFilesOrFolder() },LinearLayout.LayoutParams(-1,-2))
        root.addView(primary(R.string.open_vault) { vaultScreen() },LinearLayout.LayoutParams(-1,-2))
        root.addView(primary(R.string.buy_coffee) { openCoffee() },LinearLayout.LayoutParams(-1,-2))
        root.addView(Space(this),LinearLayout.LayoutParams(1,0,1f))
        setContentView(root)
    }

    private fun lockScreen() {
        currentScreen = "lock"
        val box=KeyStoreBox(this)
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER; setPadding(28,24,28,24)
            setBackgroundColor(0xFF173783.toInt())
        }
        root.addView(ImageView(this).apply { setImageResource(R.mipmap.ic_launcher); scaleType=ImageView.ScaleType.FIT_CENTER },
            LinearLayout.LayoutParams(174,174))
        root.addView(label(getString(R.string.app_name),29f,true,-1))
        root.addView(label(getString(R.string.vault_subtitle),16f,false,-1))
        val password=EditText(this).apply {
            hint=getString(R.string.password); inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val repeatPassword=EditText(this).apply {
            hint=getString(R.string.repeat_password); inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val pin=EditText(this).apply {
            hint=getString(R.string.pin); inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        if (!box.exists) {
            root.addView(label(getString(R.string.create_vault_first),14f,false,-1))
            root.addView(password,LinearLayout.LayoutParams(-1,-2))
            root.addView(repeatPassword,LinearLayout.LayoutParams(-1,-2))
            root.addView(primary(R.string.create) {
                val first=password.text.toString()
                val second=repeatPassword.text.toString()
                if(first.length<8){toast(R.string.short_pw);return@primary}
                if(first!=second){toast(R.string.password_mismatch);return@primary}
                val p=first.toCharArray()
                work(R.string.wrong, after = { showCredentialEnrollmentChoices() }) {
                    try { master=box.create(p) } finally { p.fill(' ') }
                }
            })
        } else {
            if (prefs.getBoolean("password_enabled",true)) {
                root.addView(password,LinearLayout.LayoutParams(-1,-2))
                root.addView(primary(R.string.unlock_password) {
                    val p=password.text.toString().toCharArray()
                    work(R.string.wrong){ try { master=box.unlock(p) } finally { p.fill(' ') } }
                })
            }
            if (box.hasPin && prefs.getBoolean("pin_enabled",true)) {
                root.addView(pin,LinearLayout.LayoutParams(-1,-2))
                root.addView(primary(R.string.unlock_pin) {
                    val p=pin.text.toString().toCharArray()
                    work(R.string.wrong){ try { master=box.unlockPin(p) } finally { p.fill(' ') } }
                })
            }
            if(box.hasBiometric && prefs.getBoolean("bio_enabled",true))
                root.addView(primary(R.string.unlock_biometric) { authenticateBiometric(false) })
        }
        setContentView(root)
    }

    private fun chooseMedia() {
        AlertDialog.Builder(this).setTitle(R.string.add_photos_videos).setItems(
            arrayOf(getString(R.string.choose_photos),getString(R.string.choose_videos))
        ){_,which->
            val i=Intent(Intent.ACTION_OPEN_DOCUMENT).setType(if(which==0)"image/*" else "video/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true).addCategory(Intent.CATEGORY_OPENABLE)
            pick(i,1)
        }.show()
    }

    private fun chooseFilesOrFolder() {
        AlertDialog.Builder(this).setTitle(R.string.add_files_folders).setItems(
            arrayOf(getString(R.string.choose_files),getString(R.string.choose_folder))
        ){_,which->
            if(which==0) pick(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true).addCategory(Intent.CATEGORY_OPENABLE),1)
            else pick(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),3)
        }.show()
    }

    private fun vaultScreen() { inTrash=false; renderVault() }
    private fun renderVault() {
        currentScreen = "vault"
        val source=if(inTrash) trash else dir
        val all=source.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") }?.sortedByDescending { it.lastModified() }.orEmpty()
        val files=if(inTrash) all else all.filter { categoryOf(displayName(it))==category }
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setBackgroundColor(0xFFF7F8FC.toInt()) }
        val top=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL; setPadding(12,8,12,8); setBackgroundColor(0xFF173783.toInt()) }
        top.addView(secondary("←  "+getString(R.string.back)) { navigateBack() })
        top.addView(secondary("⚙  "+getString(R.string.settings)) { settingsScreen() })
        top.addView(TextView(this).apply { text=getString(if(inTrash)R.string.trash else R.string.vault); textSize=20f; setTextColor(-1) },
            LinearLayout.LayoutParams(0,-2,1f))
        root.addView(top)
        if(inTrash) root.addView(primary(R.string.back_to_vault){vaultScreen()})
        else {
            val tabs=LinearLayout(this).apply { gravity=Gravity.CENTER }
            listOf("images" to R.string.photos,"videos" to R.string.videos,"files" to R.string.files).forEach{(key,id)->
                tabs.addView(Button(this@MainActivity).apply{text=getString(id);isAllCaps=false;setOnClickListener{category=key;selected.clear();selecting=false;renderVault()}},
                    LinearLayout.LayoutParams(0,-2,1f))
            }
            root.addView(tabs)
        }
        val actions=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
        if(!inTrash) {
            actions.addView(secondary(if(selecting)getString(R.string.cancel_selection) else getString(R.string.select)) {
                selecting=!selecting;selected.clear();renderVault()
            })
            if(selecting) {
                actions.addView(secondary(getString(R.string.select_all)){selected.clear();selected.addAll(files);renderVault()})
                actions.addView(secondary(getString(R.string.delete)){confirmDelete(selected.toList())})
                actions.addView(secondary(getString(R.string.move_to_gallery)){pendingMove=true;pendingExport=selected.toList();confirmMove()})
            }
        }
        root.addView(actions)
        val scroll=ScrollView(this)
        val list=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        files.forEach { file ->
            val row=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL; setPadding(8,6,8,6) }
            if(selecting) row.addView(CheckBox(this).apply {
                isChecked=selected.contains(file);setOnCheckedChangeListener{_,checked->if(checked)selected.add(file) else selected.remove(file)}
            })
            val thumb=ImageView(this).apply { scaleType=ImageView.ScaleType.CENTER_CROP }
            row.addView(thumb,LinearLayout.LayoutParams(72,72))
            val name=TextView(this).apply { text=displayName(file);textSize=15f;setPadding(12,8,8,8) }
            row.addView(name,LinearLayout.LayoutParams(0,-2,1f))
            row.setOnClickListener {
                if(selecting){if(selected.contains(file))selected.remove(file) else selected.add(file);renderVault()}
                else fileActions(file)
            }
            row.setOnLongClickListener { if(!inTrash){selecting=true;selected.add(file);renderVault();true}else false }
            list.addView(row)
            loadThumbnail(file,thumb)
            list.addView(View(this).apply { setBackgroundColor(0xFFE0E3EA.toInt()) },LinearLayout.LayoutParams(-1,1))
        }
        if(files.isEmpty()) list.addView(label(getString(R.string.empty),16f,false,0xFF333333.toInt()))
        scroll.addView(list);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        if(!inTrash) root.addView(primary(R.string.add_more){addScreen()})
        setContentView(root)
    }

    private fun displayName(file:File)=file.name.substringAfter("__",file.name)
    private fun categoryOf(name:String):String {
        val ext=name.substringAfterLast('.',"").lowercase(Locale.ROOT)
        if(ext in setOf("jpg","jpeg","png","gif","webp","bmp","heic","heif"))return "images"
        if(ext in setOf("mp4","m4v","3gp","mkv","webm","mov","avi"))return "videos"
        return "files"
    }

    private fun loadThumbnail(file:File,view:ImageView) {
        val name=displayName(file)
        if(categoryOf(name)=="files"){view.setImageResource(android.R.drawable.ic_menu_save);return}
        Thread {
            val temp=File(cacheDir,"thumb_"+UUID.randomUUID())
            try {
                val key=master?.copyOf()?:return@Thread
                try { temp.outputStream().use{Crypto.decrypt(key,file,it)} } finally { key.fill(0) }
                val bitmap=if(categoryOf(name)=="images") BitmapFactory.decodeFile(temp.absolutePath)?.let{raw->ThumbnailUtils.extractThumbnail(raw,180,180).also{raw.recycle()}}
                    else ThumbnailUtils.createVideoThumbnail(temp.absolutePath,MediaStore.Video.Thumbnails.MINI_KIND)
                runOnUiThread { if(bitmap!=null){view.setImageBitmap(bitmap)} else view.setImageResource(android.R.drawable.ic_menu_gallery) }
            } catch (_:Exception) { runOnUiThread{view.setImageResource(android.R.drawable.ic_menu_gallery)} }
            finally { temp.delete() }
        }.start()
    }

    private fun fileActions(file:File) {
        val name=displayName(file)
        val options=if(inTrash) arrayOf(getString(R.string.restore),getString(R.string.delete_permanently))
            else arrayOf(getString(R.string.preview),getString(R.string.delete),getString(R.string.move_to_gallery))
        AlertDialog.Builder(this).setTitle(name).setItems(options){_,which->
            if(inTrash) when(which){0->restore(file);1->confirmPermanent(listOf(file))}
            else when(which){0->preview(file,name);1->confirmDelete(listOf(file));2->{pendingExport=listOf(file);confirmMove()}}
        }.show()
    }

    private fun preview(file:File,name:String) {
        val key=master?.copyOf()?:return
        val temp=File(cacheDir,"preview_"+UUID.randomUUID())
        work(R.string.failed) {
            try {
                temp.outputStream().use{Crypto.decrypt(key,file,it)}
                runOnUiThread {
                    when(categoryOf(name)){
                        "images"->{
                            val bitmap=BitmapFactory.decodeFile(temp.absolutePath)
                            if(bitmap==null){temp.delete();toast(R.string.preview_failed);return@runOnUiThread}
                            val img=ImageView(this).apply{setImageBitmap(bitmap);adjustViewBounds=true;scaleType=ImageView.ScaleType.FIT_CENTER}
                            AlertDialog.Builder(this).setTitle(name).setView(img).setPositiveButton(android.R.string.ok){_,_->temp.delete();bitmap.recycle()}
                                .setOnCancelListener{temp.delete();bitmap.recycle()}.show()
                        }
                        "videos"->{
                            val video=VideoView(this).apply{setVideoPath(temp.absolutePath);setMediaController(MediaController(this@MainActivity).also{it.setAnchorView(this)})}
                            AlertDialog.Builder(this).setTitle(name).setView(video).setPositiveButton(android.R.string.ok){_,_->video.stopPlayback();temp.delete()}
                                .setOnCancelListener{video.stopPlayback();temp.delete()}.show().also{video.start()}
                        }
                        else->AlertDialog.Builder(this).setTitle(name).setMessage(getString(R.string.file_preview_info)+"\n"+
                            android.text.format.Formatter.formatFileSize(this,temp.length())).setPositiveButton(R.string.export){_,_->exportSingle(file,name)}
                            .setNegativeButton(android.R.string.cancel,null).setOnDismissListener{temp.delete()}.show()
                    }
                }
            } finally {key.fill(0)}
        }
    }

    private fun exportSingle(file:File,name:String){pendingExport=listOf(file);pick(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("*/*").putExtra(Intent.EXTRA_TITLE,name),2)}

    private fun confirmDelete(files:List<File>) {
        AlertDialog.Builder(this).setTitle(R.string.delete).setMessage(R.string.choose_delete_type)
            .setPositiveButton(R.string.move_to_trash){_,_->moveToTrash(files)}
            .setNegativeButton(R.string.delete_permanently){_,_->confirmPermanent(files)}
            .setNeutralButton(android.R.string.cancel,null).show()
    }
    private fun confirmPermanent(files:List<File>) {
        AlertDialog.Builder(this).setTitle(R.string.delete_permanently).setMessage(R.string.confirm_permanent)
            .setPositiveButton(R.string.delete){_,_->files.forEach{it.delete()};selected.clear();renderVault()}
            .setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun moveToTrash(files:List<File>) {
        files.forEach { f-> val target=File(trash,f.name); if(!f.renameTo(target)) toast(R.string.failed) }
        selected.clear();selecting=false;renderVault()
    }
    private fun restore(file:File) {
        val target=File(dir,file.name)
        if(!file.renameTo(target))toast(R.string.failed)
        renderVault()
    }
    private fun confirmMove() {
        if(pendingExport.isEmpty())return
        AlertDialog.Builder(this).setTitle(R.string.move_to_gallery).setMessage(R.string.confirm_move)
            .setPositiveButton(R.string.continue_label){_,_->pick(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),4)}
            .setNegativeButton(android.R.string.cancel,null).show()
    }

    private fun settingsScreen() {
        settingsReturnScreen = currentScreen
        currentScreen = "settings"
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        val top=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL; setPadding(12,8,12,8); setBackgroundColor(0xFF173783.toInt()) }
        top.addView(TextView(this).apply { text=getString(R.string.settings); textSize=20f; setTextColor(-1) },LinearLayout.LayoutParams(0,-2,1f))
        top.addView(secondary(getString(R.string.back)) { navigateBack() })
        root.addView(top)
        val scroll=ScrollView(this);val body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(20,16,20,16)}
        body.addView(primary(R.string.buy_coffee){openCoffee()})
        body.addView(primary(R.string.export_vault){exportOptions()})
        body.addView(primary(R.string.import_vault){pick(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),6)})
        body.addView(label(getString(R.string.security_settings),18f,true,0xFF173783.toInt()))
        body.addView(primary(R.string.configure_credentials){credentialSettings()})
        body.addView(primary(R.string.auto_lock){chooseAutoLockDelay()})
        body.addView(label(getString(R.string.appearance),18f,true,0xFF173783.toInt()))
        body.addView(primary(R.string.theme){choose("theme",arrayOf("Emerald","Sand","Indigo")){recreate()}})
        body.addView(label(getString(R.string.encryption),18f,true,0xFF173783.toInt()))
        body.addView(primary(R.string.algorithm){choose("algo",arrayOf("AES-256","Threefish-512","Paranoia")){}})
        body.addView(primary(R.string.trash){inTrash=true;renderVault()})
        body.addView(label(getString(R.string.other),18f,true,0xFF173783.toInt()))
        body.addView(primary(R.string.contact_us){startActivity(Intent(Intent.ACTION_SENDTO,Uri.parse("mailto:"+getString(R.string.contact_email))))})
        body.addView(primary(R.string.share_app){
            val i=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,getString(R.string.app_name)+" https://play.google.com/store/apps/details?id=$packageName")
            startActivity(Intent.createChooser(i,getString(R.string.share_app)))
        })
        body.addView(primary(R.string.about){
            AlertDialog.Builder(this).setTitle(R.string.about).setMessage(getString(R.string.app_name)+"\n"+getString(R.string.version)+" "+
                packageManager.getPackageInfo(packageName,0).versionName+"\n"+getString(R.string.splash_rights)+"\n"+getString(R.string.contact_email))
                .setPositiveButton(android.R.string.ok,null).show()
        })
        body.addView(primary(R.string.back){navigateBack()})
        scroll.addView(body);root.addView(scroll);setContentView(root)
    }

    private fun chooseAutoLockDelay() {
        val values = intArrayOf(0, 15, 30, 60, 300)
        val labels = arrayOf(getString(R.string.lock_immediately), getString(R.string.delay_15_seconds),
            getString(R.string.delay_30_seconds), getString(R.string.delay_1_minute), getString(R.string.delay_5_minutes))
        val selectedIndex = values.indexOf(prefs.getInt("auto_lock_delay", 30)).coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle(R.string.auto_lock)
            .setSingleChoiceItems(labels, selectedIndex) { dialog, which ->
                prefs.edit().putInt("auto_lock_delay", values[which]).apply()
                dialog.dismiss()
                toast(R.string.auto_lock_saved)
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun credentialSettings() {
        val box=KeyStoreBox(this)
        val choices=arrayOf(getString(R.string.enable_password),getString(R.string.enable_pin),getString(R.string.enable_biometric))
        AlertDialog.Builder(this).setTitle(R.string.configure_credentials).setItems(choices){_,which->
            when(which){
                0->setPassword()
                1->setPin()
                2->if(box.hasBiometric){box.removeBiometric();prefs.edit().putBoolean("bio_enabled",false).apply();toast(R.string.biometric_disabled)}
                    else authenticateBiometric(true)
            }
        }.show()
    }

    private fun setPassword() {
        val a=EditText(this).apply{hint= getString(R.string.password);inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD}
        val b=EditText(this).apply{hint=getString(R.string.repeat_password);inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD}
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;addView(a);addView(b)}
        AlertDialog.Builder(this).setTitle(R.string.enable_password).setView(box).setPositiveButton(R.string.save){_,_->
            if(a.text.toString().length<8){toast(R.string.short_pw);return@setPositiveButton}
            if(a.text.toString()!=b.text.toString()){toast(R.string.password_mismatch);return@setPositiveButton}
            val key=master?.copyOf()?:return@setPositiveButton
            val credential=a.text.toString().toCharArray()
            work(R.string.failed,R.string.password_enabled_success){try{KeyStoreBox(this).setPassword(credential,key);prefs.edit().putBoolean("password_enabled",true).apply()}finally{key.fill(0);credential.fill(' ')}}
        }.setNegativeButton(android.R.string.cancel,null).show()
    }

    private fun setPin() {
        val a=EditText(this).apply{hint=getString(R.string.pin);inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD}
        val b=EditText(this).apply{hint=getString(R.string.repeat_pin);inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD}
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;addView(a);addView(b)}
        AlertDialog.Builder(this).setTitle(R.string.enable_pin).setView(box).setPositiveButton(R.string.save){_,_->
            val p=a.text.toString();if(p.length !in 6..12 || p.any{!it.isDigit()}){toast(R.string.pin_length);return@setPositiveButton}
            if(p!=b.text.toString()){toast(R.string.pin_mismatch);return@setPositiveButton}
            val key=master?.copyOf()?:return@setPositiveButton
            val credential=p.toCharArray()
            work(R.string.failed,R.string.pin_enabled_success){try{KeyStoreBox(this).setPin(credential,key);prefs.edit().putBoolean("pin_enabled",true).apply()}finally{key.fill(0);credential.fill(' ')}}
        }.setNegativeButton(android.R.string.cancel,null).show()
    }

    private fun authenticateBiometric(enroll:Boolean) {
        val box=KeyStoreBox(this)
        try {
            val cipher=if(enroll)box.biometricEncryptCipher() else box.biometricDecryptCipher()
            val prompt=BiometricPrompt(this,executor,object:BiometricPrompt.AuthenticationCallback(){
                override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult){
                    super.onAuthenticationSucceeded(result)
                    val c=result.cryptoObject?.cipher?:return
                    if(enroll){
                        val key=master?.copyOf()?:return
                        try{box.saveBiometric(c,key);prefs.edit().putBoolean("bio_enabled",true).apply();toast(R.string.biometric_enabled_success)}
                        catch(_:Exception){toast(R.string.failed)}finally{key.fill(0)}
                    }else{
                        try{master=box.unlockBiometric(c);addScreen()}catch(_:Exception){toast(R.string.wrong)}
                    }
                }
                override fun onAuthenticationError(code:Int,err:CharSequence){super.onAuthenticationError(code,err);toast(R.string.biometric_error)}
            })
            prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(getString(if(enroll)R.string.enable_biometric else R.string.unlock_biometric))
                .setSubtitle(getString(R.string.biometric_subtitle)).setNegativeButtonText(getString(android.R.string.cancel)).build(),BiometricPrompt.CryptoObject(cipher))
        }catch(_:Exception){toast(R.string.biometric_unavailable)}
    }

    private fun choose(key:String,items:Array<String>,after:()->Unit) {
        AlertDialog.Builder(this).setTitle(if(key=="theme")R.string.theme else R.string.algorithm)
            .setSingleChoiceItems(items,prefs.getInt(key,0)){d,n->prefs.edit().putInt(key,n).apply();d.dismiss();after()}
            .setNegativeButton(android.R.string.cancel,null).show()
    }

    private fun openCoffee(){startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://www.buymeacoffee.com/")))}
    private fun pick(intent:Intent,code:Int){picking=true;startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE),code)}

    override fun onActivityResult(code:Int,result:Int,data:Intent?){
        super.onActivityResult(code,result,data);picking=false
        if(result!=RESULT_OK)return
        val key=master?.copyOf()?:return show()
        when(code){
            1->{
                val uris=linkedSetOf<Uri>()
                data?.clipData?.let{clip->for(i in 0 until clip.itemCount)uris.add(clip.getItemAt(i).uri)}
                data?.data?.let{uris.add(it)}
                if(uris.isNotEmpty())work(R.string.failed){try{uris.forEach{importUri(it,key)}}finally{key.fill(0)}}
            }
            2->{
                val uri=data?.data?:return
                val file=pendingExport.firstOrNull()?:return
                work(R.string.failed){try{contentResolver.openOutputStream(uri)?.use{Crypto.decrypt(key,file,it)}?:error("No output stream")}finally{key.fill(0)}}
            }
            3->{
                val uri=data?.data?:return
                contentResolver.takePersistableUriPermission(uri,data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
                work(R.string.failed){try{val tree=DocumentFile.fromTreeUri(this,uri)?:error("Invalid folder");importTree(tree,key)}finally{key.fill(0)}}
            }
            4->{
                val uri=data?.data?:return
                contentResolver.takePersistableUriPermission(uri,data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
                val tree=DocumentFile.fromTreeUri(this,uri)?:return
                work(R.string.failed){try{pendingExport.forEach{f->
                    val name=displayName(f);val out=tree.createFile(mime(name),name)?:error("Cannot create destination")
                    contentResolver.openOutputStream(out.uri)?.use{Crypto.decrypt(key,f,it)}?:error("Cannot open destination")
                    f.delete()
                }}finally{key.fill(0)}}
            }
            5->{
                val uri=data?.data?:return
                work(R.string.failed,R.string.export_success){
                    try{exportBundle(uri,pendingExport.ifEmpty{dir.listFiles()?.filter{it.isFile && it.parentFile==dir}.orEmpty()},key)}
                    finally{key.fill(0)}
                }
            }
            6->{
                val uri=data?.data?:return
                work(R.string.failed,R.string.import_success){
                    try{importBundle(uri,key)}finally{key.fill(0)}
                }
            }
        }
    }


    private fun exportOptions(){
        val choices=arrayOf(getString(R.string.export_selected),getString(R.string.export_all))
        AlertDialog.Builder(this).setTitle(R.string.export_vault).setItems(choices){_,which->
            val files=if(which==0)selected.toList() else dir.listFiles()?.filter{it.isFile && it.parentFile==dir}.orEmpty()
            if(files.isEmpty()){toast(R.string.empty);return@setItems}
            pendingExport=files
            pick(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"StrongerGuard-vault.sgvault"),5)
        }.setNegativeButton(android.R.string.cancel,null).show()
    }

    private fun exportBundle(destination:Uri,files:List<File>,key:ByteArray){
        val zip=File(cacheDir,"vault-export-"+UUID.randomUUID()+".zip")
        val encrypted=File(cacheDir,"vault-export-"+UUID.randomUUID()+".sgvault")
        try{
            ZipOutputStream(zip.outputStream().buffered()).use{out->
                files.forEach{file->
                    val name=displayName(file).replace("/","_").take(120)
                    out.putNextEntry(ZipEntry(name))
                    Crypto.decrypt(key,file,out)
                    out.closeEntry()
                }
            }
            zip.inputStream().use{input->encrypted.outputStream().use{out->Crypto.encrypt(prefs.getInt("algo",0),key,input,out)}}
            contentResolver.openOutputStream(destination)?.use{out->encrypted.inputStream().use{it.copyTo(out)}}
                ?:error("Unable to write encrypted backup")
        }finally{zip.delete();encrypted.delete()}
    }

    private fun importBundle(source:Uri,key:ByteArray){
        val encrypted=File(cacheDir,"vault-import-"+UUID.randomUUID()+".sgvault")
        val zip=File(cacheDir,"vault-import-"+UUID.randomUUID()+".zip")
        try{
            contentResolver.openInputStream(source)?.use{input->encrypted.outputStream().use{input.copyTo(it)}}
                ?:error("Unable to read backup")
            zip.outputStream().use{out->Crypto.decrypt(key,encrypted,out)}
            ZipInputStream(zip.inputStream().buffered()).use{input->
                var entry=input.nextEntry
                var total=0L
                var entries=0
                val buffer=ByteArray(65536)
                while(entry!=null){
                    if(!entry.isDirectory){
                        entries++
                        check(entries<=10000){"Too many archive entries"}
                        val safe=entry.name.substringAfterLast('/').take(100).ifBlank{"imported-file"}
                        val target=File(dir,UUID.randomUUID().toString()+"__"+safe)
                        val tmp=File(cacheDir,"plain-"+UUID.randomUUID())
                        try{
                            tmp.outputStream().use{out->
                                while(true){
                                    val n=input.read(buffer)
                                    if(n<0)break
                                    total+=n
                                    check(total<=1024L*1024L*1024L){"Backup exceeds 1 GiB"}
                                    out.write(buffer,0,n)
                                }
                            }
                            tmp.inputStream().use{plain->target.outputStream().use{Crypto.encrypt(prefs.getInt("algo",0),key,plain,it)}}
                        }finally{tmp.delete()}
                    }
                    input.closeEntry()
                    entry=input.nextEntry
                }
                buffer.fill(0)
            }
        }finally{encrypted.delete();zip.delete()}
    }

    private fun mime(name:String):String=when(categoryOf(name)){"images"->"image/*";"videos"->"video/*";else->"*/*"}
    private fun importUri(uri:Uri,key:ByteArray){
        val name=contentResolver.query(uri,null,null,null,null)?.use{cursor->
            val column=cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if(cursor.moveToFirst() && column>=0) cursor.getString(column) else null
        }?: "file"
        val safeName=name.substringAfterLast('/').takeLast(80).ifBlank{"file"}
        val target=File(dir, UUID.randomUUID().toString()+"__"+safeName)
        val tmp=File(dir, ".import-"+UUID.randomUUID()+".tmp")
        var committed=false
        try{
            contentResolver.openInputStream(uri)?.use{input->tmp.outputStream().use{Crypto.encrypt(prefs.getInt("algo",0),key,input,it)}}?:error("Cannot read")
            check(tmp.renameTo(target)){"Unable to commit imported item"}
            committed=true
        }finally{tmp.delete();if(!committed)target.delete()}
    }
    private fun importTree(tree:DocumentFile,key:ByteArray){
        tree.listFiles().forEach{item->
            if(item.isDirectory){importTree(item,key)}else if(item.isFile){
                val name=item.name?: "file";val target=File(dir,"${UUID.randomUUID()}__${name.takeLast(80)}")
                val tmp=File(dir,target.name.take(36)+".tmp")
                try{contentResolver.openInputStream(item.uri)?.use{input->tmp.outputStream().use{Crypto.encrypt(prefs.getInt("algo",0),key,input,it)}}?:error("Cannot read")
                    check(tmp.renameTo(target))}finally{tmp.delete()}
            }
        }
    }

    private fun work(error:Int,success:Int?=null,after:(()->Unit)?=null,job:()->Unit){
        if(busy)return;busy=true;toast(R.string.working)
        Thread{val result=runCatching(job);runOnUiThread{busy=false;if(result.isFailure)toast(error) else {
            if(success!=null)toast(success)
            if(after!=null)after.invoke() else if(master!=null)renderVault()
        }}}.start()
    }

    private fun showCredentialEnrollmentChoices() {
        AlertDialog.Builder(this).setTitle(R.string.add_unlock_method)
            .setMessage(R.string.add_unlock_method_message)
            .setItems(arrayOf(getString(R.string.enable_pin),getString(R.string.enable_biometric),getString(R.string.not_now))) { _, which ->
                when(which){0->setPin();1->authenticateBiometric(true);else->addScreen()}
            }.setOnCancelListener { addScreen() }.show()
    }

    private fun navigateBack() {
        when(currentScreen){
            "settings" -> if(settingsReturnScreen=="vault")renderVault() else addScreen()
            "vault" -> if(inTrash){vaultScreen()}else addScreen()
            "home" -> finish()
            else -> finish()
        }
    }

    @Deprecated("Use OnBackPressedDispatcher")
    override fun onBackPressed() {
        navigateBack()
    }

    private fun toast(id:Int)=Toast.makeText(this,id,Toast.LENGTH_SHORT).show()

    override fun onDestroy(){handler.removeCallbacksAndMessages(null);super.onDestroy()}
}
