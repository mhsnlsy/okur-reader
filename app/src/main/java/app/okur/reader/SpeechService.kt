package app.okur.reader

import app.okur.engine.tr
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import app.okur.MainActivity
import app.okur.engine.speech.SpeechState

/**
 * Keeps the app alive while it reads aloud with the screen off and shows the media notification, lock-screen controls
 * and headset buttons. The speech itself runs in [Speech]; this service is its foreground host and remote control.
 */
class SpeechService : Service() {
    private var session: MediaSession? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("Sesli okuma", "Read aloud", "Leer en voz alta"), NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "OkurSpeech").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { Speech.current?.resume() }
                override fun onPause() { Speech.current?.pause() }
                override fun onSkipToNext() { Speech.current?.skip(1) }
                override fun onSkipToPrevious() { Speech.current?.skip(-1) }
                override fun onStop() { Speech.current?.stopAll() }
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val speech = Speech.current
        when (intent?.action) {
            PLAY_PAUSE -> speech?.let { if (it.paused) it.resume() else it.pause() }
            NEXT -> speech?.skip(1)
            PREV -> speech?.skip(-1)
            STOP -> speech?.stopAll()
        }
        val s = Speech.current
        if (s == null || !s.active) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY }
        val playing = s.state == SpeechState.Speaking
        session?.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, s.title).putString(MediaMetadata.METADATA_KEY_ARTIST, tr("Sesli okuma", "Read aloud", "Leer en voz alta")).build())
        session?.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build())
        val n = notification(s, playing)
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(ID, n)
        return START_NOT_STICKY
    }

    private fun action(code: Int, icon: Int, label: String, name: String): Notification.Action =
        Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon), label,
            PendingIntent.getService(this, code, Intent(this, SpeechService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()

    private fun notification(s: Speech, playing: Boolean): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle(s.title.ifBlank { "Papyrio" }).setContentText(if (playing) tr("Sesli okunuyor", "Reading aloud", "Leyendo en voz alta") else tr("Duraklatıldı", "Paused", "En pausa"))
            .setContentIntent(open).setOngoing(playing).setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(1, android.R.drawable.ic_media_previous, tr("Önceki cümle", "Previous sentence", "Frase anterior"), PREV))
            .addAction(action(2, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, if (playing) tr("Duraklat", "Pause", "Pausar") else tr("Devam", "Resume", "Reanudar"), PLAY_PAUSE))
            .addAction(action(3, android.R.drawable.ic_media_next, tr("Sonraki cümle", "Next sentence", "Frase siguiente"), NEXT))
            .addAction(action(4, android.R.drawable.ic_menu_close_clear_cancel, tr("Kapat", "Close", "Cerrar"), STOP))
            .setStyle(Notification.MediaStyle().setMediaSession(session?.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    override fun onDestroy() { session?.release(); session = null; super.onDestroy() }

    companion object {
        const val CHANNEL = "speech"; const val ID = 4107
        const val PLAY_PAUSE = "app.okur.speech.PLAY_PAUSE"; const val NEXT = "app.okur.speech.NEXT"; const val PREV = "app.okur.speech.PREV"; const val STOP = "app.okur.speech.STOP"

        /** Starts, refreshes or stops the foreground service to match the speech state. */
        fun sync(context: Context, speech: Speech) {
            val app = context.applicationContext
            val intent = Intent(app, SpeechService::class.java)
            if (speech.state == SpeechState.Speaking || speech.state == SpeechState.Paused) {
                runCatching { if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(intent) else app.startService(intent) }
            } else app.stopService(intent)
        }
    }
}
