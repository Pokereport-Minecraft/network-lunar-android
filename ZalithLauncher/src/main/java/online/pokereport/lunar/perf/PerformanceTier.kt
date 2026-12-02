package online.pokereport.lunar.perf

/**
 * Lunar Performance Engine, núcleo puro (sin dependencias de Android) para poder probarlo con JUnit.
 *
 * El perfil sale del componente más débil (RAM física, CPU o GPU), nunca solo de la RAM:
 * un teléfono con 6 GB y una Mali-G52 MC2 no es un equipo «Balanced».
 * Estos umbrales son la hipótesis inicial; se ajustan con mediciones en teléfonos reales.
 */
enum class Tier(val label: String) {
    UNSUPPORTED("No compatible"),
    POTATO("Potato experimental"),
    ULTRA_LITE("Ultra Lite"),
    LITE("Lite"),
    BALANCED("Equilibrado"),
    PERFORMANCE("Rendimiento"),
}

enum class GpuFamily { ADRENO, MALI, POWERVR, XCLIPSE, OTHER, UNKNOWN }

enum class Limiter(val label: String) { RAM("la memoria"), CPU("el procesador"), GPU("la gráfica"), ARCH("la arquitectura") }

data class DeviceFacts(
    /** MemTotal física en MiB (no incluye la «RAM ampliada» que anuncian algunos fabricantes). */
    val totalRamMb: Int,
    val availRamMb: Int,
    val is64Bit: Boolean,
    val cpuCores: Int,
    /** Frecuencia máxima del núcleo más rápido, en MHz; 0 si el sistema no la expone. */
    val maxCpuMhz: Int,
    /** Cadena GL_RENDERER real obtenida con un contexto EGL; null si no se pudo crear. */
    val gpuRenderer: String?,
)

data class Assessment(val tier: Tier, val limiter: Limiter?, val gpuFamily: GpuFamily, val gpuTier: Tier, val ramTier: Tier, val cpuTier: Tier)

object PerformanceTier {

    fun gpuFamily(renderer: String?): GpuFamily {
        val r = renderer?.lowercase() ?: return GpuFamily.UNKNOWN
        return when {
            "adreno" in r -> GpuFamily.ADRENO
            "mali" in r || "immortalis" in r -> GpuFamily.MALI
            "powervr" in r || Regex("\\b(ge|gm|gx|bxm|bxe|dxt)[0-9]").containsMatchIn(r) -> GpuFamily.POWERVR
            "xclipse" in r -> GpuFamily.XCLIPSE
            r.isBlank() -> GpuFamily.UNKNOWN
            else -> GpuFamily.OTHER
        }
    }

    /** Clase de la GPU por su nombre real. Lo desconocido se trata con prudencia (Ultra Lite). */
    fun gpuTier(renderer: String?): Tier {
        val r = renderer?.lowercase() ?: return Tier.ULTRA_LITE
        return when (gpuFamily(renderer)) {
            GpuFamily.ADRENO -> adrenoTier(Regex("adreno[^0-9]*([0-9]{3})").find(r)?.groupValues?.get(1)?.toInt())
            GpuFamily.MALI -> maliTier(r)
            GpuFamily.POWERVR -> if (Regex("\\b(bxm|dxt)").containsMatchIn(r)) Tier.ULTRA_LITE else Tier.POTATO
            GpuFamily.XCLIPSE -> Tier.BALANCED
            GpuFamily.OTHER, GpuFamily.UNKNOWN -> Tier.ULTRA_LITE
        }
    }

    private fun adrenoTier(model: Int?): Tier = when {
        model == null -> Tier.ULTRA_LITE
        model < 510 -> Tier.POTATO
        model < 600 -> Tier.ULTRA_LITE          // 5xx: 506, 509, 512, 530, 540
        model < 615 -> Tier.ULTRA_LITE          // 605, 610, 612, 613
        model < 640 -> Tier.LITE                // 616, 618, 619, 620, 630
        model < 660 -> Tier.BALANCED            // 640, 642L, 643, 644, 650
        model < 700 -> Tier.PERFORMANCE         // 660, 680, 690
        model < 730 -> Tier.BALANCED            // 702, 710, 720, 722, 725
        else -> Tier.PERFORMANCE                // 730, 740, 750, 8xx
    }

    private fun maliTier(r: String): Tier {
        if ("immortalis" in r) return Tier.PERFORMANCE
        if (Regex("mali-?(t|[0-9]{3}\\b)").containsMatchIn(r)) return Tier.POTATO   // Midgard y Utgard (Mali-T8xx, Mali-400/450)
        val g = Regex("mali-?g([0-9]{2,3})").find(r)?.groupValues?.get(1)?.toInt() ?: return Tier.ULTRA_LITE
        val cores = Regex("\\bmc([0-9]+)").find(r)?.groupValues?.get(1)?.toInt()
        return when {
            g in setOf(31, 51, 52) -> if (cores != null && cores >= 3) Tier.LITE else Tier.ULTRA_LITE
            g == 57 -> if (cores != null && cores >= 3) Tier.LITE else Tier.ULTRA_LITE
            g in setOf(68, 71, 72) -> Tier.LITE
            g in setOf(76, 77, 78) -> Tier.BALANCED
            g in setOf(610, 615) -> Tier.BALANCED
            g >= 700 -> Tier.PERFORMANCE
            else -> Tier.ULTRA_LITE
        }
    }

    fun ramTier(totalRamMb: Int): Tier = when {
        totalRamMb < 2600 -> Tier.POTATO
        totalRamMb < 3600 -> Tier.ULTRA_LITE
        totalRamMb < 5000 -> Tier.LITE
        totalRamMb < 7000 -> Tier.BALANCED
        else -> Tier.PERFORMANCE
    }

    fun cpuTier(maxCpuMhz: Int, cores: Int): Tier = when {
        maxCpuMhz <= 0 -> if (cores >= 8) Tier.LITE else Tier.ULTRA_LITE
        maxCpuMhz < 1800 -> Tier.POTATO
        maxCpuMhz < 2050 -> Tier.ULTRA_LITE.coerceUp(cores >= 8, Tier.LITE)
        maxCpuMhz < 2400 -> Tier.LITE
        maxCpuMhz < 2800 -> Tier.BALANCED
        else -> Tier.PERFORMANCE
    }

    private fun Tier.coerceUp(condition: Boolean, to: Tier) = if (condition && to > this) to else this

    fun assess(f: DeviceFacts): Assessment {
        val gpuFamily = gpuFamily(f.gpuRenderer)
        val gpu = gpuTier(f.gpuRenderer)
        val ram = ramTier(f.totalRamMb)
        val cpu = cpuTier(f.maxCpuMhz, f.cpuCores)
        if (!f.is64Bit) return Assessment(Tier.UNSUPPORTED, Limiter.ARCH, gpuFamily, gpu, ram, cpu)
        val candidates = listOf(Limiter.RAM to ram, Limiter.CPU to cpu, Limiter.GPU to gpu)
        val min = candidates.minOf { it.second }
        val limiter = candidates.filter { it.second == min }.takeIf { it.size < candidates.size }?.let { worst ->
            // Ante empate, se informa la causa que el jugador menos puede compensar.
            worst.firstOrNull { it.first == Limiter.GPU } ?: worst.first()
        }?.first
        return Assessment(min, limiter, gpuFamily, gpu, ram, cpu)
    }
}
