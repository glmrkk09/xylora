package com.xylora.app.party

import androidx.media3.common.Player
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * Keeps the shared player and the party in step, in both directions. The rules
 * and thresholds are simple: drift is only corrected when it is
 * real, because a seek is audible.
 *
 * Must run on the main thread, which owns the player.
 */
object PartySync {

    private const val IDLE_TICK_MS = 700L
    private const val PARTY_TICK_MS = 200L
    private const val OPEN_LIMIT_MS = 10_000L
    private const val ALIGN_TOLERANCE_MS = 80L
    private const val DRIFT_IGNORE_MS = 40L
    private const val JUMP_LIMIT_MS = 1_000L
    private const val COOLDOWN_MS = 3_000L
    private const val CATCH_UP_MS = 4_000f
    private const val MAX_NUDGE = 0.03f

    private var applying = false
    /** The song this device has lined up with the party at least once. */
    private var syncedId: String? = null
    /** Paused here only (a phone call, unplugged headphones, or a listener without control). */
    private var heldHere = false

    suspend fun run(
        player: Player,
        describe: () -> PartyTrack?,
        open: (String) -> Unit,
    ) {
        var localId: String? = player.currentMediaItem?.mediaId
        var openedSeq = -1L
        var openedId: String? = null
        var openedAt = 0L
        var appliedSeq = -1L
        var readySeq = -1L
        var cooldownUntil = 0L
        var ownSpeed: Float? = null
        var queued = emptyList<String>()

        // The music drops while anyone is talking.
        var normalVolume: Float? = null
        fun duck(on: Boolean) {
            val normal = normalVolume
            if (on && normal == null) {
                normalVolume = player.volume
                player.volume = player.volume * 0.2f
            } else if (!on && normal != null) {
                player.volume = normal
                normalVolume = null
            }
        }

        fun speed(value: Float) {
            if (abs(player.playbackParameters.speed - value) > 0.001f) player.setPlaybackSpeed(value)
        }

        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (applying) return
                when (reason) {
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS,
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> heldHere = !playWhenReady
                    Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> {
                        heldHere = !playWhenReady && PartyClient.state.value.controlsLocked
                        if (mayPublish(player) && !(playWhenReady && PartyClient.state.value.playback.waiting)) {
                            if (playWhenReady) PartyClient.play(player.currentPosition)
                            else PartyClient.pause(player.currentPosition)
                        }
                    }
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK && mayPublish(player) &&
                    oldPosition.mediaItem?.mediaId == newPosition.mediaItem?.mediaId
                ) {
                    PartyClient.seek(newPosition.positionMs)
                }
            }
        }
        player.addListener(listener)
        try {
            while (true) {
                val party = PartyClient.state.value
                val track = party.playback.track
                val current = player.currentMediaItem?.mediaId

                val now = android.os.SystemClock.elapsedRealtime()
                var pause = if (party.inParty) PARTY_TICK_MS else IDLE_TICK_MS
                duck(party.inParty && PartyVoice.speaking.value.isNotEmpty())

                // A new up-next list means the player must line up a different song.
                val ids = party.queue.items.map { it.videoId }
                if (ids != queued) {
                    queued = ids
                    com.xylora.app.playback.PlaybackControls.replan?.invoke()
                }

                if (!party.inParty) {
                    openedSeq = -1L
                    appliedSeq = -1L
                    readySeq = -1L
                    openedId = null
                    syncedId = null
                    heldHere = false
                    localId = current
                    ownSpeed?.let(::speed)
                    ownSpeed = null
                } else if (party.live) {
                    if (ownSpeed == null) ownSpeed = player.playbackParameters.speed
                    val opening = openedId != null && openedId == track?.videoId && current != openedId &&
                        now - openedAt < OPEN_LIMIT_MS
                    if (current == track?.videoId) openedAt = 0L
                    val changedHere = !opening && current != null && current != localId
                    if (!opening) localId = current
                    if (current != syncedId) syncedId = null

                    if (track == null) {
                        if (current != null && party.you?.isHost == true) {
                            describe()?.let { PartyClient.setTrack(it, player.currentPosition, player.playWhenReady) }
                        }
                    } else if (changedHere && current?.startsWith("device:") == true) {
                        openedSeq = party.playback.seq
                    } else if (changedHere && current != track.videoId && !party.controlsLocked) {
                        describe()?.let {
                            openedSeq = party.playback.seq + 1
                            PartyClient.setTrack(it, 0L, true)
                            val left = party.queue.items.filter { queuedSong -> queuedSong.videoId != it.videoId }
                            if (left.size != party.queue.items.size) PartyClient.updateQueue(left)
                        }
                    } else if (current != track.videoId) {
                        if (!opening && openedSeq < party.playback.seq) {
                            openedId = track.videoId
                            openedAt = now
                            openedSeq = party.playback.seq
                            open(track.videoId)
                        }
                    } else {
                        val playback = party.playback
                        val want = PartyClient.positionMs()
                        val ready = player.playbackState == Player.STATE_READY
                        if (playback.waiting) {
                            applying = true
                            player.playWhenReady = false
                            speed(1f)
                            if (abs(player.currentPosition - playback.positionMs) > ALIGN_TOLERANCE_MS) {
                                player.seekTo(playback.positionMs)
                            } else if (ready && readySeq != playback.seq) {
                                readySeq = playback.seq
                                PartyClient.ready(playback.seq)
                            }
                            applying = false
                            syncedId = current
                        } else if (want != null) {
                            val waitMs = PartyClient.untilStartMs()
                            val playing = playback.isPlaying && waitMs == 0L
                            val drift = player.currentPosition - want
                            val newControl = playback.seq != appliedSeq
                            applying = true
                            if (!heldHere && player.playWhenReady != playing) player.playWhenReady = playing
                            if (newControl && abs(drift) > ALIGN_TOLERANCE_MS) {
                                player.seekTo(want)
                                cooldownUntil = now + COOLDOWN_MS
                                speed(1f)
                            } else if (!playing || !ready) {
                                speed(1f)
                            } else if (abs(drift) > JUMP_LIMIT_MS) {
                                if (now >= cooldownUntil) {
                                    player.seekTo(want)
                                    cooldownUntil = now + COOLDOWN_MS
                                }
                                speed(1f)
                            } else if (abs(drift) > DRIFT_IGNORE_MS) {
                                speed(1f - (drift / CATCH_UP_MS).coerceIn(-MAX_NUDGE, MAX_NUDGE))
                            } else {
                                speed(1f)
                            }
                            applying = false
                            appliedSeq = playback.seq
                            syncedId = current
                            if (waitMs in 1L until pause) pause = waitMs
                        }
                    }
                } else {
                    speed(ownSpeed ?: 1f)
                }
                delay(pause)
            }
        } finally {
            duck(false)
            ownSpeed?.let(::speed)
            applying = false
            player.removeListener(listener)
        }
    }

    /** Only a deliberate action on the song the party is already on is shared. */
    private fun mayPublish(player: Player): Boolean {
        val party = PartyClient.state.value
        return !applying && party.live && !party.controlsLocked &&
            syncedId != null && syncedId == player.currentMediaItem?.mediaId &&
            party.playback.track?.videoId == syncedId
    }
}
