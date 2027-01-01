package com.surge.gallery

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.surge.gallery.data.Item
import com.surge.gallery.data.Library
import com.surge.gallery.ui.clockRoom
import com.surge.gallery.ui.footRoom
import com.surge.gallery.ui.GalleryTheme
import com.surge.gallery.ui.Group
import com.surge.gallery.ui.Ic
import com.surge.gallery.ui.Line
import com.surge.gallery.ui.Page
import com.surge.gallery.ui.Screen
import com.surge.gallery.ui.Sheet
import com.surge.gallery.ui.Skin
import com.surge.gallery.ui.Sym
import com.surge.gallery.ui.Title
import com.surge.gallery.ui.ViewerState
import com.surge.gallery.ui.dark
import com.surge.gallery.ui.scheme
import java.io.File
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val m get() = (application as App).model
    private var asking: CancellationSignal? = null

    private val photos = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (!Environment.isExternalStorageManager()) files() else check() }

    /** What to do once the user has answered whether Gallery may read the contacts. */
    private var told: ((Boolean) -> Unit)? = null
    private var byHand = false
    private var askedAt = 0L
    private val contacts = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        // after two times no Android doesn't ask any more; then only the phone's settings help
        if (!ok && byHand && android.os.SystemClock.elapsedRealtime() - askedAt < 500 && !shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS))
            runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
        m.phonebook++
        told?.invoke(ok)
        told = null
    }
    private fun wish(hand: Boolean, then: (Boolean) -> Unit) {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) return then(true)
        told = then; byHand = hand; askedAt = android.os.SystemClock.elapsedRealtime()
        contacts.launch(Manifest.permission.READ_CONTACTS)
    }

    /** Whether Gallery may show how far a backup is. It works without as well. */
    private val notes = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** What to do with the answer to a window of Google's. */
    private var granted: ((Intent?) -> Unit)? = null
    private val google = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { granted?.invoke(it.data); granted = null }

    private fun files() {
        val one = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
        try { startActivity(one) } catch (e: Exception) { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
    }

    private fun allow() {
        val want = buildList {
            if (Build.VERSION.SDK_INT >= 33) { add(Manifest.permission.READ_MEDIA_IMAGES); add(Manifest.permission.READ_MEDIA_VIDEO) } else add(Manifest.permission.READ_EXTERNAL_STORAGE)
            add(Manifest.permission.ACCESS_MEDIA_LOCATION)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (want.isEmpty()) files() else photos.launch(want.toTypedArray())
    }

    private fun check() {
        m.allowed = Environment.isExternalStorageManager()
        if (m.allowed) m.start()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val clear = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(clear, clear)
        window.isNavigationBarContrastEnforced = false
        // every move at the full speed of the screen, also after the finger is off the glass
        if (Build.VERSION.SDK_INT >= 35) window.isFrameRatePowerSavingsBalanced = false
        windowManager.maximumWindowMetrics.bounds.let { m.views.screen(it.width(), it.height()) }
        m.ask = ::ask
        m.touch = ::touch
        m.wish = ::wish
        m.notes = { if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notes.launch(Manifest.permission.POST_NOTIFICATIONS) }
        m.google = { w, then -> granted = then; try { google.launch(androidx.activity.result.IntentSenderRequest.Builder(w).build()) } catch (e: Exception) { granted = null; then(null) } }
        check()
        if (state == null) { Crash.take(this)?.let { m.sheet = Sheet.Crash(it) }; m.renewed(); view(intent) }
        setContent {
            GalleryTheme(m.prefs) {
                Bars()
                // Android has a question before it installs an update
                m.updates.question?.let { q -> androidx.compose.runtime.LaunchedEffect(q) { m.updates.asked(); if (runCatching { startActivity(q) }.isFailure) m.updates.failed(false) } }
                if (!m.allowed) Welcome(::allow)
                else {
                    Screen(m)
                    if (m.locked) Locked()
                }
            }
        }
        curtain(if (state == null) intent else null)
    }

    /**
     * Nothing is shown, and the start screen of Android stays, until the first page is complete, or the photo that another app wants to show; but never for long.
     * Taking the start screen over and removing it later doesn't work as well: Android shows the page for a moment while it hands it over.
     */
    private fun curtain(i: Intent?) {
        val photo = wanted(i) != null
        val page = findViewById<android.view.View>(android.R.id.content)
        val pad = android.graphics.RenderNode("start")
        var end = 0L
        m.curtain = true
        page.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val now = android.os.SystemClock.uptimeMillis()
                if (end == 0L) end = now + 900L * BuildConfig.SLOW
                val done = !m.allowed || m.locked || m.viewer != null || m.note != null || m.sheet != null || m.bare && !photo
                if (!done && now < end) {
                    // photos are only asked for by whatever draws them, so the page is drawn where nobody sees it
                    if (m.looking && page.width > 0 && page.isHardwareAccelerated) {
                        pad.setPosition(0, 0, page.width, page.height)
                        runCatching { try { page.draw(pad.beginRecording()) } finally { pad.endRecording() } }.onFailure { android.util.Log.w("Start", "not drawn", it) }
                    }
                    return false
                }
                page.viewTreeObserver.removeOnPreDrawListener(this)
                pad.discardDisplayList()
                m.curtain = false
                return true
            }
        })
    }

    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
        Hands.touch(e.actionMasked != android.view.MotionEvent.ACTION_UP && e.actionMasked != android.view.MotionEvent.ACTION_CANCEL)
        return super.dispatchTouchEvent(e)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); view(intent) }
    override fun onStart() { super.onStart(); check(); m.onReturn() }
    override fun onStop() { super.onStop(); if (!isChangingConfigurations) m.onLeave() }
    override fun onDestroy() { super.onDestroy(); if (isFinishing) { m.viewer = null; m.pages.clear(); m.sel = null; if (m.prefs.appLock) m.locked = true } }

    /** Status and navigation bars, brightness and screenshots, all following what is on screen. */
    @Composable
    private fun Bars() {
        val dark = dark(m.prefs.theme)
        val page = m.pages.lastOrNull { !it.going }
        val v = m.viewer?.takeIf { !it.closing && page?.over != true }
        // white clock over photos
        val white = v != null || page?.dark == true
        val quiet = v != null && (!v.chrome || v.show) && m.sheet == null && !androidx.compose.runtime.remember(v) { androidx.compose.runtime.derivedStateOf { v.info > 0f } }.value
        // changing this makes the picture stand still for a moment, so it waits until the photo has flown back
        val hdr = m.viewer?.hdr == true
        // the window with the details has the colors of the app, down to the buttons of the phone
        val up = v != null && androidx.compose.runtime.remember(v) { androidx.compose.runtime.derivedStateOf { v.info > .5f } }.value
        val low = up && v?.wide == false
        // with the tools there, an open photo is as light as the rest of the app; under the details it goes up to the clock again
        val day = v != null && v.chrome && !v.show && !dark
        // a map goes up to the edges of the screen, and its look may be light in the dark theme or the other way round
        val deep = if (v == null && m.prefs.online && (page is Page.Map || page is Page.Where)) Skin.of(m.prefs.skin).dark(dark) else dark
        LaunchedEffect(deep, white, quiet, low, up, day) {
            WindowInsetsControllerCompat(window, window.decorView).run {
                isAppearanceLightStatusBars = !deep && (!white || day && !up)
                isAppearanceLightNavigationBars = !deep && (!white || low || day)
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (quiet) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
            }
        }
        LaunchedEffect(hdr) { if (!hdr) Hands.rest(); window.colorMode = if (hdr) ActivityInfo.COLOR_MODE_HDR else ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT }
        val secret = m.private_
        val veil = m.prefs.appLock || m.veiled
        SideEffect {
            if (secret) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!veil)
        }
    }

    /** The phone's own fingerprint, face or PIN window. */
    private fun ask(title: String, then: () -> Unit) {
        asking?.cancel()
        val stop = CancellationSignal().also { asking = it }
        BiometricPrompt.Builder(this).setTitle(title).setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL).setConfirmationRequired(false).build()
            .authenticate(stop, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { asking = null; then() }
                override fun onAuthenticationError(code: Int, text: CharSequence) {
                    asking = null
                    if (code == BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL) m.secure()
                }
            })
    }

    /** Only the finger or face, with the PIN of Private as the other way in. */
    private fun touch(title: String, then: () -> Unit): Boolean {
        if (getSystemService(BiometricManager::class.java)?.canAuthenticate(BIOMETRIC_WEAK) != BiometricManager.BIOMETRIC_SUCCESS) return false
        asking?.cancel()
        val stop = CancellationSignal().also { asking = it }
        BiometricPrompt.Builder(this).setTitle(title).setAllowedAuthenticators(BIOMETRIC_WEAK).setConfirmationRequired(false).setNegativeButton("Use PIN", mainExecutor) { _, _ -> asking = null }.build()
            .authenticate(stop, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { asking = null; then() }
                override fun onAuthenticationError(code: Int, text: CharSequence) { asking = null }
            })
        return true
    }

    @Composable
    private fun Locked() {
        val open = {
            // without a screen lock on the phone there is nothing left to check
            if (!getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure) m.locked = false else ask("Unlock Gallery") { m.locked = false }
        }
        LaunchedEffect(Unit) { open() }
        Column(Modifier.fillMaxSize().background(scheme.surface).pointerInput(Unit) { }, Arrangement.Center, Alignment.CenterHorizontally) {
            Title("Gallery", 32)
            Text("Locked", Modifier.padding(top = 6.dp, bottom = 28.dp), scheme.onSurfaceVariant, fontSize = 16.sp)
            Box(Modifier.size(104.dp).clip(CircleShape).background(scheme.primaryContainer).clickable { open() }, Alignment.Center) { Sym(Ic.Fingerprint, size = 52.dp, tint = scheme.onPrimaryContainer, label = "Unlock") }
        }
    }

    /** The photo or video that another app wants to show. */
    private fun wanted(i: Intent?): Uri? = i?.takeIf { it.action == Intent.ACTION_VIEW || it.action == "com.android.camera.action.REVIEW" }?.data

    /** Opened from another app with one photo or video. */
    private fun view(i: Intent?) {
        val uri = wanted(i) ?: return
        val back = { moveTaskToBack(true); Unit }
        m.scope.launch {
            val id = runCatching { if (uri.authority == MediaStore.AUTHORITY) android.content.ContentUris.parseId(uri) else -1 }.getOrDefault(-1)
            if (m.allowed && id > 0) {
                val lib = androidx.compose.runtime.snapshotFlow { m.lib }.filterNotNull().first()
                val it = lib.byId[id] ?: run { m.reload(); m.lib?.byId?.get(id) }
                if (it != null && it.dir !in m.prefs.locked) { m.viewer = ViewerState(m, { m.album(it.dir) }, id, null).apply { after = back }; return@launch }
            }
            val one = withContext(Dispatchers.IO) { runCatching { fetch(uri, i?.type) }.getOrNull() } ?: return@launch m.say("This file can’t be opened")
            m.viewer = ViewerState(m, { listOf(one) }, 0, null).apply { after = back }
        }
    }

    /** A copy of a file that isn't in the phone's photo list, just for looking at it. */
    private fun fetch(uri: Uri, type: String?): Item {
        val mime = contentResolver.getType(uri) ?: type ?: "image/*"
        val name = runCatching { contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: uri.lastPathSegment ?: "photo"
        val f = File(File(cacheDir, "view").apply { mkdirs() }, name.substringAfterLast('/').ifEmpty { "photo" })
        contentResolver.openInputStream(uri)!!.use { a -> f.outputStream().use { b -> a.copyTo(b) } }
        val now = System.currentTimeMillis()
        val video = mime.startsWith("video/")
        return Item(0, f.path, f.parent!!, now, now, f.length(), 0, 0, 0, mime, video, false, day = Library.dayOf(now, ZoneId.systemDefault()))
    }
}

@Composable
private fun Welcome(allow: () -> Unit) {
    Column(Modifier.fillMaxSize().background(scheme.surface).clockRoom().footRoom().padding(horizontal = 20.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(56.dp))
            Box(Modifier.size(92.dp).background(scheme.primaryContainer, RoundedCornerShape(32.dp)), Alignment.Center) { Sym(Ic.PhotoLibrary, true, 46.dp, scheme.onPrimaryContainer) }
            Spacer(Modifier.height(24.dp))
            Title("Gallery", 40)
            Text("To show, move and lock your photos, Gallery needs to reach the files on this phone.", Modifier.padding(top = 10.dp, bottom = 28.dp), scheme.onSurfaceVariant, fontSize = 17.sp, lineHeight = 24.sp)
            Group(Modifier,
                { Line(it, "Photos and videos", "Choose “Allow all” in the first window", Ic.PhotoLibrary) },
                { Line(it, "All files", "Turn on the switch on the next page, then go back. It lets you move and rename without a question each time.", Ic.FolderCopy) },
                { Line(it, "Stays on this phone", "Nothing is uploaded, unless you turn on the backup to your own Google Drive. Maps and town names come from the internet.", Ic.ShieldLock) }
            )
        }
        Button(allow, Modifier.padding(vertical = 16.dp).fillMaxWidth().height(58.dp)) { Text("Continue", fontSize = 17.sp, fontWeight = FontWeight(600)) }
    }
}
