package io.github.rajivk16.pocketwatch

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.rajivk16.pocketwatch.net.PairingLink
import io.github.rajivk16.pocketwatch.net.ProbeResult
import io.github.rajivk16.pocketwatch.service.LiveService
import io.github.rajivk16.pocketwatch.theme.Silhouette
import io.github.rajivk16.pocketwatch.ui.DebugHooks
import io.github.rajivk16.pocketwatch.ui.NetworkWatch
import io.github.rajivk16.pocketwatch.ui.app.AppHost
import io.github.rajivk16.pocketwatch.ui.app.Confirm
import io.github.rajivk16.pocketwatch.ui.app.PairingController
import io.github.rajivk16.pocketwatch.ui.app.PairingScreen
import io.github.rajivk16.pocketwatch.ui.app.Shell
import io.github.rajivk16.pocketwatch.ui.parts.ShapeBadge
import io.github.rajivk16.pocketwatch.ui.parts.Sym
import io.github.rajivk16.pocketwatch.ui.state.PairEvent
import io.github.rajivk16.pocketwatch.ui.state.PairPhase
import io.github.rajivk16.pocketwatch.ui.state.PairingModel
import io.github.rajivk16.pocketwatch.ui.state.Tab
import io.github.rajivk16.pocketwatch.ui.state.TabState
import io.github.rajivk16.pocketwatch.ui.theme.AppTheme
import io.github.rajivk16.pocketwatch.ui.theme.LocalLook

/**
 * The app's one activity (its v2.1 name is kept: launcher shortcuts point at it). Wiring only: it shows pairing
 * until a laptop is paired, then the [Shell]; holds the screen's interest in live data while visible; routes
 * pairing links (`pocketwatch://pair`, confirmed before anything is saved), permission results and back. All
 * state lives in `ui.state` models and the repository.
 */
class MainActivity : ComponentActivity(), AppHost {
    override val graph by lazy { AppGraph.from(this) }
    private lateinit var wifi: NetworkWatch
    private var resumed = false

    private var paired by mutableStateOf(false)
    private var tabs by mutableStateOf(TabState())
    private var pairingOpen by mutableStateOf(false)
    private var controller by mutableStateOf<PairingController?>(null)
    private var pairModel by mutableStateOf(PairingModel())
    private var dialog by mutableStateOf<Confirm?>(null)

    override val onWifi: Boolean get() = wifi.onWifi

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        wifi = NetworkWatch(this)
        paired = graph.repository.isPaired
        tabs = TabState.restore(savedInstanceState?.getString(KEY_TAB))
        if (!paired) showPairing()
        setContent {
            AppTheme {
                val dark = LocalLook.current.dark
                LaunchedEffect(dark) {
                    val bars = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    enableEdgeToEdge(bars, bars)
                }
                Root()
            }
        }
        // A recreated activity (font size, dark mode) gets its old intent again; it was handled the first time.
        if (savedInstanceState == null) handleIntent(intent)
    }

    @Composable
    private fun Root() {
        Box(Modifier.fillMaxSize()) {
            if (paired) {
                Shell(this@MainActivity, tabs) { tabs = tabs.select(it) }
                // Back from any tab but Live goes to Live; on Live it leaves (the system's predictive back plays).
                BackHandler(enabled = tabs.back() != null && !pairingOpen) { tabs.back()?.let { tabs = it } }
            }
            val c = controller
            val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
            AnimatedVisibility(pairingOpen && c != null, enter = slideInVertically(spatial) { it }, exit = slideOutVertically(spatial) { it }) {
                if (c != null) {
                    PairingScreen(c, pairModel, closable = paired, onClose = ::closePairing, openWifi = ::openWifiSettings)
                    val phase = pairModel.phase
                    val inner = phase is PairPhase.Asking || phase is PairPhase.Confirming || phase is PairPhase.Failed
                    BackHandler(enabled = inner || paired) { if (inner) c.send(PairEvent.Back) else closePairing() }
                }
            }
            dialog?.let { d -> ConfirmDialog(d) { dialog = null } }
        }
    }

    @Composable
    private fun ConfirmDialog(d: Confirm, dismiss: () -> Unit) {
        val cs = MaterialTheme.colorScheme
        AlertDialog(
            onDismissRequest = dismiss,
            icon = { ShapeBadge(Silhouette.PIXEL_TRIANGLE, cs.errorContainer, Modifier.size(56.dp)) { Sym(R.drawable.sym_warning, tint = cs.onErrorContainer) } },
            title = { Text(d.title, style = MaterialTheme.typography.headlineSmallEmphasized) },
            text = { Text(d.kicker + ". " + d.body, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                Button(onClick = {
                    dismiss()
                    d.onYes()
                }, colors = ButtonDefaults.buttonColors(containerColor = cs.error, contentColor = cs.onError)) { Text(d.yes) }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text(getString(R.string.dialog_keep)) } },
            containerColor = cs.surfaceContainerHigh,
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        wifi.start()
        // A visible screen keeps the poller running even with no widget placed.
        graph.repository.acquireInterest()
        if (graph.repository.isPaired) LiveService.start(this)
        if (pairingOpen) controller?.start()
    }

    override fun onPause() {
        resumed = false
        controller?.pause() // a pairing in flight carries on (bounded); it is cancelled by Back, Close or onDestroy
        wifi.stop()
        graph.repository.releaseInterest()
        super.onPause()
    }

    override fun onDestroy() {
        controller?.destroy()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_TAB, tabs.current.name)
    }

    // ---------------------------------------------------------------- routing

    private fun showPairing() {
        if (controller != null) {
            pairingOpen = true
            return
        }
        val c = PairingController(this, wifi, askPermission = { requestPermissions(arrayOf(PairingController.LOCAL_NETWORK), REQUEST_LOCAL_NETWORK) }, onPaired = ::onPaired)
        c.onModel = { pairModel = it }
        pairModel = c.model
        controller = c
        pairingOpen = true
        if (resumed) c.start()
    }

    private fun closePairing() {
        controller?.destroy()
        controller = null
        pairingOpen = false
        pairModel = PairingModel()
    }

    /** Pairing approved and stored: on to the app, live from the first poll. */
    private fun onPaired() {
        LiveService.start(this)
        closePairing()
        paired = true
        tabs = TabState(Tab.LIVE)
    }

    override fun unpaired() {
        paired = false
        showPairing()
    }

    override fun openPairing() = showPairing()

    // ---------------------------------------------------------------- intents

    private fun handleIntent(i: Intent?) {
        val data = i?.data
        if (data != null && i.action == Intent.ACTION_VIEW) {
            val link = PairingLink.parse(data.toString())
            if (link == null) toast(R.string.error_link) else confirmLink(link)
        }
        DebugHooks.offerAddress(i)?.let { (host, port) ->
            showPairing()
            controller?.probe(host, port) { r -> if (r !is ProbeResult.Found) toast(R.string.probe_none) }
        }
        DebugHooks.fakeOffer(i)?.let { offer ->
            showPairing()
            controller?.fake = DebugHooks.fakeResult(i)
            controller?.addFake(offer)
        }
        DebugHooks.tab(i)?.let { name -> Tab.entries.firstOrNull { it.name == name }?.let { tabs = tabs.select(it) } }
    }

    /** A pairing link from the laptop's QR code: untrusted until the person confirms what it names. */
    private fun confirmLink(link: PairingLink) {
        val l = link.laptop
        confirm(
            Confirm(getString(R.string.link_kicker), getString(R.string.link_title, l.name), getString(R.string.link_body, l.host, l.port, l.shortFingerprint()), getString(R.string.link_yes)) {
                saveLink(link)
            },
        )
    }

    /**
     * A confirmed link. Without a token (current agents) it is an offer: pairing opens on it and runs the
     * code-and-approval flow with its certificate already pinned. With one (agents before 1.0) the token is
     * stored off the main thread (sealing may create a Keystore key), then the app moves on.
     */
    private fun saveLink(link: PairingLink) {
        val token = link.token
        if (token == null) {
            showPairing()
            controller?.send(PairEvent.Manual(link.offer()))
            controller?.send(PairEvent.Pair)
            return
        }
        Thread({
            val saved = graph.pairingStore.save(link.laptop, token)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (saved) onPaired() else toast(R.string.fail_store)
            }
        }, SAVE_THREAD).start()
    }

    // ---------------------------------------------------------------- host

    override fun openWifiSettings() {
        val panel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
        try {
            startActivity(Intent(panel))
        } catch (_: ActivityNotFoundException) {
            toast(R.string.wifi_settings_missing)
        }
    }

    override fun confirm(c: Confirm) {
        dialog = c
    }

    override fun toast(text: Int) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    @Deprecated("ComponentActivity still delivers requestPermissions results here.")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_LOCAL_NETWORK) return
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        controller?.refreshPermission(deniedNow = !granted)
    }

    private companion object {
        const val KEY_TAB = "tab"
        const val REQUEST_LOCAL_NETWORK = 7
        const val SAVE_THREAD = "pair-save"
    }
}
