@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.waveplayer

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Фоновое воспроизведение, уведомление, экран блокировки и кнопки гарнитуры. */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val likeCmd = SessionCommand(CMD_LIKE, Bundle.EMPTY)
    private val dislikeCmd = SessionCommand(CMD_DISLIKE, Bundle.EMPTY)

    /** Кнопки в шторке и на экране блокировки: слева перечёркнутое сердечко, справа сердечко. */
    private fun buttons(liked: Boolean): List<CommandButton> = listOf(
        CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(R.drawable.ic_heart_off)
            .setDisplayName("Не нравится")
            .setSessionCommand(dislikeCmd)
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build(),
        CommandButton.Builder(if (liked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
            .setDisplayName(if (liked) "Убрать из «Мне нравится»" else "Мне нравится")
            .setSessionCommand(likeCmd)
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build(),
    )

    private fun currentLiked() = Playback.current.value?.id?.let { it in Playback.likedIds.value } == true

    private val callback = object : MediaSession.Callback {
        override fun onConnect(s: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.AcceptedResultBuilder(s)
                .setAvailableSessionCommands(
                    MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                        .add(likeCmd).add(dislikeCmd).build(),
                )
                .setMediaButtonPreferences(buttons(currentLiked()))
                .build()

        override fun onCustomCommand(
            s: MediaSession,
            controller: MediaSession.ControllerInfo,
            command: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            val t = Playback.current.value
            if (t != null) when (command.customAction) {
                CMD_LIKE -> Playback.toggleLike(t)
                CMD_DISLIKE -> {
                    Playback.dislike(t) // снимает лайк и переключает на следующий
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    override fun onCreate() {
        super.onCreate()
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, Playback.player)
            .setSessionActivity(open)
            .setCallback(callback)
            .setMediaButtonPreferences(buttons(currentLiked()))
            .build()
        // Сердечко в шторке следует за текущим треком и лайками из приложения.
        scope.launch {
            Playback.current.combine(Playback.likedIds) { t, ids -> t?.id?.let { it in ids } == true }
                .collect { liked -> session?.setMediaButtonPreferences(buttons(liked)) }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = Playback.player
        if (!p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        // Сам плеер не освобождаем: он общий для всего приложения.
        scope.cancel()
        session?.release()
        session = null
        super.onDestroy()
    }
}

private const val CMD_LIKE = "dev.waveplayer.LIKE"
private const val CMD_DISLIKE = "dev.waveplayer.DISLIKE"
