package app.spusk

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

/** Speaks Russian through the phone's text-to-speech and lowers the music meanwhile. */
class Announcer(context: Context) {

    enum class Status { STARTING, READY, NO_VOICE }

    val status = MutableStateFlow(Status.STARTING)

    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()

    private var pending: String? = null
    private var speaking = 0     // phrases that are not over yet
    private var closing = false
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext, ::onInit)

    private fun onInit(result: Int) {
        val russian = Locale.forLanguageTag("ru-RU")
        val ok = result == TextToSpeech.SUCCESS && tts.setLanguage(russian) >= TextToSpeech.LANG_AVAILABLE
        if (!ok) {
            Log.w(TAG, "no Russian voice, init=$result")
            status.value = Status.NO_VOICE
            if (synchronized(this) { closing }) tts.shutdown()
            return
        }
        tts.setAudioAttributes(attributes)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) = release()
            override fun onStop(id: String?, interrupted: Boolean) = release()
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) = release()
            private fun release() {
                audio.abandonAudioFocusRequest(focus)
                if (synchronized(this@Announcer) { --speaking <= 0 && closing }) tts.shutdown()
            }
        })
        status.value = Status.READY
        synchronized(this) { pending.also { pending = null } }?.let(::speak)
    }

    fun say(text: String) {
        synchronized(this) {
            if (status.value == Status.STARTING) {
                pending = text
                return
            }
        }
        if (status.value == Status.READY) speak(text)
    }

    private fun speak(text: String) {
        Log.i(TAG, "say: $text")
        synchronized(this) { speaking++ }
        audio.requestAudioFocus(focus)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "run")
    }

    fun close() = tts.shutdown()

    /** Lets the phrase that is being said end, then frees the voice. */
    fun closeWhenDone() {
        synchronized(this) {
            closing = true
            if (speaking > 0 || (pending != null && status.value == Status.STARTING)) return
        }
        tts.shutdown()
    }

    private companion object { const val TAG = "Announcer" }
}
