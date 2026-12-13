// SPDX-License-Identifier: GPL-3.0-only
package com.govorun.lite.settings

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/**
 * The whole user configuration in one zip: the app and keyboard preferences, user themes and the
 * fonts uploaded for them. Account sessions, the learned-words database and dictated text never go
 * into the bundle: the first is a credential, the other two are personal content, not settings.
 */
internal object ConfigBundle {
    private const val FORMAT = 1
    private const val MANIFEST = "manifest.json"
    private const val THEMES = "themes/keyboard-themes.json"
    private const val FONTS = "fonts/"
    private const val PREF_DIR = "prefs/"
    private const val DB = "db/govorun.db"
    private const val MAX_ENTRY_BYTES = 16 shl 20
    private const val MAX_TOTAL_BYTES = 64 shl 20
    private const val MAX_ENTRIES = 300

    /**
     * The keyboard's own preference files. The app's settings live in [DB] and travel as the database;
     * the old `govorun_lite_prefs.xml` is a leftover nothing writes any more, so it is not packed.
     */
    private val PREF_FILES = listOf("appearance", "keyboard_emoji_settings")

    /** The app's settings live in a documents database; its journal travels with it. */
    private val DB_FILES = listOf(DB, "$DB-wal", "$DB-shm")

    fun suggestedName(): String =
        "govorun-config-${SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())}.zip"

    /** Writes the whole configuration into [uri]; null on success, otherwise a message for the person. */
    fun export(context: Context, uri: Uri): String? = try {
        val out = context.contentResolver.openOutputStream(uri) ?: return "Не удалось открыть файл"
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(manifest(context).toString().toByteArray())
            zip.closeEntry()
            PREF_FILES.forEach { name ->
                // Read the file as the keyboard left it. Touching this process' own copy would write
                // its older values back and roll back a theme the person changed in the keyboard.
                val file = File(sharedPrefsDir(context), "$name.xml")
                if (file.isFile) put(zip, PREF_DIR + name + ".xml", file.readBytes())
            }
            themeFile(context).takeIf { it.isFile }?.let { put(zip, THEMES, it.readBytes()) }
            fontFiles(context).forEach { put(zip, FONTS + it.name, it.readBytes()) }
            DB_FILES.forEach { name ->
                val file = dbFile(context, name.removePrefix("db/"))
                if (file.isFile) put(zip, name, file.readBytes())
            }
        }
        null
    } catch (failure: Exception) {
        "Не удалось сохранить: ${failure.message ?: failure}"
    }

    /** Applies the configuration from [uri]; null on success, otherwise a message for the person. */
    fun import(context: Context, uri: Uri): String? = try {
        val input = context.contentResolver.openInputStream(uri) ?: return "Не удалось открыть файл"
        val entries = readEntries(input)
        val manifest = entries[MANIFEST]?.let { JSONObject(String(it, Charsets.UTF_8)) }
            ?: return "Это не файл настроек Говоруна"
        if (manifest.optInt("format") != FORMAT) return "Файл сохранён другой версией Говоруна"
        val prefDir = sharedPrefsDir(context).apply { mkdirs() }
        PREF_FILES.forEach { name ->
            val bytes = entries[PREF_DIR + name + ".xml"] ?: return@forEach
            writeAtomically(File(prefDir, "$name.xml"), bytes)
        }
        entries[THEMES]?.let { writeAtomically(themeFile(context), it) }
        // A bundle carries the source device's fonts; the target keeps exactly those.
        replaceFonts(fontsDir(context), entries)
        importDatabase(context, entries)
        null
    } catch (failure: Exception) {
        "Не удалось импортировать: ${failure.message ?: failure}"
    }

    /** Both processes keep preferences in memory: end the keyboard and relaunch the app on the new files. */
    fun restart(context: Context) {
        runCatching {
            context.sendBroadcast(
                Intent().setComponent(ComponentName(context, "ru.govorun.keyboard.RestartReceiver")),
            )
        }
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val pending = PendingIntent.getActivity(
                context, 0, launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            context.getSystemService(AlarmManager::class.java)
                ?.set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 500, pending)
        }
        Process.killProcess(Process.myPid())
    }

    private fun manifest(context: Context) = JSONObject().apply {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        put("format", FORMAT)
        put("versionName", info.versionName ?: "")
        if (Build.VERSION.SDK_INT >= 28) put("versionCode", info.longVersionCode) else @Suppress("DEPRECATION") put("versionCode", info.versionCode.toLong())
        put("createdAt", System.currentTimeMillis())
    }

    private fun put(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun sharedPrefsDir(context: Context) = File(context.dataDir, "shared_prefs")

    private fun themeFile(context: Context) = File(context.noBackupFilesDir, "keyboard-themes.json")

    private fun fontsDir(context: Context) = File(context.filesDir, "fonts")

    private fun fontFiles(context: Context) = fontsDir(context).listFiles()?.filter { it.isFile }.orEmpty()

    /** Reads only the entries this bundle knows, with size limits so a strange archive cannot fill memory. */
    private fun readEntries(input: java.io.InputStream): Map<String, ByteArray> {
        val entries = HashMap<String, ByteArray>()
        var total = 0
        ZipInputStream(input.buffered()).use { zip ->
            var entry: ZipEntry? = zip.nextEntry
            while (entry != null && entries.size < MAX_ENTRIES) {
                val name = entry.name
                if (!entry.isDirectory && accepted(name)) {
                    val bytes = zip.readBytesLimited(MAX_ENTRY_BYTES) ?: return emptyMap()
                    total += bytes.size
                    if (total > MAX_TOTAL_BYTES) return emptyMap()
                    entries[name] = bytes
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return entries
    }

    private fun accepted(name: String): Boolean = when {
        name == MANIFEST || name == THEMES || name in DB_FILES -> true
        name.startsWith(PREF_DIR) -> name.removePrefix(PREF_DIR).removeSuffix(".xml") in PREF_FILES
        name.startsWith(FONTS) -> name.removePrefix(FONTS).let { it.isNotEmpty() && '/' !in it && it != "." && it != ".." }
        else -> false
    }

    private fun java.util.zip.ZipInputStream.readBytesLimited(limit: Int): ByteArray? {
        val buffer = ByteArray(8 shl 10)
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            val read = read(buffer)
            if (read <= 0) return out.toByteArray()
            if (out.size() + read > limit) return null
            out.write(buffer, 0, read)
        }
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, target.name + ".import")
        temp.writeBytes(bytes)
        if (!temp.renameTo(target)) {
            target.delete()
            temp.renameTo(target)
        }
    }

    private fun replaceFonts(dir: File, entries: Map<String, ByteArray>) {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        entries.forEach { (name, bytes) ->
            if (name.startsWith(FONTS)) writeAtomically(File(dir, name.removePrefix(FONTS)), bytes)
        }
    }

    private fun dbFile(context: Context, name: String) = File(context.getDatabasePath("govorun.db").parentFile, name)

    /** Replaces the documents database whole: a stale journal over new pages would corrupt it. */
    private fun importDatabase(context: Context, entries: Map<String, ByteArray>) {
        if (entries.keys.none { it == DB }) return
        dbFile(context, "govorun.db").parentFile?.mkdirs()
        listOf("govorun.db", "govorun.db-wal", "govorun.db-shm", "govorun.db-journal", "govorun.db.bak").forEach { name ->
            dbFile(context, name).delete()
        }
        DB_FILES.forEach { name ->
            entries[name]?.let { writeAtomically(dbFile(context, name.removePrefix("db/")), it) }
        }
    }
}
