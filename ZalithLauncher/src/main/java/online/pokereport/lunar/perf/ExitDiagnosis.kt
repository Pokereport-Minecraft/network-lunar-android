package online.pokereport.lunar.perf

/** Por qué terminó la última partida, a partir de ApplicationExitInfo del proceso de juego. */
enum class ExitKind(val message: String?) {
    NORMAL(null),
    SYSTEM_LOW_MEMORY("Android cerró el juego por falta de memoria. Cierra otras apps antes de jugar o prueba un perfil más ligero."),
    GRAPHICS("El juego se cerró por un fallo del renderizador gráfico. Prueba otro renderizador en Perfiles y controles."),
    NATIVE_CRASH("El juego se cerró por un fallo nativo. Exporta el registro desde Perfiles y controles para enviarlo a soporte."),
    JAVA_CRASH("Minecraft se cerró con un error. Revisa el informe del juego o pulsa «Instalar o reparar Mobile Lite»."),
    ANR("El juego dejó de responder y Android lo cerró. Si se repite, prueba un perfil más ligero."),
    SYSTEM("Android detuvo el juego (actualización, permisos o ahorro de energía)."),
}

object ExitClassifier {
    // Constantes de android.app.ApplicationExitInfo (API 30), copiadas para poder probar sin Android.
    const val REASON_EXIT_SELF = 1
    const val REASON_SIGNALED = 2
    const val REASON_LOW_MEMORY = 3
    const val REASON_CRASH = 4
    const val REASON_CRASH_NATIVE = 5
    const val REASON_ANR = 6
    const val REASON_INITIALIZATION_FAILURE = 7
    const val REASON_EXCESSIVE_RESOURCE_USAGE = 9
    const val REASON_USER_REQUESTED = 10
    const val REASON_USER_STOPPED = 11

    private const val SIGKILL = 9

    /** Bibliotecas cuyo fallo indica un problema del renderizador o del driver gráfico. */
    val GRAPHICS_LIBS = listOf(
        "libmobileglues", "libgl4es", "libng_gl4es", "libosmesa", "libzink", "libvulkan_freedreno",
        "libGLES_mali", "libGLESv2_adreno", "libvulkan", "libEGL", "libltw", "libspirv",
    )

    fun graphicsInTrace(trace: String?): Boolean = trace != null && GRAPHICS_LIBS.any { trace.contains(it, ignoreCase = true) }

    /**
     * @param importanceForeground true si el proceso estaba en primer plano al morir: un SIGKILL
     *  en primer plano sin otra causa casi siempre es el lmkd de Android.
     */
    fun classify(reason: Int, status: Int, wasForeground: Boolean, nativeTrace: String?): ExitKind = when (reason) {
        REASON_LOW_MEMORY -> ExitKind.SYSTEM_LOW_MEMORY
        REASON_CRASH_NATIVE -> if (graphicsInTrace(nativeTrace)) ExitKind.GRAPHICS else ExitKind.NATIVE_CRASH
        REASON_CRASH, REASON_INITIALIZATION_FAILURE -> ExitKind.JAVA_CRASH
        REASON_ANR -> ExitKind.ANR
        REASON_EXIT_SELF -> if (status == 0) ExitKind.NORMAL else ExitKind.JAVA_CRASH
        REASON_SIGNALED -> if (status == SIGKILL && wasForeground) ExitKind.SYSTEM_LOW_MEMORY else ExitKind.SYSTEM
        REASON_USER_REQUESTED, REASON_USER_STOPPED -> ExitKind.NORMAL
        REASON_EXCESSIVE_RESOURCE_USAGE -> ExitKind.SYSTEM
        else -> ExitKind.SYSTEM
    }
}
