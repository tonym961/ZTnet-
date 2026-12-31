package dev.ztnet.mobile.watch

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import dev.ztnet.mobile.BuildConfig
import dev.ztnet.mobile.MainActivity
import dev.ztnet.mobile.R
import dev.ztnet.mobile.ZtApp
import dev.ztnet.mobile.data.Sessions
import dev.ztnet.mobile.security.Controller
import dev.ztnet.mobile.security.Vault
import dev.ztnet.mobile.security.WatchKey
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Avvisi sui dispositivi da autorizzare, anche ad app chiusa. Controlla il telefono, senza
 * passare da servizi esterni. Spento finché l'utente non lo attiva.
 *
 * Ad app chiusa l'archivio principale non si può aprire, perché serve la biometria: qui se
 * ne tiene una copia con una chiave che non la chiede, che esiste solo finché gli avvisi sono attivi.
 */
class Watch(private val context: Context, main: Vault, userAgent: String) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val copy = Vault(File(context.noBackupFilesDir, "watch"))
    private val alerts = Notifications(context)
    private val checker = Checker(copy, Sessions(copy, userAgent, BuildConfig.CENTRAL_API), alerts)
    private val jobs = context.getSystemService(JobScheduler::class.java)
    private val mutex = Mutex()

    private val _on = MutableStateFlow(prefs.getBoolean(ON, false))
    val on: StateFlow<Boolean> = _on.asStateFlow()

    private val _lastCheck = MutableStateFlow(prefs.getLong(LAST, 0))

    /** L'ultima volta che almeno un controller ha risposto; 0 = mai. */
    val lastCheck: StateFlow<Long> = _lastCheck.asStateFlow()

    init {
        if (_on.value) schedule() else if (copy.exists) forget()
        MainScope().launch {
            combine(main.data, _on) { data, on -> data?.controllers?.takeIf { on } }
                .distinctUntilChanged()
                .collectLatest { if (it != null) follow(it) }
        }
    }

    fun setOn(value: Boolean) {
        prefs.edit().putBoolean(ON, value).apply()
        _on.value = value
        if (value) {
            schedule()
        } else {
            jobs.cancel(JOB)
            forget()
        }
    }

    /** Cancella la copia, la sua chiave e gli avvisi mostrati. */
    fun forget() {
        copy.wipe()
        WatchKey.delete()
        alerts.cancel { true }
        prefs.edit().remove(LAST).apply()
        _lastCheck.value = 0
    }

    fun looked(controllerId: String, nwid: String, waiting: List<String>) {
        if (_on.value) checker.looked(controllerId, nwid, waiting)
    }

    suspend fun check() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (_on.value && open() && checker.check()) {
                _lastCheck.value = System.currentTimeMillis()
                prefs.edit().putLong(LAST, _lastCheck.value).apply()
            }
        }
    }

    fun canNotify(): Boolean = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun notificationSettings() =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

    /** Vero se il risparmio di batteria non rimanda i controlli. */
    fun unrestricted(): Boolean = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    // Il divieto riguarda il Play Store: qui il controllo periodico è proprio ciò che l'utente ha chiesto.
    @SuppressLint("BatteryLife")
    fun unrestrictedRequest() =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))

    private suspend fun follow(controllers: List<Controller>) {
        val first = try {
            withContext(Dispatchers.IO) {
                mutex.withLock {
                    if (!open()) copy.create(WatchKey.createCipher())
                    checker.follow(controllers)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keystore o disco non disponibili: senza la copia non si può controllare, e l'interruttore deve dirlo.
            return setOn(false)
        }
        if (first) check()
    }

    private fun open(): Boolean = copy.data.value != null || try {
        copy.exists && copy.unlock(WatchKey.unlockCipher(copy.wrapIv())).let { true }
    } catch (_: Exception) {
        false // Illeggibile: si rifà alla prossima apertura dell'app.
    }

    private fun schedule() {
        // Riprogrammarlo a ogni avvio farebbe ripartire l'attesa, e fermerebbe il controllo che ha avviato l'app.
        if (jobs.getPendingJob(JOB) != null) return
        jobs.schedule(
            JobInfo.Builder(JOB, ComponentName(context, WatchJob::class.java))
                .setPeriodic(EVERY_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build(),
        )
    }

    private companion object {
        const val ON = "watch"
        const val LAST = "watch_last_check"
        const val JOB = 1

        /** Il minimo che Android concede. */
        const val EVERY_MS = 15 * 60 * 1000L
    }
}

/** Il controllo periodico: lo avvia Android, anche ad app chiusa. */
class WatchJob : JobService() {
    private val scope = MainScope()
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = scope.launch {
            try {
                (application as ZtApp).watch.check()
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }
}

private class Notifications(private val context: Context) : Alerts {
    private val manager = context.getSystemService(NotificationManager::class.java)

    override fun show(alert: Alert) {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Dispositivi da autorizzare", NotificationManager.IMPORTANCE_HIGH),
        )
        val open = opening().putExtra(MainActivity.CONTROLLER, alert.controller.id).putExtra(MainActivity.NETWORK, alert.nwid)
        manager.notify(
            alert.tag, ID,
            builder(alert.tag, open)
                .setContentTitle(alert.title)
                .setContentText(alert.text)
                .setSubText(alert.controller.name)
                .setAutoCancel(true)
                .build(),
        )
        // Il gruppo lo farebbe Android, ma toccandolo chiuso cancellerebbe anche gli avvisi non aperti.
        manager.notify(GROUP, ID, builder(GROUP, opening()).setContentTitle("Dispositivi da autorizzare").setGroupSummary(true).build())
    }

    override fun cancel(which: (tag: String) -> Boolean) {
        val (gone, left) = manager.activeNotifications.mapNotNull { it.tag }.filter { '/' in it }.partition(which)
        gone.forEach { manager.cancel(it, ID) }
        if (left.isEmpty()) manager.cancel(GROUP, ID)
    }

    private fun opening() = Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun builder(tag: String, open: Intent): Notification.Builder {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.notification))
            .setContentIntent(PendingIntent.getActivity(context, tag.hashCode(), open, flags))
            .setGroup(GROUP)
            .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
    }

    private companion object {
        const val CHANNEL = "devices"
        const val GROUP = "devices"
        const val ID = 1
    }
}
