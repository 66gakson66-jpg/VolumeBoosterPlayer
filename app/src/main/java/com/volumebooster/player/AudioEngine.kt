package com.volumebooster.player

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.net.Uri
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

class AudioEngine {
    val uiFreqs = intArrayOf(32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    val eqValues = IntArray(10)
    var bassDb = 0
    var trebleDb = 0
    var reverbAmount = 0
    var gainPercent = 200

    private var player: MediaPlayer? = null
    private var loudness: LoudnessEnhancer? = null
    private var eq: Equalizer? = null
    private var bass: BassBoost? = null
    private var reverb: PresetReverb? = null

    val isPlaying: Boolean get() = player?.isPlaying == true

    fun load(context: Context, uri: Uri, onComplete: () -> Unit) {
        release()
        val mp = MediaPlayer()
        mp.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        mp.setDataSource(context, uri)
        mp.prepare()
        mp.setOnCompletionListener { onComplete() }
        player = mp

        val sid = mp.audioSessionId
        loudness = try { LoudnessEnhancer(sid) } catch (e: Exception) { null }
        eq = try { Equalizer(0, sid) } catch (e: Exception) { null }
        bass = try { BassBoost(0, sid) } catch (e: Exception) { null }
        reverb = try {
            PresetReverb(0, 0).also { it.preset = PresetReverb.PRESET_LARGEHALL }
        } catch (e: Exception) { null }
        reverb?.let { mp.attachAuxEffect(it.id) }

        loudness?.enabled = true
        eq?.enabled = true
        bass?.enabled = true
        reverb?.enabled = true
        applyAll()
    }

    fun play() { player?.start() }
    fun pause() { player?.pause() }

    fun release() {
        try { player?.release() } catch (e: Exception) { }
        player = null
        loudness?.release(); loudness = null
        eq?.release(); eq = null
        bass?.release(); bass = null
        reverb?.release(); reverb = null
    }

    fun applyAll() {
        loudness?.setTargetGain(gainMb())

        eq?.let { eqEffect ->
            val range = eqEffect.bandLevelRange
            for (b in 0 until eqEffect.numberOfBands) {
                val hz = eqEffect.getCenterFreq(b.toShort()) / 1000
                var mb = eqValues[nearestUi(hz)] * 10
                if (hz >= 4000) mb += trebleDb * 100
                mb = mb.coerceIn(range[0].toInt(), range[1].toInt())
                eqEffect.setBandLevel(b.toShort(), mb.toShort())
            }
        }

        bass?.let { bassEffect ->
            try { bassEffect.setStrength((bassDb * 1000 / 12).toShort()) } catch (e: Exception) { }
        }

        player?.setAuxEffectSendLevel(reverbAmount / 100f)
    }

    private fun gainMb(): Int {
        if (gainPercent <= 100) return 0
        return (2000 * log10(gainPercent / 100.0)).roundToInt()
    }

    private fun nearestUi(hz: Int): Int {
        var best = 0
        var bestDist = Double.MAX_VALUE
        for (i in uiFreqs.indices) {
            val d = abs(log10(hz.toDouble()) - log10(uiFreqs[i].toDouble()))
            if (d < bestDist) { bestDist = d; best = i }
        }
        return best
    }
}
