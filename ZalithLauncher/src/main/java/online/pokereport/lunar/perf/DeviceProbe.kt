package online.pokereport.lunar.perf

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.annotation.WorkerThread
import java.io.File

/** Lectura real del dispositivo. Llamar fuera del hilo principal. */
object DeviceProbe {

    @WorkerThread
    fun facts(context: Context): DeviceFacts {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return DeviceFacts(
            totalRamMb = (mem.totalMem / MIB).toInt(),
            availRamMb = (mem.availMem / MIB).toInt(),
            is64Bit = Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a"),
            cpuCores = Runtime.getRuntime().availableProcessors(),
            maxCpuMhz = maxCpuMhz(),
            gpuRenderer = cachedRenderer(context),
        )
    }

    /** Estado térmico del sistema (PowerManager.THERMAL_STATUS_*), o null antes de Android 10. */
    fun thermalStatus(context: Context): Int? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus else null

    private fun maxCpuMhz(): Int = runCatching {
        File("/sys/devices/system/cpu").listFiles { f -> f.name.matches(Regex("cpu[0-9]+")) }.orEmpty()
            .mapNotNull { File(it, "cpufreq/cpuinfo_max_freq").takeIf(File::canRead)?.readText()?.trim()?.toIntOrNull() }
            .maxOrNull()?.div(1000) ?: 0
    }.getOrDefault(0)

    /** GL_RENDERER se consulta una vez por compilación del sistema: crear un contexto EGL cuesta unos milisegundos. */
    private fun cachedRenderer(context: Context): String? {
        val prefs = context.getSharedPreferences("network-lunar-perf", Context.MODE_PRIVATE)
        val key = "renderer@" + Build.FINGERPRINT
        prefs.getString(key, null)?.let { return it.ifEmpty { null } }
        val renderer = queryGlRenderer()
        prefs.edit().putString(key, renderer.orEmpty()).apply()
        return renderer
    }

    /** Contexto OpenGL ES 2 de 1×1 fuera de pantalla: comprobación real, no una tabla de modelos. */
    private fun queryGlRenderer(): String? {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return null
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
        try {
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            val attrs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE,
            )
            if (!EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0) || count[0] == 0) return null
            val ctx = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            if (ctx == EGL14.EGL_NO_CONTEXT) return null
            val surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            try {
                if (surface == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, surface, surface, ctx)) return null
                return GLES20.glGetString(GLES20.GL_RENDERER)?.trim()?.take(120)
            } finally {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                EGL14.eglDestroyContext(display, ctx)
            }
        } catch (_: RuntimeException) {
            return null
        } finally {
            EGL14.eglTerminate(display)
        }
    }

    /**
     * Último cierre del proceso de juego que el jugador todavía no ha visto.
     * Solo lectura: no reinicia nada ni toca la partida.
     */
    @WorkerThread
    fun lastGameExit(context: Context): ExitKind? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val prefs = context.getSharedPreferences("network-lunar-perf", Context.MODE_PRIVATE)
        val seen = prefs.getLong("lastExitSeen", 0L)
        val info = runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, 16) }.getOrNull().orEmpty()
            .filter { it.processName.endsWith(":game") }
            .maxByOrNull { it.timestamp } ?: return null
        if (info.timestamp <= seen) return null
        prefs.edit().putLong("lastExitSeen", info.timestamp).apply()
        val trace = if (info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) readTrace(info) else null
        val foreground = info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        return ExitClassifier.classify(info.reason, info.status, foreground, trace)
            .takeIf { it != ExitKind.NORMAL }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    /** El tombstone es protobuf; basta con buscar nombres de bibliotecas en sus bytes, leyendo como mucho 2 MiB. */
    private fun readTrace(info: ApplicationExitInfo): String? = runCatching {
        info.traceInputStream?.use { input ->
            val buf = ByteArray(2 * 1024 * 1024)
            var n = 0
            while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
            String(buf, 0, n, Charsets.ISO_8859_1)
        }
    }.getOrNull()

    private const val MIB = 1024L * 1024L
}
