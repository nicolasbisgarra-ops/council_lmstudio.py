package io.trazo.app.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BackendGuardTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun attemptThatReturnsOrThrowsLeavesNothingBroken() {
        val root = tmp.newFolder()
        val guard = BackendGuard(root)
        assertEquals(3, guard.attempt("gpu", "prueba") { 3 })
        runCatching { guard.attempt("gpu", "prueba") { error("falla de Java") } }
        assertFalse(BackendGuard(root).isBroken("gpu"))
    }

    @Test fun markerLeftByAHardCrashMarksTheBackendBrokenOnNextStart() {
        val root = tmp.newFolder()
        // Lo que deja una app que se cerró de golpe a mitad de begin(): la nota «probando».
        File(root, "perf/backends").mkdirs()
        File(root, "perf/backends/npu.pending").writeText("123 LiteRT-LM NPU")
        val guard = BackendGuard(root)
        assertTrue(guard.isBroken("npu"))
        assertEquals("123 LiteRT-LM NPU", guard.brokenNote("npu"))
        assertEquals(listOf("npu"), guard.brokenKeys())
        guard.clear("npu")
        assertFalse(guard.isBroken("npu"))
    }

    @Test fun beginStopsWatchingOnceVerified() {
        val guard = BackendGuard(tmp.newFolder())
        val first = guard.begin("gpu", "x")
        assertTrue(first)
        guard.end("gpu", first, success = true)
        assertTrue(guard.isVerified("gpu"))
        assertFalse(guard.begin("gpu", "x"))
    }

    @Test fun failedGenerationIsNotVerified() {
        val root = tmp.newFolder()
        val guard = BackendGuard(root)
        guard.end("gpu", guard.begin("gpu", "x"), success = false)
        assertFalse(guard.isVerified("gpu"))
        assertFalse(BackendGuard(root).isBroken("gpu"))
    }
}
