package com.filex.app.core.recorder

import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.MPGLib
import java.io.Closeable

/**
 * Pure-Java LAME (jump3r) MP3 encoder for 16-bit PCM. Ported from the old Files app.
 */
class Mp3Encoder(
    sampleRate: Int = 44100,
    bitrateKbps: Int = 128,
    private val channels: Int = 1,
) : Closeable {

    private val lame = Lame()
    private val gfp: LameGlobalFlags
    private var closed = false

    init {
        require(channels == 1 || channels == 2) { "Only mono or stereo audio can be encoded (got $channels channels)" }
        require(sampleRate > 0) { "Invalid sample rate: $sampleRate" }
        val ga = GainAnalysis()
        val bs = BitStream()
        val p = Presets()
        val qupvt = QuantizePVT()
        val qu = Quantize()
        val vbr = VBRTag()
        val ver = Version()
        val id3 = ID3Tag()
        val mpg = MPGLib()
        val rv = Reservoir()
        val tak = Takehiro()

        lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        p.setModules(lame)
        qu.setModules(bs, rv, qupvt, tak)
        qupvt.setModules(tak, rv, lame.enc.psy)
        rv.setModules(bs)
        tak.setModules(qupvt)
        vbr.setModules(lame, bs, ver)

        gfp = lame.lame_init()
        gfp.num_channels = channels
        gfp.in_samplerate = sampleRate
        gfp.out_samplerate = nearestMpegRate(sampleRate)
        gfp.brate = bitrateKbps
        gfp.mode = if (channels == 2) MPEGMode.JOINT_STEREO else MPEGMode.MONO
        gfp.quality = 5
        gfp.bWriteVbrTag = false
        gfp.write_id3tag_automatic = false
        val initRes = lame.lame_init_params(gfp)
        require(initRes >= 0) { "lame_init_params failed: $initRes" }
    }

    private var left = IntArray(0)
    private var right = IntArray(0)

    /** [count] = number of shorts in [pcm] (interleaved L/R when stereo). Returns MP3 bytes written to [outBuf]. */
    fun encode(pcm: ShortArray, count: Int, outBuf: ByteArray): Int {
        if (closed || count <= 0) return 0
        val frames = minOf(count, pcm.size) / channels
        if (frames <= 0) return 0
        if (left.size < frames) { left = IntArray(frames); right = IntArray(frames) }
        if (channels == 2) {
            for (i in 0 until frames) { left[i] = pcm[2 * i].toInt() shl 16; right[i] = pcm[2 * i + 1].toInt() shl 16 }
        } else {
            for (i in 0 until frames) { val v = pcm[i].toInt() shl 16; left[i] = v; right[i] = v }
        }
        return lame.lame_encode_buffer_int(gfp, left, right, frames, outBuf, 0, outBuf.size)
    }

    private fun nearestMpegRate(rate: Int): Int =
        intArrayOf(8000, 11025, 12000, 16000, 22050, 24000, 32000, 44100, 48000).minByOrNull { Math.abs(it - rate) } ?: 44100

    fun flush(outBuf: ByteArray): Int {
        if (closed) return 0
        return lame.lame_encode_flush(gfp, outBuf, 0, outBuf.size)
    }

    override fun close() {
        if (!closed) {
            closed = true
            runCatching { lame.lame_close(gfp) }
        }
    }
}
