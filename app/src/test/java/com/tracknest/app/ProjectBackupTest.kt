package com.tracknest.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ProjectBackupTest {
    private fun tmp(): File = Files.createTempDirectory("tnb").toFile()

    @Test fun roundTripAddsMissingProjectsAndKeepsExisting() {
        val src = tmp()
        File(src, "p1").apply { mkdirs(); File(this, "project.json").writeText("{\"v\":1}"); File(this, "a.wav").writeBytes(ByteArray(10) { it.toByte() }) }
        File(src, "p2").apply { mkdirs(); File(this, "project.json").writeText("{\"v\":2}") }
        val zip = ByteArrayOutputStream().also { assertEquals(2, ProjectBackup.write(src, it)) }.toByteArray()

        val dst = tmp()
        File(dst, "p2").apply { mkdirs(); File(this, "project.json").writeText("{\"mine\":true}") }
        assertEquals(1, ProjectBackup.restore(ByteArrayInputStream(zip), dst))
        assertEquals(10, File(dst, "p1/a.wav").length())
        assertEquals("{\"mine\":true}", File(dst, "p2/project.json").readText()) // never overwritten
        assertFalse(dst.listFiles()!!.any { it.name.startsWith(".restore") })
    }

    @Test fun rejectsPathsOutsideTheProjectsFolder() {
        val bytes = ByteArrayOutputStream().also { bo ->
            ZipOutputStream(bo).use { z ->
                for (name in listOf("../evil/project.json", "p/../../x", "/abs/project.json", "a/b/c")) {
                    z.putNextEntry(ZipEntry(name)); z.write(1); z.closeEntry()
                }
            }
        }.toByteArray()
        val root = File(tmp(), "projects")
        assertEquals(0, ProjectBackup.restore(ByteArrayInputStream(bytes), root))
        assertFalse(File(root.parentFile, "evil").exists())
        assertTrue(root.listFiles()!!.isEmpty())
    }
}
