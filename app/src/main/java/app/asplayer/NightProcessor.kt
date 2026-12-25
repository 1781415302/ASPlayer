package app.asplayer

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.MutableStateFlow

data class Sound(
    val mode: Int = 2,
    val noise: Int = 6,
    val hum: Int = 0,
    val bass: Int = 20,
    val ceiling: Int = -9,
)

object Mixer {
    val sound = MutableStateFlow(Sound())
    val sampleProgress = MutableStateFlow(0)
    val sampling = MutableStateFlow(false)
    fun clearSample() {
        sampling.value = false
        sampleProgress.value = 0
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class NightRenderers(context: Context) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink {
        val sink = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(false)
            .setAudioProcessors(arrayOf(NightProcessor()))
            .build()
        // Encoded passthrough and offload skip custom PCM processing.
        return object : ForwardingAudioSink(sink) {
            override fun getFormatSupport(format: Format): Int =
                if (format.sampleMimeType == MimeTypes.AUDIO_RAW) super.getFormatSupport(format)
                else AudioSink.SINK_FORMAT_UNSUPPORTED
            override fun supportsFormat(format: Format) = getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED
            override fun getFormatOffloadSupport(format: Format) = AudioOffloadSupport.DEFAULT_UNSUPPORTED
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class NightProcessor : BaseAudioProcessor() {
    companion object {
        init { System.loadLibrary("asplayer") }
    }
    private external fun create(rate: Int, channels: Int): Long
    private external fun destroy(ptr: Long)
    private external fun render(
        ptr: Long, input: ByteBuffer?, offset: Int, frames: Int, output: ByteBuffer,
        mode: Int, noise: Int, hum: Int, bass: Int, sample: Int, ceiling: Int,
    ): Int

    private var ptr = 0L
    private var stride = 0
    override fun onConfigure(format: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (format.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(format)
        return format
    }

    override fun onFlush() {
        onReset()
        stride = inputAudioFormat.bytesPerFrame
        if (stride > 0) ptr = create(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
    }

    override fun onReset() {
        if (ptr != 0L) destroy(ptr)
        ptr = 0
        Mixer.clearSample()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        check(inputBuffer.isDirect && inputBuffer.remaining() % stride == 0)
        val frames = inputBuffer.remaining() / stride
        val output = replaceOutputBuffer((frames + 2048) * stride)
        val s = Mixer.sound.value
        val result = render(ptr, inputBuffer, inputBuffer.position(), frames, output,
            s.mode, s.noise, s.hum, s.bass, if (Mixer.sampling.value) 1 else 0, s.ceiling)
        if (Mixer.sampling.value && Mixer.sampleProgress.value != (result ushr 24))
            Mixer.sampleProgress.value = result ushr 24
        inputBuffer.position(inputBuffer.limit())
        output.limit((result and 0xffffff) * stride)
    }

    override fun onQueueEndOfStream() {
        if (ptr == 0L) return
        val output = replaceOutputBuffer(3072 * stride)
        output.limit(render(ptr, null, 0, 0, output, 0, 0, 0, 0, 0, 0) * stride)
    }
}
