package it.riccardo.listen

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

private val SPEAKER = AudioAttributes.Builder()
    .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build()
private val EARPIECE = AudioAttributes.Builder()
    .setUsage(C.USAGE_VOICE_COMMUNICATION).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build()

/** Riproduce anche a schermo spento, con controlli nella notifica e sulla schermata di blocco. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService(), SensorEventListener {
    private lateinit var player: ExoPlayer
    private var session: MediaSession? = null
    private lateinit var audio: AudioManager
    private lateinit var sensors: SensorManager
    private var screenOff: PowerManager.WakeLock? = null
    private var listening = false
    private var near = false

    override fun onCreate() {
        super.onCreate()
        audio = getSystemService(AudioManager::class.java)
        sensors = getSystemService(SensorManager::class.java)
        val power = getSystemService(PowerManager::class.java)
        if (power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
            screenOff = power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "bwalisten:proximity")
        }
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(SPEAKER, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) markHeard()
                updateSensor()
            }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                if (player.isPlaying) markHeard()
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    player.pause()
                    player.clearMediaItems()
                }
                updateSensor()
            }
        })
        session = MediaSession.Builder(this, player).setCallback(object : MediaSession.Callback {
            // Solo BListen and Transcribe può scegliere cosa riprodurre; il mediaId è l'URI del file
            override fun onAddMediaItems(
                mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>,
            ): ListenableFuture<List<MediaItem>> {
                if (controller.packageName != packageName) {
                    return Futures.immediateFailedFuture(UnsupportedOperationException())
                }
                return Futures.immediateFuture(mediaItems.map { it.buildUpon().setUri(it.mediaId).build() })
            }
        }).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    private fun markHeard() {
        val id = player.currentMediaItem?.mediaId ?: return
        val prefs = getSharedPreferences("listen", Context.MODE_PRIVATE)
        // Stesso nome usato dalla lista: l'ultima parte del percorso del documento
        val name = android.net.Uri.parse(id).lastPathSegment?.substringAfterLast('/') ?: return
        val heard = prefs.getStringSet("heard", emptySet())!!
        if (name !in heard) prefs.edit().putStringSet("heard", heard + name).apply()
    }

    private fun updateSensor() {
        val enabled = getSharedPreferences("listen", Context.MODE_PRIVATE).getBoolean("earpiece", true)
        val wanted = enabled && player.isPlaying && !headphones()
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY) ?: return
        if (wanted && !listening) {
            sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            listening = true
        } else if (!wanted && listening && !near) {
            // Finché il telefono è all'orecchio il sensore resta attivo (anche tra un vocale e l'altro)
            stopSensor()
        } else if (!player.isPlaying && player.mediaItemCount == 0 && listening) {
            route(false)
            stopSensor()
        }
    }

    private fun stopSensor() {
        sensors.unregisterListener(this)
        listening = false
    }

    private fun headphones() = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
        it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
    }

    override fun onSensorChanged(event: SensorEvent) {
        val value = event.values[0] < minOf(event.sensor.maximumRange, 5f)
        if (value == near || (value && !player.isPlaying)) return
        route(value)
        // Come su WhatsApp: torna un attimo indietro, così non si perde l'inizio della frase
        if (value) player.seekTo(maxOf(0L, player.currentPosition - 1000))
        else player.pause()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    @Suppress("DEPRECATION")
    private fun route(toEar: Boolean) {
        if (near == toEar) return
        near = toEar
        if (toEar) {
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= 31) {
                audio.availableCommunicationDevices
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                    ?.let { audio.setCommunicationDevice(it) }
            } else {
                audio.isSpeakerphoneOn = false
            }
            player.setAudioAttributes(EARPIECE, false)
            screenOff?.takeIf { !it.isHeld }?.acquire(10 * 60_000L)
        } else {
            if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice()
            audio.mode = AudioManager.MODE_NORMAL
            player.setAudioAttributes(SPEAKER, true)
            screenOff?.takeIf { it.isHeld }?.release()
        }
    }

    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        route(false)
        stopSensor()
        session?.release()
        session = null
        player.release()
        super.onDestroy()
    }
}
