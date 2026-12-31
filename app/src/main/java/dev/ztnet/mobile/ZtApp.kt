package dev.ztnet.mobile

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.ztnet.mobile.data.NetworkIndex
import dev.ztnet.mobile.data.Sessions
import dev.ztnet.mobile.security.Vault
import dev.ztnet.mobile.update.Updater
import dev.ztnet.mobile.watch.Watch
import java.io.File
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ZtApp : Application() {
    lateinit var vault: Vault
        private set
    lateinit var sessions: Sessions
        private set
    lateinit var networks: NetworkIndex
        private set
    lateinit var lock: AppLock
        private set
    lateinit var theme: ThemeSetting
        private set
    lateinit var updater: Updater
        private set
    lateinit var watch: Watch
        private set

    override fun onCreate() {
        super.onCreate()
        vault = Vault(File(noBackupFilesDir, "vault"))
        // Forma da browser mobile: ZTNET la usa per riconoscere il dispositivo.
        val agent = "Mozilla/5.0 (Linux; Android ${Build.VERSION.RELEASE}; ${Build.MODEL}) ZTnet/${BuildConfig.VERSION_NAME}"
            .filter { it.code in 32..126 }
        sessions = Sessions(vault, agent, BuildConfig.CENTRAL_API)
        networks = NetworkIndex(sessions, MainScope())
        lock = AppLock(this, vault, sessions)
        theme = ThemeSetting(this)
        updater = Updater(this)
        watch = Watch(this, vault, agent)
        ProcessLifecycleOwner.get().lifecycle.addObserver(lock)
    }
}

enum class ThemeChoice(val label: String) { DARK("Scuro"), LIGHT("Chiaro"), SYSTEM("Come il telefono") }

/** Tema scelto dall'utente. Scuro finché non lo si cambia. */
class ThemeSetting(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _choice = MutableStateFlow(
        ThemeChoice.entries.firstOrNull { it.name == prefs.getString(KEY, null) } ?: ThemeChoice.DARK,
    )
    val choice: StateFlow<ThemeChoice> = _choice.asStateFlow()

    fun set(value: ThemeChoice) {
        prefs.edit().putString(KEY, value.name).apply()
        _choice.value = value
    }

    private companion object {
        const val KEY = "theme"
    }
}

/** Blocca l'app dopo un tempo scelto dall'utente passato in secondo piano. */
class AppLock(context: Context, private val vault: Vault, private val sessions: Sessions) : DefaultLifecycleObserver {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private val lockTask = Runnable { lockNow() }
    private var stoppedAt = 0L

    private val _timeoutSeconds = MutableStateFlow(prefs.getInt(KEY, 30))
    val timeoutSeconds: StateFlow<Int> = _timeoutSeconds.asStateFlow()

    fun setTimeout(seconds: Int) {
        prefs.edit().putInt(KEY, seconds).apply()
        _timeoutSeconds.value = seconds
    }

    fun lockNow() {
        sessions.clear()
        vault.lock()
    }

    override fun onStop(owner: LifecycleOwner) {
        if (_timeoutSeconds.value == NEVER) return
        stoppedAt = SystemClock.elapsedRealtime()
        handler.postDelayed(lockTask, _timeoutSeconds.value * 1000L)
    }

    override fun onStart(owner: LifecycleOwner) {
        handler.removeCallbacks(lockTask)
        // In sospensione il timer puo' non essere scattato: si ricontrolla l'orologio.
        if (stoppedAt != 0L && SystemClock.elapsedRealtime() - stoppedAt >= _timeoutSeconds.value * 1000L) lockNow()
        stoppedAt = 0L
    }

    companion object {
        private const val KEY = "lock_after_seconds"

        /** Finché l'app resta in memoria non si blocca. La chiave dell'archivio non va mai su disco: a processo chiuso serve di nuovo la biometria. */
        const val NEVER = -1
        val CHOICES = listOf(0 to "Subito", 30 to "30 secondi", 60 to "1 minuto", 300 to "5 minuti", NEVER to "Mai")
    }
}
