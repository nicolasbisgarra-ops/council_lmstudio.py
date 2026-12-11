package io.trazo.app.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DeviceProfileTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun profile(family: SocFamily, clusters: List<CpuCluster>) = DeviceProfile(
        manufacturer = "samsung", model = "x", device = "x", socManufacturer = "", socModel = "",
        hardware = "", board = "", sdk = 35, release = "15", abis = listOf("arm64-v8a"),
        clusters = clusters, family = family,
    )

    // S24 Ultra: 1×X4 3,39 GHz, 3×A720 3,1 GHz, 2×A720 2,9 GHz, 2×A520 2,2 GHz.
    private val s24Clusters = DeviceProfile.clustersOf(
        listOf(
            Triple(0, 2_265_600L, 325), Triple(1, 2_265_600L, 325),
            Triple(2, 3_148_800L, 870), Triple(3, 3_148_800L, 870), Triple(4, 3_148_800L, 870),
            Triple(5, 2_956_800L, 830), Triple(6, 2_956_800L, 830),
            Triple(7, 3_393_600L, 1024),
        ),
    )

    // Tab S11: 1×X925, 3×X4, 4×A720 (sin núcleos chicos).
    private val tabClusters = DeviceProfile.clustersOf(
        listOf(
            Triple(0, 2_400_000L, 760), Triple(1, 2_400_000L, 760), Triple(2, 2_400_000L, 760), Triple(3, 2_400_000L, 760),
            Triple(4, 3_300_000L, 950), Triple(5, 3_300_000L, 950), Triple(6, 3_300_000L, 950),
            Triple(7, 3_730_000L, 1024),
        ),
    )

    @Test fun clustersAreGroupedByMaxFrequencyFastestFirst() {
        assertEquals(listOf(3_393_600L, 3_148_800L, 2_956_800L, 2_265_600L), s24Clusters.map { it.maxKhz })
        assertEquals(listOf(listOf(7), listOf(2, 3, 4), listOf(5, 6), listOf(0, 1)), s24Clusters.map { it.cores })
    }

    @Test fun s24UltraKeepsLittleCoresFreeAndUsesSixThreads() {
        val p = profile(SocFamily.SNAPDRAGON_8_GEN_3, s24Clusters)
        assertEquals(8, p.cores)
        assertEquals(2, p.littleCores)
        assertEquals(6, p.recommendedLlamaThreads())
    }

    @Test fun tabS11HasNoLittleCoresAndUsesAllEight() {
        val p = profile(SocFamily.DIMENSITY_9400, tabClusters)
        assertEquals(0, p.littleCores)
        assertEquals(8, p.recommendedLlamaThreads())
    }

    @Test fun unknownDeviceSkipsLittleCoresAndCapsAtEight() {
        assertEquals(6, profile(SocFamily.OTHER, s24Clusters).recommendedLlamaThreads())
        val twelve = DeviceProfile.clustersOf((0 until 12).map { Triple(it, 3_000_000L, 1024) })
        assertEquals(8, profile(SocFamily.OTHER, twelve).recommendedLlamaThreads())
    }

    @Test fun littleCoresFallBackToFrequencyWithoutCapacity() {
        val clusters = DeviceProfile.clustersOf(
            (0 until 4).map { Triple(it, 1_800_000L, null) } + (4 until 8).map { Triple(it, 2_800_000L, null) },
        )
        assertEquals(4, profile(SocFamily.OTHER, clusters).littleCores)
    }

    @Test fun detectsReferenceChips() {
        assertEquals(SocFamily.SNAPDRAGON_8_GEN_3, SocFamily.detect("SM8650", "qcom", "pineapple"))
        assertEquals(SocFamily.SNAPDRAGON_8_GEN_3, SocFamily.detect("", "qcom", "pineapple"))
        assertEquals(SocFamily.DIMENSITY_9400, SocFamily.detect("MT6991", "mt6991", "x"))
        assertEquals(SocFamily.OTHER_SNAPDRAGON, SocFamily.detect("SM8750", "qcom", "sun"))
        assertEquals(SocFamily.OTHER_MEDIATEK, SocFamily.detect("MT6989", "", ""))
        assertEquals(SocFamily.OTHER, SocFamily.detect("s5e9945", "exynos", "x"))
        assertTrue(SocFamily.SNAPDRAGON_8_GEN_3.knownGoodGpu)
        assertFalse(SocFamily.OTHER_SNAPDRAGON.knownGoodGpu)
    }

    @Test fun readsClustersFromSysfs() {
        val root = tmp.newFolder("cpu")
        listOf(0 to 2_000_000L, 1 to 2_000_000L, 2 to 3_000_000L).forEach { (id, khz) ->
            File(root, "cpu$id/cpufreq").mkdirs()
            File(root, "cpu$id/cpufreq/cpuinfo_max_freq").writeText("$khz\n")
        }
        File(root, "cpufreq").mkdirs() // no es un núcleo
        val clusters = DeviceProfile.readClusters(root)
        assertEquals(listOf(listOf(2), listOf(0, 1)), clusters.map { it.cores })
    }

    @Test fun threadsDropWithHeat() {
        assertEquals(6, PerfTuning.threadsFor(6, thermalStatus = 0, headroom = 0.4f))
        assertEquals(6, PerfTuning.threadsFor(6, thermalStatus = -1, headroom = Float.NaN))
        assertEquals(4, PerfTuning.threadsFor(6, thermalStatus = 2, headroom = 0.4f))
        assertEquals(4, PerfTuning.threadsFor(6, thermalStatus = 0, headroom = 0.97f))
        assertEquals(3, PerfTuning.threadsFor(6, thermalStatus = 3, headroom = 1.1f))
        assertEquals(2, PerfTuning.threadsFor(2, thermalStatus = 4, headroom = 1.2f))
    }

    @Test fun s24UltraPlacesSixThreadsOnX4AndA720NeverOnA520() {
        val p = profile(SocFamily.SNAPDRAGON_8_GEN_3, s24Clusters)
        assertEquals(listOf(2, 3, 4, 5, 6, 7), p.cpusForThreads(6)!!.toList())
        assertEquals(listOf(2, 3, 4, 7), p.cpusForThreads(4)!!.toList())
        assertEquals(listOf(7), p.cpusForThreads(1)!!.toList())
        assertEquals(listOf(0, 1), p.littleCpus().toList())
        // Más hilos que núcleos grandes: recién ahí entran los chicos.
        assertEquals(8, p.cpusForThreads(8)!!.size)
    }

    @Test fun tabS11PlacesFastestCoresFirst() {
        val p = profile(SocFamily.DIMENSITY_9400, tabClusters)
        assertEquals(listOf(4, 5, 6, 7), p.cpusForThreads(4)!!.toList())
        assertEquals((0..7).toList(), p.cpusForThreads(8)!!.toList())
        assertEquals(0, p.littleCpus().size)
    }

    @Test fun unknownCoresMeanNoPlacement() {
        assertEquals(null, profile(SocFamily.OTHER, emptyList()).cpusForThreads(4))
        assertEquals(null, profile(SocFamily.OTHER, s24Clusters).cpusForThreads(0))
    }
}
