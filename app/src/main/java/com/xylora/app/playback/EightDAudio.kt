package com.xylora.app.playback

import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sign
import kotlin.math.tanh

enum class EightDMode(
    val label: String,
    val summary: String,
    val sweepSeconds: Float,
    val depth: Float,
    val reverbSend: Float,
    val feedback: Float,
    val behind: Float,
    val bassHold: Float = 0f,
    val split: Float = 0f,
    val elevation: Float = 0f,
    val speed: Float = 1f,
    /** Low-pass for a faded, old-recording tone. 0 leaves the highs open. */
    val toneHz: Float = 0f,
    /** Slow pitch wobble, like a worn tape or a warped record (1 = strongest). */
    val wow: Float = 0f,
    /** Soft tape-style saturation. */
    val warmth: Float = 0f,
    /** Record crackle and a little hiss. */
    val crackle: Float = 0f,
    /** Echo that bounces between the ears. */
    val echo: Float = 0f,
    val echoSeconds: Float = 0.33f
) {
    CLASSIC("Classic 8D", "Smooth full circle", 8f, 0.95f, 0.045f, 0.80f, 1f),
    BASS_LOCK("Bass Lock", "Bass centred, rest orbits", 9f, 0.95f, 0.035f, 0.78f, 1f, bassHold = 1f),
    SLOWED("Slowed + Reverb", "Dreamy, lower and slower", 14f, 0.90f, 0.065f, 0.86f, 1f, speed = 0.85f),
    ELEVATION("3D Dome", "Rises and dips as it circles", 10f, 0.92f, 0.050f, 0.82f, 0.8f, elevation = 1f),
    SIXTEEN("16D", "Fast, layered, strong echo", 4.5f, 0.95f, 0.060f, 0.84f, 0.6f, split = 1f),
    CASSETTE("Cassette Memory", "16D, warm worn-out tape", 9f, 0.93f, 0.055f, 0.85f, 0.7f, split = 1f, speed = 0.94f,
        toneHz = 5_500f, wow = 0.8f, warmth = 0.8f, crackle = 0.15f, echo = 0.14f, echoSeconds = 0.31f),
    VINYL("Vinyl Daydream", "16D, soft crackle and haze", 12f, 0.92f, 0.065f, 0.87f, 0.8f, split = 1f, speed = 0.92f,
        toneHz = 7_000f, wow = 0.35f, warmth = 0.45f, crackle = 1f, echo = 0.18f, echoSeconds = 0.38f),
    MIDNIGHT("Midnight Echo", "16D, floating in a long dream", 16f, 0.95f, 0.060f, 0.89f, 1f, split = 1f, speed = 0.88f,
        toneHz = 4_500f, wow = 0.5f, warmth = 0.3f, echo = 0.34f, echoSeconds = 0.47f)
}

object EightDAudio {
    private var modeState by mutableStateOf(EightDMode.CLASSIC)

    @Volatile
    var current = EightDMode.CLASSIC
        private set

    val mode: EightDMode get() = modeState

    fun select(mode: EightDMode) {
        modeState = mode
        current = mode
    }

    private var state by mutableStateOf(false)

    @Volatile
    var enabled = false
        private set

    val on: Boolean get() = state

    fun toggle() {
        state = !state
        enabled = state
    }
}

@OptIn(UnstableApi::class)
class EightDAudioProcessor : BaseAudioProcessor() {

    private var phase = 0.0
    private var heightPhase = 0.0
    private var mix = 0f
    private var depth = 0f
    private var send = 0f
    private var feedback = 0f
    private var behind = 0f
    private var bassHold = 0f
    private var split = 0f
    private var elevation = 0f
    private var bassStage = 0f
    private var bass = 0f
    private var muffledLeft = 0f
    private var muffledRight = 0f
    private var leftEar: Delay? = null
    private var rightEar: Delay? = null
    private var leftRoom: Room? = null
    private var rightRoom: Room? = null
    private var tone = 1f
    private var wow = 0f
    private var warmth = 0f
    private var crackle = 0f
    private var echo = 0f
    private var wowPhase = 0.0
    private var flutterPhase = 0.0
    private var wowLeft: Delay? = null
    private var wowRight: Delay? = null
    private var echoLeft: Delay? = null
    private var echoRight: Delay? = null
    private var echoTailLeft = 0f
    private var echoTailRight = 0f
    private var toneLeft = 0f
    private var toneRight = 0f
    private var pop = 0f
    private var popSide = 0.5f
    private var noise = 0x2545F491
    private var dirty = false

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount !in 1..2) {
            return AudioFormat.NOT_SET
        }
        return AudioFormat(inputAudioFormat.sampleRate, 2, C.ENCODING_PCM_16BIT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val channels = inputAudioFormat.channelCount
        val frames = inputBuffer.remaining() / (channels * 2)
        if (frames == 0) return
        val output = replaceOutputBuffer(frames * 4)
        val rate = inputAudioFormat.sampleRate
        val mode = EightDAudio.current
        val phaseStep = 2.0 * PI / (rate * mode.sweepSeconds)
        val glide = 1f / (rate * GLIDE_SECONDS)
        val bassCoefficient = smoothing(BASS_HZ, rate)
        val muffleCoefficient = smoothing(MUFFLE_HZ, rate)
        val maxDelay = rate * EAR_DELAY_SECONDS
        val mixStep = 1f / (rate * FADE_SECONDS)
        val toneTarget = toneFor(mode, rate)
        val echoDelay = rate * mode.echoSeconds
        val target = if (EightDAudio.enabled) 1f else 0f

        repeat(frames) {
            val left = inputBuffer.short
            val right = if (channels == 2) inputBuffer.short else left

            if (mix == 0f && target == 0f) {
                output.putShort(left)
                output.putShort(right)
                adopt(mode)
                if (dirty) clearMemory()
            } else {
                mix = if (mix < target) minOf(target, mix + mixStep) else maxOf(target, mix - mixStep)
                depth += (mode.depth - depth) * glide
                send += (mode.reverbSend - send) * glide
                feedback += (mode.feedback - feedback) * glide
                behind += (mode.behind - behind) * glide
                bassHold += (mode.bassHold - bassHold) * glide
                split += (mode.split - split) * glide
                elevation += (mode.elevation - elevation) * glide
                tone += (toneTarget - tone) * glide
                wow += (mode.wow - wow) * glide
                warmth += (mode.warmth - warmth) * glide
                crackle += (mode.crackle - crackle) * glide
                echo += (mode.echo - echo) * glide

                val position = sin(phase).toFloat() * depth
                val angle = (position + 1.0) * PI / 4.0
                val gainLeft = cos(angle).toFloat()
                val gainRight = sin(angle).toFloat()

                val mono = (left + right) * 0.5f
                bassStage = quiet(bassStage + (mono - bassStage) * bassCoefficient)
                bass = quiet(bass + (bassStage - bass) * bassCoefficient)
                val treble = mono - bass
                val free = bass * (1f - bassHold)
                val movingLeft = treble * gainLeft + free * (gainLeft + (gainRight - gainLeft) * split)
                val movingRight = treble * gainRight + free * (gainRight + (gainLeft - gainRight) * split)
                var earLeft = leftEar?.process(movingLeft, maxOf(0f, position) * maxDelay) ?: movingLeft
                var earRight = rightEar?.process(movingRight, maxOf(0f, -position) * maxDelay) ?: movingRight

                muffledLeft = quiet(muffledLeft + (earLeft - muffledLeft) * muffleCoefficient)
                muffledRight = quiet(muffledRight + (earRight - muffledRight) * muffleCoefficient)
                val rear = maxOf(0.0, -cos(phase)).toFloat() * behind
                val lift = sin(heightPhase).toFloat() * elevation
                val below = maxOf(0f, -lift) * DOME_DARKEN
                val above = maxOf(0f, lift) * DOME_BRIGHTEN
                val open = (1f - rear * REAR_MUFFLE) * (1f - below)
                val muffleLeft = 1f - open * (1f - maxOf(0f, position) * HEAD_SHADOW)
                val muffleRight = 1f - open * (1f - maxOf(0f, -position) * HEAD_SHADOW)
                val airLeft = (earLeft - muffledLeft) * above
                val airRight = (earRight - muffledRight) * above
                earLeft += (muffledLeft - earLeft) * muffleLeft + airLeft
                earRight += (muffledRight - earRight) * muffleRight + airRight

                val fade = (1f - REAR_FADE * rear) * DIRECT
                val anchored = bass * bassHold * CENTRE * DIRECT
                val feed = mono * send
                val tailLeft = leftRoom?.process(feed, feedback) ?: 0f
                val tailRight = rightRoom?.process(feed, feedback) ?: 0f

                var wetLeft = earLeft * fade + anchored + tailLeft
                var wetRight = earRight * fade + anchored + tailRight

                // Ping-pong echo: each repeat crosses to the other ear, softer each time.
                val tapLeft = echoLeft?.process(mono * ECHO_INPUT + echoTailRight * ECHO_FEEDBACK, echoDelay) ?: 0f
                val tapRight = echoRight?.process(echoTailLeft * ECHO_FEEDBACK, echoDelay) ?: 0f
                echoTailLeft = quiet(tapLeft)
                echoTailRight = quiet(tapRight)
                wetLeft += tapLeft * echo
                wetRight += tapRight * echo

                // Wow and flutter: a gently moving delay bends the pitch.
                val drift = (1.0 + sin(wowPhase) + FLUTTER_SHARE * (1.0 + sin(flutterPhase))).toFloat()
                val wowDelay = drift * wow * rate * WOW_SECONDS
                wetLeft = wowLeft?.process(wetLeft, wowDelay) ?: wetLeft
                wetRight = wowRight?.process(wetRight, wowDelay) ?: wetRight

                toneLeft = quiet(toneLeft + (wetLeft - toneLeft) * tone)
                toneRight = quiet(toneRight + (wetRight - toneRight) * tone)
                wetLeft = warm(toneLeft, warmth)
                wetRight = warm(toneRight, warmth)

                // Crackle goes on after the tone filter so the pops stay crisp.
                if (random() < POPS_PER_SECOND / rate) {
                    pop = (random() - 0.5f) * POP_LEVEL
                    popSide = random()
                }
                val hiss = (random() - 0.5f) * HISS_LEVEL
                wetLeft += (pop * (1f - popSide) + hiss) * crackle
                wetRight += (pop * popSide + hiss) * crackle
                pop = quiet(pop * POP_DECAY)

                output.putShort(limit(left + (wetLeft - left) * mix))
                output.putShort(limit(right + (wetRight - right) * mix))

                wowPhase = (wowPhase + 2.0 * PI * WOW_HZ / rate) % (2.0 * PI)
                flutterPhase = (flutterPhase + 2.0 * PI * FLUTTER_HZ / rate) % (2.0 * PI)
                phase = (phase + phaseStep) % (2.0 * PI)
                heightPhase = (heightPhase + phaseStep * HEIGHT_RATIO) % (2.0 * PI)
                dirty = true
            }
        }
        output.flip()
    }

    override fun onFlush() {
        val rate = inputAudioFormat.sampleRate
        if (rate <= 0) return
        val length = (rate * EAR_DELAY_SECONDS).toInt() + 2
        leftEar = Delay(length)
        rightEar = Delay(length)
        leftRoom = Room(rate, 0)
        rightRoom = Room(rate, STEREO_SPREAD)
        val wowLength = (rate * WOW_SECONDS * (2f + 2f * FLUTTER_SHARE.toFloat())).toInt() + 3
        wowLeft = Delay(wowLength)
        wowRight = Delay(wowLength)
        val echoLength = (rate * EightDMode.entries.maxOf { it.echoSeconds }).toInt() + 2
        echoLeft = Delay(echoLength)
        echoRight = Delay(echoLength)
        clearMemory()
    }

    override fun onReset() {
        phase = 0.0
        heightPhase = 0.0
        mix = 0f
        leftEar = null
        rightEar = null
        leftRoom = null
        rightRoom = null
        wowLeft = null
        wowRight = null
        echoLeft = null
        echoRight = null
        wowPhase = 0.0
        flutterPhase = 0.0
        dirty = false
    }

    private fun adopt(mode: EightDMode) {
        phase = 0.0
        heightPhase = 0.0
        depth = mode.depth
        send = mode.reverbSend
        feedback = mode.feedback
        behind = mode.behind
        bassHold = mode.bassHold
        split = mode.split
        elevation = mode.elevation
        tone = toneFor(mode, inputAudioFormat.sampleRate)
        wow = mode.wow
        warmth = mode.warmth
        crackle = mode.crackle
        echo = mode.echo
    }

    private fun clearMemory() {
        leftEar?.clear()
        rightEar?.clear()
        leftRoom?.clear()
        rightRoom?.clear()
        bassStage = 0f
        bass = 0f
        muffledLeft = 0f
        muffledRight = 0f
        wowLeft?.clear()
        wowRight?.clear()
        echoLeft?.clear()
        echoRight?.clear()
        echoTailLeft = 0f
        echoTailRight = 0f
        toneLeft = 0f
        toneRight = 0f
        pop = 0f
        dirty = false
    }

    private fun smoothing(cutoff: Double, rate: Int): Float =
        (1.0 - exp(-2.0 * PI * cutoff / rate)).toFloat()

    private fun toneFor(mode: EightDMode, rate: Int): Float =
        if (mode.toneHz > 0f) smoothing(mode.toneHz.toDouble(), rate) else 1f

    private fun warm(sample: Float, amount: Float): Float {
        if (amount < 0.001f) return sample
        val saturated = FULL_SCALE * tanh(sample / FULL_SCALE * DRIVE) / DRIVE
        return sample + (saturated - sample) * amount
    }

    /** Cheap xorshift noise in 0..1, safe to call on the audio thread. */
    private fun random(): Float {
        noise = noise xor (noise shl 13)
        noise = noise xor (noise ushr 17)
        noise = noise xor (noise shl 5)
        return (noise ushr 8) / 16_777_216f
    }

    private fun limit(sample: Float): Short {
        val level = abs(sample)
        if (level <= KNEE) return sample.roundToInt().toShort()
        val room = CEILING - KNEE
        return (sign(sample) * (KNEE + room * tanh((level - KNEE) / room))).roundToInt().toShort()
    }

    private class Delay(size: Int) {
        private val buffer = FloatArray(size)
        private var index = 0

        fun process(input: Float, samples: Float): Float {
            buffer[index] = input
            val whole = samples.toInt()
            val part = samples - whole
            val near = buffer[(index - whole + buffer.size) % buffer.size]
            val far = buffer[(index - whole - 1 + buffer.size) % buffer.size]
            if (++index == buffer.size) index = 0
            return near + (far - near) * part
        }

        fun clear() = buffer.fill(0f)
    }

    private class Room(rate: Int, spread: Int) {
        private val combs = COMB_TUNING.map { Comb(scaled(it + spread, rate)) }.toTypedArray()
        private val passes = ALLPASS_TUNING.map { AllPass(scaled(it + spread, rate)) }.toTypedArray()

        fun process(input: Float, feedback: Float): Float {
            var out = 0f
            for (comb in combs) out += comb.process(input, feedback)
            for (pass in passes) out = pass.process(out)
            return out
        }

        fun clear() {
            for (comb in combs) comb.clear()
            for (pass in passes) pass.clear()
        }

        private fun scaled(length: Int, rate: Int) = maxOf(1, (length.toLong() * rate / TUNING_RATE).toInt())
    }

    private class Comb(size: Int) {
        private val buffer = FloatArray(size)
        private var index = 0
        private var store = 0f

        fun process(input: Float, feedback: Float): Float {
            val out = buffer[index]
            store = quiet(out * (1f - DAMPING) + store * DAMPING)
            buffer[index] = input + store * feedback
            if (++index == buffer.size) index = 0
            return out
        }

        fun clear() {
            buffer.fill(0f)
            store = 0f
        }
    }

    private class AllPass(size: Int) {
        private val buffer = FloatArray(size)
        private var index = 0

        fun process(input: Float): Float {
            val delayed = buffer[index]
            buffer[index] = quiet(input + delayed * 0.5f)
            if (++index == buffer.size) index = 0
            return delayed - input
        }

        fun clear() = buffer.fill(0f)
    }

    private companion object {
        val COMB_TUNING = listOf(1116, 1188, 1277, 1356)
        val ALLPASS_TUNING = listOf(556, 441)
        const val TUNING_RATE = 44_100
        const val STEREO_SPREAD = 23
        const val DAMPING = 0.3f
        const val DIRECT = 0.8f
        const val KNEE = 26_000f
        const val CEILING = 32_767f
        const val FADE_SECONDS = 0.15f
        const val GLIDE_SECONDS = 0.25f
        const val EAR_DELAY_SECONDS = 0.00065f
        const val BASS_HZ = 200.0
        const val MUFFLE_HZ = 2_200.0
        const val HEAD_SHADOW = 0.55f
        const val REAR_MUFFLE = 0.7f
        const val REAR_FADE = 0.15f
        const val DOME_DARKEN = 0.7f
        const val DOME_BRIGHTEN = 0.6f
        const val HEIGHT_RATIO = 1.5
        const val CENTRE = 0.7071f
        const val ECHO_INPUT = 0.7f
        const val ECHO_FEEDBACK = 0.45f
        const val WOW_SECONDS = 0.0022f
        const val WOW_HZ = 0.55
        const val FLUTTER_HZ = 6.3
        const val FLUTTER_SHARE = 0.04
        const val FULL_SCALE = 32_768f
        const val DRIVE = 1.5f
        const val POPS_PER_SECOND = 7f
        const val POP_LEVEL = 4_000f
        const val POP_DECAY = 0.72f
        const val HISS_LEVEL = 90f

        fun quiet(value: Float) = if (abs(value) < 1e-9f) 0f else value
    }
}
