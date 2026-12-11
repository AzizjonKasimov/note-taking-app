package com.azizjon.notes.assistant

import android.net.Uri
import com.azizjon.notes.people.ai.AttachedPhoto
import com.azizjon.notes.people.ai.CaptureDraftStore
import com.azizjon.notes.people.ai.PhotoException
import com.azizjon.notes.people.ai.PhotoLimits
import com.azizjon.notes.people.ai.PhotoPreparer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What is being written in the Today box, held for the app rather than for the screen, since other
 * parts of the app fill it or send from it: a share from another app, a draft from the PC, a
 * keep-in-touch reminder's Ideas. The text outlives a process death in People's encrypted draft
 * store (it often names people); photos stay in memory only, already shrunk and stripped of where
 * they were taken.
 */
class AssistantComposer(
    private val scope: CoroutineScope,
    private val drafts: CaptureDraftStore,
    private val photoPreparer: PhotoPreparer,
) {
    private val _text = MutableStateFlow("")
    val text: StateFlow<String> = _text.asStateFlow()

    private val _photos = MutableStateFlow<List<AttachedPhoto>>(emptyList())
    val photos: StateFlow<List<AttachedPhoto>> = _photos.asStateFlow()

    /** Photos still being shrunk; sending waits for them. */
    private val _preparing = MutableStateFlow(0)
    val preparing: StateFlow<Int> = _preparing.asStateFlow()

    /** A line for the user about the box, such as a photo that could not be opened. */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    /** Set when something filled the box for the user, so it opens ready to type on. */
    private val _focusRequested = MutableStateFlow(false)
    val focusRequested: StateFlow<Boolean> = _focusRequested.asStateFlow()

    /** Set when something asks for the box to show: the app then shows Today. */
    private val _openRequested = MutableStateFlow(false)
    val openRequested: StateFlow<Boolean> = _openRequested.asStateFlow()

    /**
     * A message for the box to send at once, as a keep-in-touch reminder's Ideas asks (2.14): sent
     * as if typed, through the box's own checks, while what is typed in the box stays there.
     */
    private val _sendRequested = MutableStateFlow<String?>(null)
    val sendRequested: StateFlow<String?> = _sendRequested.asStateFlow()

    private var nextPhotoId = 1L
    private var saveJob: Job? = null

    init {
        scope.launch {
            val restored = withContext(Dispatchers.IO) { runCatching { drafts.read() }.getOrDefault("") }
            // Never clobber something typed while the encrypted read was running.
            if (restored.isNotBlank() && _text.value.isBlank()) _text.value = restored.take(MAX_CHARACTERS)
        }
    }

    fun setText(value: String) {
        val text = value.take(MAX_CHARACTERS)
        if (_text.value == text) return
        _text.value = text
        persist(text)
    }

    /** What another app shared: its text joins the box and its photos are attached. Nothing is sent until the user does. */
    fun receiveShare(text: String?, photos: List<Uri>) {
        text?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
        attach(photos)
        requestOpen()
    }

    fun requestOpen() {
        _openRequested.value = true
    }

    fun openHandled() {
        _openRequested.value = false
    }

    /** Sends [message] from the box on Today, which shows. */
    fun requestSend(message: String) {
        _sendRequested.value = message.take(MAX_CHARACTERS)
        requestOpen()
    }

    fun sendHandled() {
        _sendRequested.value = null
    }

    fun focused() {
        _focusRequested.value = false
    }

    fun showNotice(value: String) {
        _notice.value = value
    }

    fun clearNotice() {
        _notice.value = null
    }

    /**
     * Shrinks and attaches photos, up to the limit. [fromCamera] marks a capture this app owns,
     * which is deleted once read, so a photo of someone's card does not linger in the cache.
     */
    fun attach(uris: List<Uri>, fromCamera: Boolean = false) {
        if (uris.isEmpty()) return
        val room = PhotoLimits.MAX_PHOTOS - _photos.value.size - _preparing.value
        val accepted = uris.take(room.coerceAtLeast(0))
        if (accepted.size < uris.size) _notice.value = "A message can carry ${PhotoLimits.MAX_PHOTOS} photos, so not all of them were added."
        if (fromCamera) uris.drop(accepted.size).forEach(photoPreparer::deleteCapture)
        accepted.forEach { uri ->
            _preparing.update { it + 1 }
            scope.launch {
                try {
                    val photo = photoPreparer.prepare(uri, nextPhotoId++)
                    _photos.update { (it + photo).take(PhotoLimits.MAX_PHOTOS) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: PhotoException) {
                    _notice.value = error.message ?: UNREADABLE_PHOTO
                } catch (error: Exception) {
                    // Decoder messages are technical; the user only needs to know it failed.
                    _notice.value = UNREADABLE_PHOTO
                } finally {
                    _preparing.update { it - 1 }
                    if (fromCamera) photoPreparer.deleteCapture(uri)
                }
            }
        }
    }

    fun removePhoto(id: Long) {
        _photos.update { list -> list.filterNot { it.id == id } }
    }

    /** Where the camera app should write a photo for the box. */
    fun newCaptureUri(): Uri = photoPreparer.newCaptureUri()

    /** After a send: the box is empty again, and so is its saved draft. */
    fun clearSent() {
        _text.value = ""
        _photos.value = emptyList()
        saveJob?.cancel()
        scope.launch(Dispatchers.IO) { runCatching { drafts.clear() } }
    }

    private fun add(value: String) {
        val current = _text.value.trimEnd()
        setText(if (current.isEmpty()) value else "$current\n$value")
    }

    /**
     * Writes the unsent text to disk shortly after typing stops: each write encrypts the whole
     * draft, and a keystroke is not worth that.
     */
    private fun persist(value: String) {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(DRAFT_SAVE_DELAY_MS)
            withContext(Dispatchers.IO) { runCatching { drafts.write(value) } }
        }
    }

    companion object {
        /** The most a message may hold, as People's had; a draft from the PC is held to it too. */
        const val MAX_CHARACTERS = 4_000
        private const val DRAFT_SAVE_DELAY_MS = 400L
        private const val UNREADABLE_PHOTO = "That photo could not be opened."
    }
}
