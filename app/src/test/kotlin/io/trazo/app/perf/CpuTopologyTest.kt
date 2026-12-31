package io.trazo.app.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CpuTopologyTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun parsesKernelSizesAndCpuLists() {
        assertEquals(64L * 1024, CpuTopology.parseSize("64K"))
        assertEquals(12L * 1024 * 1024, CpuTopology.parseSize("12M"))
        assertEquals(512L, CpuTopology.parseSize("512"))
        assertNull(CpuTopology.parseSize("mucho"))
        assertEquals(listOf(0, 1, 2, 3, 6, 8, 9), CpuTopology.parseCpuList("0-3,6,8-9"))
    }

    @Test fun namesCoresFromCpuinfoParts() {
        val text = "processor\t: 0\nCPU part\t: 0xd80\n\nprocessor\t: 7\nCPU part\t: 0xD82\n"
        val parts = CpuTopology.parseCpuinfoParts(text)
        assertEquals("0xd80", parts[0])
        assertEquals("Cortex-X4", CpuTopology.ARM_PARTS[parts[7]])
    }

    @Test fun readsCachesFromSysfsAndDeduplicatesSharedOnes() {
        val root = tmp.newFolder("cpu")
        fun cache(cpu: Int, index: Int, level: Int, type: String, size: String, shared: String) {
            val d = File(root, "cpu$cpu/cache/index$index").apply { mkdirs() }
            File(d, "level").writeText("$level\n")
            File(d, "type").writeText("$type\n")
            File(d, "size").writeText("$size\n")
            File(d, "coherency_line_size").writeText("64\n")
            File(d, "shared_cpu_list").writeText("$shared\n")
        }
        for (cpu in 0..1) {
            File(root, "cpu$cpu/cpufreq").mkdirs()
            File(root, "cpu$cpu/cpufreq/cpuinfo_max_freq").writeText("3000000\n")
            cache(cpu, 0, 1, "Data", "64K", "$cpu")
            cache(cpu, 1, 2, "Unified", "2048K", "$cpu")
            cache(cpu, 2, 3, "Unified", "12M", "0-1")
        }
        val cpuinfo = tmp.newFile("cpuinfo").apply { writeText("processor : 0\nCPU part : 0xd85\nprocessor : 1\nCPU part : 0xd82\n") }
        val topo = CpuTopology.read(root, cpuinfo)
        assertEquals(listOf("Cortex-X925", "Cortex-X4"), topo.cores.map { it.name })
        assertEquals(5, topo.uniqueCaches.size) // 2×L1, 2×L2, 1×L3 compartida
        assertEquals(12L * 1024 * 1024, topo.lastLevelBytes)
    }

    @Test fun referenceTableCoversBothDevices() {
        assertEquals(12 * 1024, ChipReference.of(SocFamily.DIMENSITY_9400)!!.l3Kb)
        assertEquals(10 * 1024, ChipReference.of(SocFamily.DIMENSITY_9400)!!.slcKb)
        assertNull(ChipReference.of(SocFamily.OTHER))
    }
}
