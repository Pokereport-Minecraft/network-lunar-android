package online.pokereport.lunar.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceTierTest {

    private fun facts(ram: Int, mhz: Int, cores: Int, gpu: String?, is64: Boolean = true) =
        DeviceFacts(totalRamMb = ram, availRamMb = ram / 3, is64Bit = is64, cpuCores = cores, maxCpuMhz = mhz, gpuRenderer = gpu)

    /** Teléfono físico medido el 02-12-2026: vivo V2249, MT6769V/CZ (Helio G85), Android 15. */
    @Test
    fun heliosG85WithSixGigabytesIsLimitedByGpu() {
        val a = PerformanceTier.assess(facts(ram = 5726, mhz = 2000, cores = 8, gpu = "Mali-G52 MC2"))
        assertEquals(Tier.BALANCED, a.ramTier)
        assertEquals(Tier.LITE, a.cpuTier)
        assertEquals(Tier.ULTRA_LITE, a.gpuTier)
        assertEquals(Tier.ULTRA_LITE, a.tier)
        assertEquals(Limiter.GPU, a.limiter)
        assertEquals(GpuFamily.MALI, a.gpuFamily)
    }

    @Test
    fun ramAloneNeverPromotesADevice() {
        val a = PerformanceTier.assess(facts(ram = 11500, mhz = 2000, cores = 8, gpu = "Mali-G57 MC2"))
        assertEquals(Tier.ULTRA_LITE, a.tier)
    }

    @Test
    fun flagshipIsPerformance() {
        val a = PerformanceTier.assess(facts(ram = 11200, mhz = 3200, cores = 8, gpu = "Adreno (TM) 740"))
        assertEquals(Tier.PERFORMANCE, a.tier)
        assertEquals(null, a.limiter)
    }

    @Test
    fun twoGigabytePhoneIsPotato() {
        val a = PerformanceTier.assess(facts(ram = 1870, mhz = 2000, cores = 8, gpu = "PowerVR Rogue GE8320"))
        assertEquals(Tier.POTATO, a.tier)
        assertEquals(GpuFamily.POWERVR, a.gpuFamily)
    }

    @Test
    fun thirtyTwoBitIsUnsupported() {
        val a = PerformanceTier.assess(facts(ram = 4000, mhz = 2000, cores = 8, gpu = "Adreno (TM) 610", is64 = false))
        assertEquals(Tier.UNSUPPORTED, a.tier)
        assertEquals(Limiter.ARCH, a.limiter)
    }

    @Test
    fun adrenoTable() {
        assertEquals(Tier.POTATO, PerformanceTier.gpuTier("Adreno (TM) 308"))
        assertEquals(Tier.ULTRA_LITE, PerformanceTier.gpuTier("Adreno (TM) 610"))
        assertEquals(Tier.LITE, PerformanceTier.gpuTier("Adreno (TM) 618"))
        assertEquals(Tier.BALANCED, PerformanceTier.gpuTier("Adreno (TM) 642L"))
        assertEquals(Tier.PERFORMANCE, PerformanceTier.gpuTier("Adreno (TM) 660"))
        assertEquals(Tier.BALANCED, PerformanceTier.gpuTier("Adreno (TM) 710"))
    }

    @Test
    fun maliTable() {
        assertEquals(Tier.POTATO, PerformanceTier.gpuTier("Mali-T830"))
        assertEquals(Tier.POTATO, PerformanceTier.gpuTier("Mali-400 MP"))
        assertEquals(Tier.LITE, PerformanceTier.gpuTier("Mali-G52 MC3"))
        assertEquals(Tier.LITE, PerformanceTier.gpuTier("Mali-G72 MP3"))
        assertEquals(Tier.BALANCED, PerformanceTier.gpuTier("Mali-G77 MC9"))
        assertEquals(Tier.BALANCED, PerformanceTier.gpuTier("Mali-G610 MC6"))
        assertEquals(Tier.PERFORMANCE, PerformanceTier.gpuTier("Mali-G715-Immortalis MC11"))
    }

    @Test
    fun unknownGpuIsTreatedCautiously() {
        assertEquals(Tier.ULTRA_LITE, PerformanceTier.gpuTier(null))
        assertEquals(GpuFamily.UNKNOWN, PerformanceTier.gpuFamily(null))
        assertEquals(GpuFamily.XCLIPSE, PerformanceTier.gpuFamily("Samsung Xclipse 920"))
    }

    @Test
    fun exitClassification() {
        val c = ExitClassifier
        assertEquals(ExitKind.SYSTEM_LOW_MEMORY, c.classify(c.REASON_LOW_MEMORY, 0, true, null))
        assertEquals(ExitKind.SYSTEM_LOW_MEMORY, c.classify(c.REASON_SIGNALED, 9, true, null))
        assertEquals(ExitKind.SYSTEM, c.classify(c.REASON_SIGNALED, 9, false, null))
        assertEquals(ExitKind.GRAPHICS, c.classify(c.REASON_CRASH_NATIVE, 6, true, "#00 pc 0004 /data/app/x/lib/arm64/libmobileglues.so"))
        assertEquals(ExitKind.NATIVE_CRASH, c.classify(c.REASON_CRASH_NATIVE, 6, true, "#00 pc 0004 /apex/libc.so"))
        assertEquals(ExitKind.JAVA_CRASH, c.classify(c.REASON_EXIT_SELF, 255, true, null))
        assertEquals(ExitKind.NORMAL, c.classify(c.REASON_EXIT_SELF, 0, true, null))
        assertEquals(ExitKind.NORMAL, c.classify(c.REASON_USER_REQUESTED, 0, true, null))
        assertEquals(ExitKind.ANR, c.classify(c.REASON_ANR, 0, true, null))
    }

    @Test
    fun graphicsDetectionIsCaseInsensitive() {
        assertTrue(ExitClassifier.graphicsInTrace("libGLES_mali.so"))
        assertTrue(ExitClassifier.graphicsInTrace("LIBGL4ES.SO"))
        assertFalse(ExitClassifier.graphicsInTrace("libart.so"))
        assertFalse(ExitClassifier.graphicsInTrace(null))
    }
}
