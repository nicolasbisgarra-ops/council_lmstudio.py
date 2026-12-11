package io.trazo.app.bench

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchModelTest {
    @Test fun statsPercentilesInterpolate() {
        val s = Stats.of(DoubleArray(101) { it.toDouble() })!!
        assertEquals(101, s.count)
        assertEquals(0.0, s.min, 0.0)
        assertEquals(100.0, s.max, 0.0)
        assertEquals(50.0, s.mean, 1e-9)
        assertEquals(50.0, s.p50, 1e-9)
        assertEquals(90.0, s.p90, 1e-9)
        assertEquals(99.0, s.p99, 1e-9)
        assertEquals(2.5, Stats.percentile(listOf(1.0, 2.0, 3.0, 4.0), 0.5), 1e-9)
    }

    @Test fun statsIgnoreNanAndEmpty() {
        assertNull(Stats.of(DoubleArray(0)))
        assertNull(Stats.of(doubleArrayOf(Double.NaN, Double.POSITIVE_INFINITY)))
        val s = Stats.of(doubleArrayOf(Double.NaN, 4.0))!!
        assertEquals(1, s.count)
        assertEquals(0.0, s.stddev, 0.0)
        assertEquals(4.0, s.p95, 0.0)
    }

    @Test fun jsonEscapesAndWritesNanAsNull() {
        val json = BenchJson.write(
            linkedMapOf(
                "texto" to "a\"b\\c\nd",
                "n" to Double.NaN,
                "i" to 3,
                "b" to true,
                "lista" to listOf(1.5, null),
                "arr" to longArrayOf(1, 2),
                "raw" to RawJson("{\"x\":1}"),
                "estado" to TestStatus.OK,
            ),
        ).toString()
        assertTrue(json, json.contains("\"texto\":\"a\\\"b\\\\c\\nd\""))
        assertTrue(json, json.contains("\"n\":null"))
        assertTrue(json, json.contains("\"i\":3"))
        assertTrue(json, json.contains("\"b\":true"))
        assertTrue(json, json.contains("[1.5,null]"))
        assertTrue(json, json.contains("[1,2]"))
        assertTrue(json, json.contains("\"raw\":{\"x\":1}"))
        assertTrue(json, json.contains("\"OK\""))
        assertFalse(json.contains("NaN"))
    }

    @Test fun testResultCarriesSeriesAsStatsAndSamples() {
        val r = TestResult("cpu", "Procesador")
        r.series("ms", doubleArrayOf(1.0, 2.0, 3.0))
        val json = BenchJson.write(r.toJson()).toString()
        assertTrue(json, json.contains("\"id\":\"cpu\""))
        assertTrue(json, json.contains("\"p50\":2"))
        assertTrue(json, json.contains("[1"))
    }

    @Test fun systemSummaryComputesPowerAndMaxima() {
        val rows = listOf(
            mapOf<String, Any?>(
                "thermal_status" to 0, "battery_current_ua" to -1_000_000, "battery_voltage_mv" to 4000,
                "battery_level" to 80, "plugged" to 0, "cpu_khz" to longArrayOf(1_000_000, 3_000_000),
                "zones_c" to mapOf("cpu-0" to 40.0, "gpu" to 38.0), "battery_temp_c" to 30.0,
            ),
            mapOf<String, Any?>(
                "thermal_status" to 2, "battery_current_ua" to -2_000_000, "battery_voltage_mv" to 4000,
                "battery_level" to 79, "plugged" to 0, "cpu_khz" to longArrayOf(1_000_000, 2_000_000),
                "zones_c" to mapOf("cpu-0" to 55.0, "gpu" to 41.0), "battery_temp_c" to 33.0,
            ),
        )
        val s = SystemSummary.of(rows)
        assertEquals(2, s["samples"])
        assertEquals(2.0, s["thermal_status_max"])
        assertEquals(false, s["plugged"])
        val power = s["power_mw"] as Stats
        assertEquals(4000.0, power.min, 1e-6)
        assertEquals(8000.0, power.max, 1e-6)
        assertEquals(1.0, s["battery_level_drop"])
        assertEquals(3000.0, (s["cpu_max_core_mhz"] as Stats).max, 1e-6)
        assertEquals(55.0, (s["zones_max_c"] as Map<*, *>)["cpu-0"])
        assertTrue(SystemSummary.of(emptyList()).isEmpty())
    }

    @Test fun benchPagesAreDeterministic() {
        val a = BenchPages.strokes(50, InkMix.MIXED, seed = 3)
        val b = BenchPages.strokes(50, InkMix.MIXED, seed = 3)
        val c = BenchPages.strokes(50, InkMix.MIXED, seed = 4)
        assertEquals(50, a.size)
        assertEquals(a, b)
        assertNotEquals(a, c)
        val nb = BenchPages.notebook("n", pages = 3, strokesPerPage = 20)
        assertEquals(3, nb.pages.size)
        assertTrue(nb.pages.all { it.strokes.size == 20 })
    }

    @Test fun textSummaryNamesTheTest() {
        val r = TestResult("storage", "Guardar").apply { metrics["save_ms"] = 12.5 }
        val text = BenchText.of(r, emptyMap())
        assertTrue(text, text.contains("Guardar"))
    }

    @Test fun latencyStepsFindTheEndOfEachCacheLevel() {
        val sizes = listOf(16, 32, 64, 128, 256, 512, 1024, 4096, 16384, 65536)
        // L1 hasta 64 KB, L2 hasta 512 KB, L3 hasta 4 MB, después la RAM.
        val ns = doubleArrayOf(1.2, 1.2, 1.3, 3.5, 3.6, 3.8, 9.0, 10.0, 120.0, 150.0)
        assertEquals(listOf(64, 512, 4096), CacheTopologyTest.latencySteps(sizes, ns))
        assertEquals(emptyList<Int>(), CacheTopologyTest.latencySteps(emptyList(), DoubleArray(0)))
    }

    @Test fun textReportPrintsArraysAsLists() {
        assertEquals("[2, 3, 7]", BenchText.plain(intArrayOf(2, 3, 7)))
        assertEquals("[1.50, 20.0]", BenchText.plain(doubleArrayOf(1.5, 20.0)))
        assertEquals("[[1], [2, 3]]", BenchText.plain(arrayOf(intArrayOf(1), intArrayOf(2, 3))))
        val r = TestResult("t", "Prueba").apply { metrics["cpus"] = intArrayOf(4, 5); metrics["map"] = mapOf("a" to mapOf("cpus" to intArrayOf(1))) }
        val text = BenchText.of(r, emptyMap())
        assertTrue(text, text.contains("cpus: [4, 5]") && text.contains("cpus=[1]") && !text.contains("[I@"))
    }
}
