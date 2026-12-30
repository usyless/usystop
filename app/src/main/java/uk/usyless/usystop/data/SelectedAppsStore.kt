package uk.usyless.usystop.data

import android.content.Context
import android.os.Process
import java.io.File

/**
 * Ultra-lightweight, multi-process-safe persistence for the user's selected package list.
 *
 * Uses an atomic UTF-8 file (`files/selected_packages.txt`, one package per line) instead of
 * DataStore or SQLite so both the UI process and the lean `:service` process can read/write
 * safely with sub-millisecond latency and zero background threads.
 */
object SelectedAppsStore {

    private const val FILE_NAME = "selected_packages.txt"
    private const val TEMP_FILE_PREFIX = "selected_packages.txt.tmp."

    private val writeLock = Any()

    fun load(context: Context): LinkedHashSet<String> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return linkedSetOf()
        return runCatching { parse(file.readText(Charsets.UTF_8)) }
            .getOrElse { linkedSetOf() }
    }

    fun save(context: Context, packages: Collection<String>) {
        val serialized = serialize(packages)
        synchronized(writeLock) {
            val dir = context.filesDir
            if (!dir.exists()) {
                dir.mkdirs()
            }
            val temp = File(dir, "$TEMP_FILE_PREFIX${Process.myPid()}")
            val target = File(dir, FILE_NAME)
            temp.writeText(serialized, Charsets.UTF_8)
            if (!temp.renameTo(target)) {
                target.writeText(serialized, Charsets.UTF_8)
                temp.delete()
            }
        }
    }

    internal fun parse(raw: String): LinkedHashSet<String> {
        val result = linkedSetOf<String>()
        raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { result.add(it) }
        return result
    }

    internal fun normalize(packages: Collection<String>): List<String> =
        packages.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
            .toList()

    internal fun serialize(packages: Collection<String>): String =
        normalize(packages).joinToString(separator = "\n")
}
