package online.pokereport.lunar

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.*
import androidx.core.content.FileProvider
import com.movtery.zalithlauncher.ui.activities.SplashActivity
import online.pokereport.lunar.perf.DeviceProbe
import online.pokereport.lunar.perf.PerformanceTier
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

class LunarHome : Activity() {
    private val origin = "https://pokereport.online/descargas/android-lunar/"
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var profile: TextView
    private lateinit var notice: TextView
    private lateinit var play: Button
    private lateinit var repair: Button
    private lateinit var enter: Button
    private var pendingApk: File? = null
    private var offered = false
    private var busy = false
    private val prefs by lazy { getSharedPreferences("network-lunar", MODE_PRIVATE) }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(32),dp(24),dp(32),dp(24))
            setBackgroundColor(Color.rgb(21,17,44))
        }
        fun label(value: String, size: Float) = TextView(this).apply {
            text=value; textSize=size; setTextColor(Color.rgb(255,239,206)); panel.addView(this)
        }
        fun button(value: String, action: () -> Unit) = Button(this).apply {
            text=value; isAllCaps=false; minHeight=dp(52)
            setOnClickListener { action() }; panel.addView(this)
        }
        label("POKEREPORT",14f)
        label("Network Lunar",34f).setTypeface(Typeface.DEFAULT,Typeface.BOLD)
        status = label("Minecraft Java · Mobile Lite",16f)
        profile = label("Analizando tu dispositivo…",13f).apply { setTextColor(Color.rgb(190,176,230)) }
        notice = label("",14f).apply { setTextColor(Color.rgb(255,196,120)); visibility=android.view.View.GONE }
        play = button("JUGAR") { sync(true,false) }
        repair = button("Instalar o reparar Mobile Lite") { sync(true,true) }
        enter = button("Perfiles y controles") { startActivity(Intent(this,SplashActivity::class.java)); finish() }
        setContentView(ScrollView(this).apply { isFillViewport=true; addView(panel) })
        sync(false,false)
        probe()
    }
    /** Lunar Performance Engine en modo observación: detecta y diagnostica, sin cambiar ajustes. */
    private fun probe() = io.execute {
        val facts=runCatching { DeviceProbe.facts(this) }.getOrNull()
        val exit=runCatching { DeviceProbe.lastGameExit(this) }.getOrNull()
        val text=facts?.let { f ->
            val a=PerformanceTier.assess(f)
            android.util.Log.i("LunarPerf","facts=$f assessment=$a")
            "Perfil detectado: "+a.tier.label+(a.limiter?.let { " · limita "+it.label } ?: "")+(f.gpuRenderer?.let { " · $it" } ?: "")
        } ?: "No se pudo analizar el dispositivo"
        ui {
            profile.text=text
            exit?.message?.let { notice.text=it; notice.visibility=android.view.View.VISIBLE }
        }
    }
    private fun dp(value: Int) = (value*resources.displayMetrics.density).toInt()
    private fun ui(action: () -> Unit) = runOnUiThread { if (!isFinishing && !isDestroyed) action() }
    private fun toggle(value: Boolean) { busy=value; play.isEnabled=!value; repair.isEnabled=!value; enter.isEnabled=!value }
    private fun connection(path: String): HttpsURLConnection {
        require(path.matches(Regex("[A-Za-z0-9._-]+")))
        return (URL(origin+path).openConnection() as HttpsURLConnection).apply {
            connectTimeout=10000; readTimeout=30000; instanceFollowRedirects=false
            useCaches=false; require(responseCode==200) { "Descarga no disponible" }
        }
    }
    private fun fileFor(row: JSONObject, extension: String): File {
        val name=row.getString("file"); val size=row.getLong("bytes"); val hash=row.getString("sha256")
        require(name.matches(Regex("[A-Za-z0-9_-][A-Za-z0-9._-]+")) && name.endsWith(extension) && size in 1L..536870912L && hash.matches(Regex("[a-f0-9]{64}")))
        val dest=File(cacheDir,name)
        fun hex(bytes: ByteArray)=bytes.joinToString("") { "%02x".format(it) }
        if(dest.isFile && dest.length()==size) {
            val md=MessageDigest.getInstance("SHA-256")
            dest.inputStream().use { input -> java.security.DigestInputStream(input,md).use { it.copyTo(Sink) } }
            if(hex(md.digest())==hash)return dest
        }
        val tmp=File.createTempFile("network-", ".part", cacheDir)
        try {
            val c=connection(name)
            val md=MessageDigest.getInstance("SHA-256")
            try {
                c.inputStream.use { src -> tmp.outputStream().use { out ->
                    val buf=ByteArray(64*1024); var count=0L
                    while(true) {
                        val n=src.read(buf); if(n<0)break
                        count+=n; require(count<=size); md.update(buf,0,n); out.write(buf,0,n)
                    }
                    require(count==size && hex(md.digest())==hash) { "Descarga incompleta" }
                }}
            } finally { c.disconnect() }
            android.system.Os.rename(tmp.path,dest.path)
            return dest
        } finally { tmp.delete() }
    }
    private object Sink : java.io.OutputStream() {
        override fun write(b: Int) {}
        override fun write(b: ByteArray, off: Int, len: Int) {}
    }
    private fun sync(openGame: Boolean, force: Boolean) {
        if(busy)return
        toggle(true); status.text="Consultando actualizaciones…"
        io.execute {
            try {
                val c=connection("latest.json")
                val feed=try { c.inputStream.bufferedReader().use { reader ->
                    val buf=CharArray(8193);var n=0
                    while(n<buf.size){val r=reader.read(buf,n,buf.size-n);if(r<0)break;n+=r}
                    require(n<buf.size);JSONObject(String(buf,0,n))
                }} finally { c.disconnect() }
                val app=feed.optJSONObject("apk")
                @Suppress("DEPRECATION") val local=packageManager.getPackageInfo(packageName,0).versionCode
                if(app!=null && app.getInt("versionCode")>local && !offered){
                    ui { status.text="Descargando la actualización de Network Lunar…" }
                    val apk=fileFor(app,".apk")
                    @Suppress("DEPRECATION") val info=packageManager.getPackageArchiveInfo(apk.path,android.content.pm.PackageManager.GET_SIGNATURES)
                    @Suppress("DEPRECATION") val own=packageManager.getPackageInfo(packageName,android.content.pm.PackageManager.GET_SIGNATURES)
                    @Suppress("DEPRECATION")
                    require(info!=null && info.packageName==packageName && info.versionCode==app.getInt("versionCode") && own.signatures.orEmpty().isNotEmpty() && own.signatures.orEmpty().toSet()==info.signatures.orEmpty().toSet()) { "Firma de APK inválida" }
                    ui { offered=true; pendingApk=apk; toggle(false); installApk(apk) }
                } else if(openGame) {
                    val row=feed.getJSONObject("pack")
                    val hash=row.getString("sha256")
                    if(force || prefs.getString("openedPack","")!=hash) {
                        ui { status.text="Preparando Mobile Lite…" }
                        val file=fileFor(row,".mrpack")
                        ui {
                            val uri=FileProvider.getUriForFile(this,packageName+".provider",file)
                            startActivity(Intent(Intent.ACTION_VIEW).apply {
                                component=ComponentName(packageName,"com.movtery.activity.ImportModpackActivity")
                                setDataAndType(uri,"application/octet-stream"); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            })
                            prefs.edit().putString("openedPack",hash).apply(); finish()
                        }
                    } else ui {
                        prefs.edit().putString("playVersion",row.getString("version")).apply()
                        startActivity(Intent(this,SplashActivity::class.java)); finish()
                    }
                } else ui { status.text="Mobile Lite · "+feed.getJSONObject("pack").getString("version");toggle(false) }
            } catch(e: Exception) {
                ui { status.text="No se pudo preparar la descarga. Comprueba Internet y reintenta.";toggle(false) }
            }
        }
    }
    private fun installApk(file: File) {
        if(!packageManager.canRequestPackageInstalls()){
            status.text="Autoriza a Network Lunar para instalar su actualización."
            startActivityForResult(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+packageName)),501)
            return
        }
        pendingApk=null
        val uri=FileProvider.getUriForFile(this,packageName+".provider",file)
        @Suppress("DEPRECATION")
        val install = Intent(Intent.ACTION_INSTALL_PACKAGE,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(install)
    }
    @Deprecated("Activity result")
    override fun onActivityResult(requestCode: Int,resultCode: Int,data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==501 && packageManager.canRequestPackageInstalls())pendingApk?.let { installApk(it) }
    }
    override fun onDestroy() { io.shutdown(); super.onDestroy() }
}
