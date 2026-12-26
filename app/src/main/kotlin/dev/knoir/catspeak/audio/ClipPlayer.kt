package dev.knoir.catspeak.audio

import android.media.MediaPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

class ClipPlayer {
    private var mediaPlayer: MediaPlayer? = null
    private val _playingClipId = MutableStateFlow<String?>(null)
    val playingClipId: StateFlow<String?> = _playingClipId.asStateFlow()

    fun togglePlay(clipId: String, filePath: String) {
        if (_playingClipId.value == clipId) {
            stop()
            return
        }
        stop()
        val file = File(filePath)
        if (!file.exists()) return
        runCatching {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    _playingClipId.value = null
                    release()
                    if (mediaPlayer === this) mediaPlayer = null
                }
                prepare()
                start()
            }
            mediaPlayer = mp
            _playingClipId.value = clipId
        }.onFailure {
            _playingClipId.value = null
        }
    }

    fun stop() {
        mediaPlayer?.let { mp ->
            runCatching {
                if (mp.isPlaying) mp.stop()
                mp.release()
            }
        }
        mediaPlayer = null
        _playingClipId.value = null
    }
}
