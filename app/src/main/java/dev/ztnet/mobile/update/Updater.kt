package dev.ztnet.mobile.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import dev.ztnet.mobile.BuildConfig
import dev.ztnet.mobile.ZtApp
import dev.ztnet.mobile.net.userMessage
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Release, val error: String? = null) : UpdateState
    data class Downloading(val release: Release, val percent: Int) : UpdateState
    data class Installing(val release: Release) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/** Problema dell'aggiornamento, con un messaggio già adatto all'utente. */
private class UpdateException(message: String) : IOException(message)

/**
 * Aggiorna l'app dalle release pubbliche su GitHub.
 *
 * L'APK si installa solo se ha lo stesso pacchetto, una versione più nuova e la stessa
 * firma dell'app installata. La firma la ricontrolla comunque Android: chi pubblicasse
 * un file diverso nel repository non potrebbe farlo passare per un aggiornamento.
 * La richiesta a GitHub non contiene dati dell'utente né dei controller.
 */
class Updater(private val context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val http = OkHttpClient.Builder().followSslRedirects(false).build()
    private val dir = File(context.cacheDir, "update")

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _daily = MutableStateFlow(prefs.getBoolean(DAILY, true))
    val daily: StateFlow<Boolean> = _daily.asStateFlow()

    fun setDaily(on: Boolean) {
        prefs.edit().putBoolean(DAILY, on).apply()
        _daily.value = on
    }

    /** Controllo silenzioso, al massimo uno al giorno: se fallisce non disturba. */
    fun checkDaily() {
        val now = System.currentTimeMillis()
        if (!_daily.value || now - prefs.getLong(LAST, 0) in 0 until DAY_MS) return
        check(silent = true)
    }

    fun check(silent: Boolean = false) {
        if (_state.value is UpdateState.Checking || busy()) return
        _state.value = UpdateState.Checking
        scope.launch {
            _state.value = try {
                val release = latest()
                prefs.edit().putLong(LAST, System.currentTimeMillis()).apply()
                when {
                    release != null && release.isNewerThan(BuildConfig.VERSION_NAME) -> UpdateState.Available(release)
                    silent -> UpdateState.Idle
                    else -> UpdateState.UpToDate
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (silent) UpdateState.Idle else UpdateState.Failed(describe(e))
            }
        }
    }

    /** Senza questo permesso Android non lascia installare: lo concede l'utente nelle impostazioni. */
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun permissionIntent() =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    fun install(release: Release) {
        if (busy()) return
        _state.value = UpdateState.Downloading(release, 0)
        scope.launch {
            try {
                val apk = runInterruptible(Dispatchers.IO) { download(release).also(::verify) }
                _state.value = UpdateState.Installing(release)
                runInterruptible(Dispatchers.IO) { commit(apk) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = UpdateState.Available(release, describe(e))
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    /** Esito dell'installazione; se riesce non arriva qui, perché Android chiude l'app. */
    internal fun installEnded(error: String?) {
        val release = (_state.value as? UpdateState.Installing)?.release ?: return
        _state.value = UpdateState.Available(release, error)
    }

    private fun describe(e: Exception) = (e as? UpdateException)?.message ?: e.userMessage()

    private fun busy() = _state.value is UpdateState.Downloading || _state.value is UpdateState.Installing

    private suspend fun latest(): Release? = runInterruptible(Dispatchers.IO) {
        val request = Request.Builder().url(BuildConfig.UPDATE_FEED)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ZTnet/${BuildConfig.VERSION_NAME}")
            .build()
        http.newCall(request).execute().use { r ->
            when {
                r.code == 404 -> null // nessuna release pubblicata
                r.code == 403 || r.code == 429 -> throw UpdateException("GitHub limita le richieste: riprova più tardi.")
                !r.isSuccessful -> throw UpdateException("GitHub risponde con un errore (HTTP ${r.code}).")
                else -> Release.parse(r.body?.string().orEmpty(), BuildConfig.ALLOW_HTTP)
            }
        }
    }

    private fun download(release: Release): File {
        dir.deleteRecursively()
        dir.mkdirs()
        val file = File(dir, "update.apk")
        http.newCall(Request.Builder().url(release.apkUrl).header("User-Agent", "ZTnet/${BuildConfig.VERSION_NAME}").build())
            .execute().use { r ->
                val body = r.body
                if (!r.isSuccessful || body == null) throw UpdateException("Scaricamento non riuscito (HTTP ${r.code}).")
                val total = body.contentLength()
                file.outputStream().use { out ->
                    val input = body.byteStream()
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        if (done > MAX_BYTES) throw UpdateException("Il file è troppo grande per essere ZTnet!.")
                        if (total > 0) _state.value = UpdateState.Downloading(release, (done * 100 / total).toInt())
                    }
                }
            }
        return file
    }

    private fun verify(apk: File) {
        val pm = context.packageManager
        val new = pm.getPackageArchiveInfo(apk.path, SIGNING) ?: throw UpdateException("Il file scaricato non è un APK valido.")
        val current = pm.getPackageInfo(context.packageName, SIGNING)
        if (new.packageName != current.packageName) throw UpdateException("Il file scaricato è di un'altra app.")
        if (PackageInfoCompat.getLongVersionCode(new) <= PackageInfoCompat.getLongVersionCode(current)) {
            throw UpdateException("Il file scaricato non è più nuovo di questa versione.")
        }
        val signers = signers(new)
        if (signers.isEmpty() || signers != signers(current)) {
            throw UpdateException("La firma non è quella di ZTnet!: aggiornamento rifiutato.")
        }
    }

    // Fino ad Android 9 per un file APK si popola solo il campo vecchio.
    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> =
        (info.signingInfo?.apkContentsSigners ?: info.signatures).orEmpty().map { it.toCharsString() }.toSet()

    private fun commit(apk: File) {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            // Mutabile perché è il sistema ad aggiungere l'esito; l'intent è esplicito.
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val intent = Intent(context, InstallReceiver::class.java)
            val status = PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
            session.commit(status.intentSender)
        }
    }

    private companion object {
        const val DAILY = "update_daily"
        const val LAST = "update_last_check"
        const val DAY_MS = 24 * 60 * 60 * 1000L
        const val MAX_BYTES = 200L * 1024 * 1024

        @Suppress("DEPRECATION")
        const val SIGNING = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
    }
}

/** Riceve dal sistema la richiesta di conferma e l'esito dell'installazione. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updater = (context.applicationContext as ZtApp).updater
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm == null) {
                    updater.installEnded("Android non ha aperto la conferma di installazione.")
                } else {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> updater.installEnded(null)
            PackageInstaller.STATUS_FAILURE_STORAGE -> updater.installEnded("Spazio insufficiente sul telefono.")
            else -> updater.installEnded(
                "Installazione non riuscita: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "errore sconosciuto"}",
            )
        }
    }
}
