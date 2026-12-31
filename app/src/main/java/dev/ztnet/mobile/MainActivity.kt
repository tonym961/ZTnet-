package dev.ztnet.mobile

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.ztnet.mobile.net.NetMath
import dev.ztnet.mobile.ui.ControllersScreen
import dev.ztnet.mobile.ui.LockScreen
import dev.ztnet.mobile.ui.LoginScreen
import dev.ztnet.mobile.ui.NetworkScreen
import dev.ztnet.mobile.ui.NetworksScreen
import dev.ztnet.mobile.ui.SettingsScreen
import dev.ztnet.mobile.ui.ZtTheme

class MainActivity : AppCompatActivity() {
    /** Controller e rete chiesti toccando una notifica: si aprono dopo lo sblocco. */
    private var asked by mutableStateOf<Pair<String, String?>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Niente schermate, registrazioni o anteprime nelle app recenti.
        if (BuildConfig.SECURE_SCREEN) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
        if (savedInstanceState == null) readRequest(intent)
        val app = application as ZtApp
        setContent {
            val choice by app.theme.choice.collectAsStateWithLifecycle()
            val dark = when (choice) {
                ThemeChoice.DARK -> true
                ThemeChoice.LIGHT -> false
                ThemeChoice.SYSTEM -> isSystemInDarkTheme()
            }
            // Le icone delle barre di sistema seguono il tema dell'app, non quello del telefono.
            DisposableEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(style, style)
                onDispose {}
            }
            ZtTheme(dark) {
                Surface(Modifier.fillMaxSize()) {
                    val data by app.vault.data.collectAsStateWithLifecycle()
                    // Il navController resta fuori dal blocco: dopo lo sblocco si torna dov'eri.
                    val nav = rememberNavController()
                    if (data == null) {
                        LockScreen(app, this@MainActivity)
                    } else {
                        // A ogni ritorno nell'app, non solo allo sblocco: con il blocco su "Mai" lo sblocco può non esserci per settimane.
                        LaunchedEffect(Unit) { repeatOnLifecycle(Lifecycle.State.STARTED) { app.sessions.renewAll() } }
                        NavHost(nav, startDestination = "controllers") {
                            composable("controllers") {
                                ControllersScreen(
                                    app = app,
                                    onOpen = { nav.navigate("networks/$it") },
                                    onOpenNetwork = { cid, nwid -> nav.navigate("network/$cid/$nwid") },
                                    onOpenOrg = { cid, name -> nav.navigate("networks/$cid?q=${Uri.encode(name)}") },
                                    onAdd = { nav.navigate("login") },
                                    onLogin = { nav.navigate("login?id=$it") },
                                    onSettings = { nav.navigate("settings") },
                                )
                            }
                            composable(
                                "login?id={id}",
                                listOf(navArgument("id") { type = NavType.StringType; nullable = true }),
                            ) { entry ->
                                LoginScreen(app, entry.arguments?.getString("id"), onBack = { nav.popBackStack() })
                            }
                            composable(
                                "networks/{cid}?q={q}",
                                listOf(navArgument("q") { type = NavType.StringType; nullable = true }),
                            ) { entry ->
                                val cid = entry.arguments?.getString("cid").orEmpty()
                                NetworksScreen(
                                    app = app,
                                    controllerId = cid,
                                    startQuery = entry.arguments?.getString("q"),
                                    onOpen = { nav.navigate("network/$cid/$it") },
                                    onLogin = { nav.navigate("login?id=$cid") },
                                    onBack = { nav.popBackStack() },
                                )
                            }
                            composable("network/{cid}/{nwid}") { entry ->
                                val cid = entry.arguments?.getString("cid").orEmpty()
                                NetworkScreen(
                                    app = app,
                                    controllerId = cid,
                                    nwid = entry.arguments?.getString("nwid").orEmpty(),
                                    onLogin = { nav.navigate("login?id=$cid") },
                                    onBack = { nav.popBackStack() },
                                )
                            }
                            composable("settings") { SettingsScreen(app, onBack = { nav.popBackStack() }) }
                        }
                        LaunchedEffect(asked) {
                            val (cid, nwid) = asked ?: return@LaunchedEffect
                            if (app.sessions.controller(cid) != null) {
                                nav.popBackStack("controllers", inclusive = false)
                                nav.navigate(if (nwid == null) "login?id=$cid" else "network/$cid/$nwid")
                            }
                            asked = null
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readRequest(intent)
    }

    private fun readRequest(intent: Intent) {
        // Riaperta dalle app recenti, l'attività riceve ancora la richiesta di allora.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val controller = intent.getStringExtra(CONTROLLER) ?: return
        val network = intent.getStringExtra(NETWORK)
        // Qualunque app può aprire questa: ciò che arriva finisce nelle richieste al controller, quindi si verifica.
        if (network == null || NetMath.isNetworkId(network)) asked = controller to network
    }

    companion object {
        const val CONTROLLER = "controller"

        /** Se manca, si chiede di rifare l'accesso al controller. */
        const val NETWORK = "network"
    }
}
