package dev.waveplayer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File

/**
 * Обновления из релизов GitHub: смотрим последний релиз, сравниваем версию,
 * качаем APK и отдаём системному установщику.
 */
object Updater {
    private const val REPO = "murikbmx/wave"
    private const val CHECK_EVERY_MS = 12 * 60 * 60 * 1000L

    data class Release(val version: String, val notes: String, val apkUrl: String, val sizeBytes: Long)

    /** Найденное обновление — показываем диалог. */
    val available = MutableStateFlow<Release?>(null)
    /** Прогресс скачивания 0..1, null — не качаем. */
    val progress = MutableStateFlow<Float?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val currentVersion: String get() = BuildConfig.VERSION_NAME

    /** Автопроверка при запуске — не чаще раза в 12 часов. */
    fun autoCheck() {
        if (!Prefs.autoUpdate) return
        if (System.currentTimeMillis() - Prefs.lastUpdateCheck < CHECK_EVERY_MS) return
        check(manual = false)
    }

    fun check(manual: Boolean) {
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { latest() }
                Prefs.lastUpdateCheck = System.currentTimeMillis()
                if (r != null && newer(r.version, currentVersion)) available.value = r
                else if (manual) Playback.messages.emit("Установлена последняя версия ($currentVersion)")
            } catch (e: Exception) {
                if (manual) Playback.messages.emit("Не удалось проверить обновления: ${Playback.errText(e)}")
            }
        }
    }

    private fun latest(): Release? {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .build()
        val body = Playback.api.http.newCall(req).execute().use { r ->
            if (r.code == 404) return null // релизов ещё нет
            if (!r.isSuccessful) throw ApiException(r.code, "GitHub ответил ${r.code}")
            r.body?.string().orEmpty()
        }
        val o = JSONObject(body)
        val assets = o.optJSONArray("assets") ?: return null
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.optString("name").endsWith(".apk") } ?: return null
        return Release(
            version = o.optString("tag_name").removePrefix("v"),
            notes = o.optString("body"),
            apkUrl = apk.optString("browser_download_url"),
            sizeBytes = apk.optLong("size"),
        )
    }

    /** «1.10» новее «1.9»: сравниваем числа по частям. */
    fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    fun install(ctx: Context, r: Release) {
        // Android требует разрешить установку из этого приложения — один раз.
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            Playback.messages.tryEmit("Разрешите «Волне» устанавливать приложения и нажмите «Обновить» ещё раз")
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        if (progress.value != null) return
        progress.value = 0f
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { download(ctx, r) }
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", file)
                ctx.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                available.value = null
            } catch (e: Exception) {
                Playback.messages.emit("Не удалось скачать обновление: ${Playback.errText(e)}")
            } finally {
                progress.value = null
            }
        }
    }

    private fun download(ctx: Context, r: Release): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "Volna-${r.version}.apk")
        Playback.api.http.newCall(Request.Builder().url(r.apkUrl).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw ApiException(resp.code, "Ошибка ${resp.code}")
            val body = resp.body ?: throw ApiException(500, "Пустой ответ")
            val total = body.contentLength().takeIf { it > 0 } ?: r.sizeBytes
            body.byteStream().use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (total > 0) progress.value = (done.toFloat() / total).coerceIn(0f, 1f)
                    }
                }
            }
        }
        return out
    }
}

@Composable
fun UpdateDialog() {
    val r by Updater.available.collectAsState()
    val progress by Updater.progress.collectAsState()
    val rel = r ?: return
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = { if (progress == null) Updater.available.value = null },
        title = { Text("Вышла версия ${rel.version}") },
        text = {
            Column {
                Text("Сейчас установлена ${Updater.currentVersion}. Размер ${fmtSize(rel.sizeBytes)}.")
                if (rel.notes.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        rel.notes.trim(),
                        Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                progress?.let {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { Updater.install(ctx, rel) }, enabled = progress == null) {
                Text(if (progress == null) "Обновить" else "Скачиваю…")
            }
        },
        dismissButton = {
            if (progress == null) TextButton(onClick = { Updater.available.value = null }) { Text("Позже") }
        },
    )
}
