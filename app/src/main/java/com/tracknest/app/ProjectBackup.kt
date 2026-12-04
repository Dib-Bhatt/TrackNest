package com.tracknest.app

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Zip backup of the projects folder (`<id>/project.json` plus the take WAVs). Restore only adds projects
 * whose id is not already present, never overwrites, and rejects any entry that is not a plain
 * `<id>/<file>` name, so a crafted zip cannot write outside the projects folder.
 */
object ProjectBackup {
    private val SAFE = Regex("[A-Za-z0-9._-]{1,128}")

    fun write(root: File, out: OutputStream): Int {
        var n = 0
        ZipOutputStream(out.buffered()).use { zip ->
            root.listFiles()?.filter { it.isDirectory && File(it, "project.json").isFile }?.forEach { dir ->
                n++
                dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") }?.forEach { f ->
                    zip.putNextEntry(ZipEntry("${dir.name}/${f.name}"))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
        return n
    }

    /** Returns the number of projects added. */
    fun restore(input: InputStream, root: File): Int {
        root.mkdirs()
        val staging = File(root, ".restore-${System.nanoTime()}")
        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.isDirectory) continue
                    val parts = e.name.split('/')
                    if (parts.size != 2 || !parts.all { SAFE.matches(it) && it != "." && it != ".." }) continue
                    val dest = File(File(staging, parts[0]), parts[1])
                    if (!dest.canonicalPath.startsWith(staging.canonicalPath + File.separator)) continue
                    dest.parentFile?.mkdirs()
                    dest.outputStream().use { zip.copyTo(it) }
                }
            }
            var added = 0
            staging.listFiles()?.forEach { dir ->
                val target = File(root, dir.name)
                if (File(dir, "project.json").isFile && !target.exists() && dir.renameTo(target)) added++
            }
            return added
        } finally {
            staging.deleteRecursively()
        }
    }
}
