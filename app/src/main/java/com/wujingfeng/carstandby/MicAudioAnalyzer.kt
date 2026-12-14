package com.wujingfeng.carstandby

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 实时麦克风拾音频谱分析引擎（专为“日常波柱在底部律动、少量大声主频波峰向上穿透时间字体”调校）：
 * - 平时正常音量集中在 0.15~0.56 区间（在时间下方稳健律动）；
 * - 遇到重低音鼓点、高亢人声或较大音量瞬态峰值时，主频那几根波柱会突破 0.62~1.00 冲入上方时间字体内部！
 */
class MicAudioAnalyzer(
    private val context: Context,
    val bandCount: Int = 36,
    private val onSpectrumFrame: (bands: FloatArray) -> Unit
) {

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val FFT_SIZE = 512
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var running = false
    private var workerThread: Thread? = null

    private val hannWindow = FloatArray(FFT_SIZE) { i ->
        (0.5 * (1.0 - cos(2.0 * Math.PI * i / (FFT_SIZE - 1)))).toFloat()
    }

    private val bandStartBin = IntArray(bandCount)
    private val bandEndBin = IntArray(bandCount)

    init {
        val minFreq = 60.0
        val maxFreq = 6800.0
        val binHz = SAMPLE_RATE.toDouble() / FFT_SIZE.toDouble()
        var prevEnd = 1
        for (b in 0 until bandCount) {
            val t0 = b.toDouble() / bandCount.toDouble()
            val t1 = (b + 1).toDouble() / bandCount.toDouble()
            val f0 = minFreq * (maxFreq / minFreq).pow(t0)
            val f1 = minFreq * (maxFreq / minFreq).pow(t1)
            val sBin = max(prevEnd, (f0 / binHz).toInt().coerceIn(2, FFT_SIZE / 2 - 2))
            val eBin = max(sBin, (f1 / binHz).toInt().coerceIn(sBin, FFT_SIZE / 2 - 1))
            bandStartBin[b] = sBin
            bandEndBin[b] = eBin
            prevEnd = (eBin + 1).coerceAtMost(FFT_SIZE / 2 - 1)
        }
    }

    fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    @Synchronized
    fun start(): Boolean {
        if (running) return true
        if (!hasMicPermission()) return false

        running = true
        val thread = Thread({
            captureLoop()
        }, "CarStandBy-MicFFT").apply {
            isDaemon = true
        }
        workerThread = thread
        thread.start()
        return true
    }

    @Synchronized
    fun stop() {
        running = false
        workerThread?.interrupt()
        workerThread = null
    }

    private fun captureLoop() {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            running = false
            return
        }
        val bufferSizeInBytes = max(minBuf, FFT_SIZE * 4)

        var recorder: AudioRecord? = null
        try {
            recorder = createAudioRecordSafely(bufferSizeInBytes)
            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder?.release()
                running = false
                return
            }

            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                recorder.release()
                running = false
                return
            }

            val pcmBuf = ShortArray(FFT_SIZE)
            val real = FloatArray(FFT_SIZE)
            val imag = FloatArray(FFT_SIZE)
            val rawBands = FloatArray(bandCount)
            val shapedBands = FloatArray(bandCount)

            var adaptiveFloor = 0.004f
            // 慢速追踪稳态包络基准，让瞬时大声鼓点/强音能显著突出于平均音量，形成“少量高波柱冲顶穿透”
            var steadyRef = 0.035f

            while (running && !Thread.currentThread().isInterrupted) {
                val readCount = recorder.read(pcmBuf, 0, FFT_SIZE)
                if (readCount <= 0) {
                    Thread.sleep(16L)
                    continue
                }

                var mean = 0f
                for (i in 0 until readCount) {
                    mean += pcmBuf[i] / 32768f
                }
                mean /= readCount.toFloat()

                var rmsAcc = 0f
                for (i in 0 until FFT_SIZE) {
                    val sample = if (i < readCount) (pcmBuf[i] / 32768f - mean) else 0f
                    rmsAcc += sample * sample
                    real[i] = sample * hannWindow[i]
                    imag[i] = 0f
                }
                val rms = sqrt(rmsAcc / FFT_SIZE.toFloat())

                adaptiveFloor = if (rms < adaptiveFloor * 1.35f) {
                    adaptiveFloor * 0.90f + rms * 0.10f
                } else {
                    (adaptiveFloor * 0.997f + rms * 0.003f).coerceAtMost(0.024f)
                }

                fftRadix2(real, imag)

                var frameMax = 0f
                var frameSum = 0f
                for (b in 0 until bandCount) {
                    val s = bandStartBin[b]
                    val e = bandEndBin[b]
                    var peakBinMag = 0f
                    var sumMag = 0f
                    var count = 0
                    for (bin in s..e) {
                        val re = real[bin]
                        val im = imag[bin]
                        val mag = sqrt(re * re + im * im) / (FFT_SIZE * 0.25f)
                        if (mag > peakBinMag) peakBinMag = mag
                        sumMag += mag
                        count++
                    }
                    val avgMag = if (count > 0) sumMag / count else 0f
                    // 混合频段峰值与均值，保留单个音符/鼓点的尖锐突出感
                    val combined = avgMag * 0.45f + peakBinMag * 0.55f
                    val tiltBoost = 1.0f + (b.toFloat() / bandCount.toFloat()) * 2.0f
                    val boosted = combined * tiltBoost
                    rawBands[b] = boosted
                    frameSum += boosted
                    if (boosted > frameMax) frameMax = boosted
                }

                val noiseGate = (adaptiveFloor * 1.48f).coerceAtLeast(0.0024f)
                val netMax = (frameMax - noiseGate).coerceAtLeast(0f)

                // steadyRef 温和跟随中强音量，不会瞬间把瞬态大声波峰压平
                steadyRef = if (netMax > steadyRef) {
                    steadyRef * 0.84f + netMax * 0.16f
                } else {
                    max(0.022f, steadyRef * 0.988f)
                }

                val frameMean = (frameSum / bandCount.toFloat() - noiseGate).coerceAtLeast(0.001f)

                for (b in 0 until bandCount) {
                    val gated = (rawBands[b] - noiseGate).coerceAtLeast(0f)
                    val ratio = gated / (steadyRef * 1.25f)

                    // 判断是否为当前帧显著突出的主频波峰（只让少数最强的主频柱冲高穿透字体，其余保持在底部齐整跳动）
                    val prominence = (gated / (frameMean * 2.1f)).coerceIn(0.65f, 1.45f)
                    val baseLevel = ratio.pow(0.78f) * 0.60f * prominence

                    // 当绝对响度较大且该频段处于主峰时，赋予额外冲顶穿透增益
                    val loudSurge = if (gated > 0.032f && ratio > 0.82f && gated >= netMax * 0.68f) {
                        ((ratio - 0.82f) * 0.55f).coerceAtMost(0.42f)
                    } else {
                        0f
                    }
                    rawBands[b] = (baseLevel + loudSurge).coerceIn(0f, 1f)
                }

                // 极轻度邻域过渡：既保持波纹丝滑，又不把单根高耸波峰摊平成一整堵墙
                for (b in 0 until bandCount) {
                    val left = rawBands[(b - 1).coerceAtLeast(0)]
                    val mid = rawBands[b]
                    val right = rawBands[(b + 1).coerceAtMost(bandCount - 1)]
                    shapedBands[b] = max(mid * 0.92f, left * 0.16f + mid * 0.68f + right * 0.16f)
                        .coerceIn(0f, 1f)
                }

                val snapshot = shapedBands.copyOf()
                mainHandler.post {
                    if (running) {
                        onSpectrumFrame(snapshot)
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            try {
                if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    recorder.stop()
                }
            } catch (_: Throwable) {
            }
            try {
                recorder?.release()
            } catch (_: Throwable) {
            }
            running = false
        }
    }

    private fun createAudioRecordSafely(bufferSizeInBytes: Int): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        )
        for (src in sources) {
            try {
                val rec = AudioRecord(
                    src,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSizeInBytes
                )
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    return rec
                }
                rec.release()
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun fftRadix2(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 0 until n) {
            if (i < j) {
                val tr = real[i]
                real[i] = real[j]
                real[j] = tr
                val ti = imag[i]
                imag[i] = imag[j]
                imag[j] = ti
            }
            var m = n shr 1
            while (m >= 1 && j >= m) {
                j -= m
                m = m shr 1
            }
            j += m
        }

        var len = 2
        while (len <= n) {
            val halfLen = len shr 1
            val angle = -2.0 * Math.PI / len.toDouble()
            val wLenR = cos(angle).toFloat()
            val wLenI = sin(angle).toFloat()
            var i = 0
            while (i < n) {
                var wR = 1f
                var wI = 0f
                for (k in 0 until halfLen) {
                    val evenIdx = i + k
                    val oddIdx = evenIdx + halfLen
                    val uR = real[evenIdx]
                    val uI = imag[evenIdx]
                    val vR = real[oddIdx] * wR - imag[oddIdx] * wI
                    val vI = real[oddIdx] * wI + imag[oddIdx] * wR

                    real[evenIdx] = uR + vR
                    imag[evenIdx] = uI + vI
                    real[oddIdx] = uR - vR
                    imag[oddIdx] = uI - vI

                    val nextWR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextWR
                }
                i += len
            }
            len = len shl 1
        }
    }
}
