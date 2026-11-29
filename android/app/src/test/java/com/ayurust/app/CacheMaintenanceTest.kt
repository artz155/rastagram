package com.ayurust.app

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Retention rules for leftovers in the media cache. */
class CacheMaintenanceTest {

    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("ayu-cache-maintenance").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun file(relative: String, modifiedMs: Long): File {
        val file = File(root, relative)
        file.parentFile?.mkdirs()
        file.writeText("x")
        file.setLastModified(modifiedMs)
        return file
    }

    @Test
    fun staleFilesAreRemovedAndFreshOnesSurvive() {
        val now = 2_000_000_000_000L
        val old = file("anon-out/1-2", now - CacheMaintenance.ANON_OUT_MAX_AGE_MS - 1)
        val fresh = file("anon-out/3-4", now - 1_000)

        val removed = CacheMaintenance.pruneOlderThan(
            File(root, "anon-out"),
            now,
            CacheMaintenance.ANON_OUT_MAX_AGE_MS,
        )

        assertEquals(1, removed)
        assertFalse(old.exists())
        assertTrue(fresh.isFile)
    }

    @Test
    fun nestedDirectoriesArePrunedRecursively() {
        val now = 2_000_000_000_000L
        val old = file("exports/chat/old.html", now - CacheMaintenance.EXPORTS_MAX_AGE_MS - 5)
        val fresh = file("exports/chat/new.html", now - 5)

        val removed = CacheMaintenance.pruneOlderThan(
            File(root, "exports"),
            now,
            CacheMaintenance.EXPORTS_MAX_AGE_MS,
        )

        assertEquals(1, removed)
        assertFalse(old.exists())
        assertTrue(fresh.isFile)
    }

    @Test
    fun thumbnailsArePrunedOldestFirst() {
        val old = file("thumbs/1.jpg", 1_000)
        val fresh = file("thumbs/2.jpg", 5_000)
        val oldSize = old.length()
        val budget = old.length() + fresh.length() - 1

        val freed = CacheMaintenance.pruneToBudget(File(root, "thumbs"), budget)

        assertEquals(oldSize, freed)
        assertFalse(old.exists())
        assertTrue(fresh.isFile)
    }

    @Test
    fun thumbnailsUnderBudgetAreUntouched() {
        val file = file("thumbs/1.jpg", 1_000)
        assertEquals(0L, CacheMaintenance.pruneToBudget(File(root, "thumbs"), 1_000_000))
        assertTrue(file.isFile)
        assertEquals(0L, CacheMaintenance.pruneToBudget(File(root, "missing"), 10))
        assertEquals(0L, CacheMaintenance.pruneToBudget(File(root, "thumbs"), 0))
    }

    @Test
    fun missingDirectoryAndZeroTimestampAreSafe() {
        assertEquals(
            0,
            CacheMaintenance.pruneOlderThan(File(root, "missing"), 1_000, 1_000),
        )
        assertFalse(CacheMaintenance.isStale(0L, 10_000_000L, 1_000))
        assertFalse(CacheMaintenance.isStale(9_000L, 10_000L, 1_000))
        assertTrue(CacheMaintenance.isStale(8_000L, 10_000L, 1_000))
    }
}
