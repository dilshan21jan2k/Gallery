package com.surge.gallery.image

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.PixelCopy
import android.view.Surface
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.surge.gallery.Hands
import com.surge.gallery.data.Item
import com.surge.gallery.data.Vault
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel

/** Feeds the player from a part of a file, or from an encrypted one (which can't tell its size up front), without ever writing it out. */
@OptIn(UnstableApi::class)
private class PartSource(private val open: () -> SeekableByteChannel, private val from: Long, private val length: Long) : BaseDataSource(false) {
    private var ch: SeekableByteChannel? = null
    private var left = 0L
    private var uri: Uri? = null

    override fun open(spec: DataSpec): Long {
        transferInitializing(spec)
        uri = spec.uri
        val c = open().also { ch = it }
        c.position(from + spec.position)
        left = if (spec.length != C.LENGTH_UNSET.toLong()) spec.length else length - spec.position
        transferStarted(spec)
        return left
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (left <= 0) return C.RESULT_END_OF_INPUT
        val n = ch!!.read(ByteBuffer.wrap(b, off, minOf(len.toLong(), left).toInt()))
        if (n < 0) return C.RESULT_END_OF_INPUT
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri() = uri
    override fun close() { if (ch != null) { ch?.close(); ch = null; transferEnded() } }
}

/** Puts [item] into the player, or only the [clip] in it. */
@OptIn(UnstableApi::class)
private fun ExoPlayer.load(item: Item, vault: Vault, clip: Clip?) {
    if (item.vault == null && clip == null) return setMediaItem(MediaItem.fromUri(item.uri))
    val open: () -> SeekableByteChannel = { if (item.vault != null) vault.channel(item) else FileInputStream(item.path).channel }
    val f = DataSource.Factory { PartSource(open, clip?.start ?: 0, clip?.length ?: item.size) }
    setMediaSource(ProgressiveMediaSource.Factory(f).createMediaSource(MediaItem.fromUri("part://${item.id}")))
}

/** One video at a time: a normal one, a private one, or the moving part of a motion photo. */
@OptIn(UnstableApi::class)
class Play(ctx: Context, val item: Item, vault: Vault, val clip: Clip?, muted: Boolean, private val failed: (String) -> Unit) : Player.Listener {
    val player: ExoPlayer = ExoPlayer.Builder(ctx)
        .setAudioAttributes(movie, clip == null && !muted)
        .setHandleAudioBecomingNoisy(true).build()

    /** The first picture is on screen. */
    var shown by mutableStateOf(false); private set
    var playing by mutableStateOf(true); private set
    var ended by mutableStateOf(false); private set
    var length by mutableLongStateOf(item.dur); private set
    var muted by mutableStateOf(muted); private set

    init {
        player.addListener(this)
        player.load(item, vault, clip)
        player.volume = if (muted) 0f else 1f
        player.prepare()
        player.playWhenReady = true
    }

    fun toggle() {
        if (ended) { player.seekTo(0); player.play() } else if (player.playWhenReady) player.pause() else player.play()
    }

    /** Without sound, music from another app goes on; with it, that one makes way. */
    fun mute(on: Boolean) { muted = on; if (clip == null) player.setAudioAttributes(movie, !on); player.volume = if (on) 0f else 1f }
    override fun onRenderedFirstFrame() { shown = true }
    override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) { playing = on && !ended }
    override fun onPlaybackStateChanged(state: Int) {
        ended = state == Player.STATE_ENDED
        playing = player.playWhenReady && !ended
        if (state == Player.STATE_READY && player.duration > 0) length = player.duration
    }

    override fun onPlayerError(e: PlaybackException) = failed("This video can’t be played on this phone (${e.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ')})")

    private var waits = false
    /** Gallery is left, so nobody watches any more. Back again it goes on, unless it would suddenly be heard. */
    fun away(on: Boolean) {
        if (gone) return
        if (on) { waits = player.playWhenReady && !ended; player.pause() } else if (waits) { waits = false; if (muted || clip != null) player.play() }
    }

    /** From the start. */
    fun again() { if (!gone) { player.seekTo(0); player.play() } }

    private var stopped = false
    /** Stands still for a moment, and then goes on if it did before. */
    fun hold(on: Boolean) { if (gone) return; if (on) { stopped = player.playWhenReady && !ended; player.pause() } else if (stopped) { stopped = false; player.play() } }

    private var screen: Surface? = null
    /** Where it shows its picture. */
    fun show(s: Surface) { if (!gone) { screen = s; player.setVideoSurface(s) } }
    fun hide(s: Surface) {
        // the next one begins black, and stays so when the video has ended: until there is something on it, the picture of the video is in its place
        if (screen === s) { screen = null; if (!gone) shown = false }
        if (!gone) runCatching { player.clearVideoSurface(s) }
    }

    /** What it shows right now as a picture of this size, or null when there is none. */
    fun still(w: Int, h: Int, then: (Bitmap?) -> Unit) {
        val s = screen?.takeIf { it.isValid } ?: return then(null)
        try {
            val b = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            PixelCopy.request(s, b, { r -> then(if (r == PixelCopy.SUCCESS) b else null) }, Handler(Looper.getMainLooper()))
        } catch (e: Exception) { then(null) }
    }

    private var gone = false
    /**
     * It is silent and out of sight at once. Giving everything back can take a tenth of a second, and that would hold up the swipe that just began: the player first stops
     * on its own thread, and the rest is done when no finger is on the screen and nothing moves.
     */
    fun release() {
        if (gone) return
        gone = true
        player.removeListener(this)
        player.volume = 0f
        player.stop()
        val h = Handler(Looper.getMainLooper())
        h.postDelayed(object : Runnable { var left = 40; override fun run() { if (Hands.busy && left-- > 0) h.postDelayed(this, 100) else player.release() } }, 300)
    }

    private companion object { val movie: AudioAttributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build() }
}

/** What shows the videos in a grid, silently and one at a time. */
interface Film {
    /** Its first picture is on screen. */
    val shown: Boolean
    val failed: Boolean
    /** Width by height, 0 while it isn't known. */
    val aspect: Float
    fun start(item: Item)
    fun stop()
    fun surface(s: Surface?)
    fun release()

    companion object {
        /** Tests put something else here. */
        var make: (Context, Vault) -> Film = ::Reel
    }
}

/** One player for all videos of a grid. It works on a thread of its own, so that scrolling never waits for it. */
@OptIn(UnstableApi::class)
class Reel(ctx: Context, private val vault: Vault) : Film, Player.Listener {
    override var shown by mutableStateOf(false); private set
    override var failed by mutableStateOf(false); private set
    override var aspect by mutableFloatStateOf(0f); private set
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("reel").apply { start() }
    private val there = Handler(thread.looper)
    /** Counts the videos, so that late news about the one before is not taken for the new one. */
    @Volatile private var turn = 0
    private val player by lazy {
        ExoPlayer.Builder(ctx).setLooper(thread.looper).build().also {
            it.addListener(this)
            it.volume = 0f
            it.repeatMode = Player.REPEAT_MODE_ONE
            // without the sound, music from other apps isn't touched and nothing is decoded for nobody
            it.trackSelectionParameters = it.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
        }
    }

    private fun tell(f: () -> Unit) { val t = turn; main.post { if (t == turn) f() } }

    override fun start(item: Item) {
        turn++
        shown = false; failed = false; aspect = 0f
        val t = turn
        there.post { if (t == turn) runCatching { player.load(item, vault, null); player.prepare(); player.play() }.onFailure { tell { failed = true } } }
    }

    override fun stop() { turn++; shown = false; there.post { runCatching { player.stop(); player.clearMediaItems() } } }
    override fun surface(s: Surface?) { there.post { runCatching { player.setVideoSurface(s) } } }
    override fun release() { turn++; there.post { runCatching { player.release() }; thread.quitSafely() } }

    override fun onRenderedFirstFrame() = tell { shown = true }
    override fun onVideoSizeChanged(s: VideoSize) { if (s.width > 0 && s.height > 0) tell { aspect = s.width * s.pixelWidthHeightRatio / s.height } }
    override fun onPlayerError(e: PlaybackException) = tell { failed = true }
}
