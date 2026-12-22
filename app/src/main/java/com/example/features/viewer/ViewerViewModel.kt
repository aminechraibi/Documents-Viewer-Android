package com.example.features.viewer

import android.app.Application
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.core.database.DocumentLibraryRepository
import com.example.core.model.BookmarkEntry
import com.example.core.model.DocumentFormat
import com.example.core.model.ReadingPosition
import com.example.core.model.UserPreferences
import com.example.core.rendering.DocumentSession
import com.example.core.rendering.DocumentTypeDetector
import com.example.core.rendering.OfficeDocumentSession
import com.example.core.rendering.RendererRegistry
import com.example.core.rendering.SpeakerNotesResult
import com.example.core.rendering.UnsupportedDocumentSession
import com.example.core.security.UriSecurityValidator
import com.example.core.storage.InsufficientStorageException
import com.example.core.storage.SafDocumentHelper
import com.example.core.storage.UserPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ViewerContentState {
    data class Loading(val fileNameHint: String) : ViewerContentState
    data class Ready(val session: DocumentSession) : ViewerContentState
    data class Error(
        val title: String,
        val message: String,
        val isPermissionError: Boolean = false
    ) : ViewerContentState
}

data class ViewerUiState(
    val contentState: ViewerContentState = ViewerContentState.Loading("Document"),
    val readingPosition: ReadingPosition = ReadingPosition(),
    val isFavorite: Boolean = false,
    val bookmarks: List<BookmarkEntry> = emptyList(),
    val isFullscreen: Boolean = false,
    val keepScreenAwake: Boolean = false,
    val speakerNotesEnabled: Boolean = false,
    val speakerNotesFontSizeSp: Int = 15,
    val speakerNotesResult: SpeakerNotesResult? = null,
    val isLoadingNotes: Boolean = false,
    val preferences: UserPreferences = UserPreferences(),
    val snackbarMessage: String? = null
)

class ViewerViewModel(
    private val application: Application,
    private val typeDetector: DocumentTypeDetector,
    private val safHelper: SafDocumentHelper,
    private val rendererRegistry: RendererRegistry,
    private val libraryRepository: DocumentLibraryRepository,
    private val preferencesRepository: UserPreferencesRepository
) : ViewModel() {

    private val contentState = MutableStateFlow<ViewerContentState>(ViewerContentState.Loading("Document"))
    private val readingPosition = MutableStateFlow(ReadingPosition())
    private val isFavorite = MutableStateFlow(false)
    private val bookmarks = MutableStateFlow<List<BookmarkEntry>>(emptyList())
    private val isFullscreen = MutableStateFlow(false)
    private val keepScreenAwake = MutableStateFlow(false)
    private val speakerNotesEnabled = MutableStateFlow(false)
    private val speakerNotesFontSizeSp = MutableStateFlow(15)
    private val speakerNotesResult = MutableStateFlow<SpeakerNotesResult?>(null)
    private val isLoadingNotes = MutableStateFlow(false)
    private val snackbarMessage = MutableStateFlow<String?>(null)

    private var activeSession: DocumentSession? = null
    private var openJob: Job? = null
    private var notesJob: Job? = null
    private var observersJob: Job? = null

    private val viewFlagsFlow = combine(
        isFavorite,
        bookmarks,
        isFullscreen,
        keepScreenAwake,
        snackbarMessage
    ) { fav, bms, fs, awake, msg ->
        ViewFlags(fav, bms, fs, awake, msg)
    }

    private val notesFlow = combine(
        speakerNotesEnabled,
        speakerNotesFontSizeSp,
        speakerNotesResult,
        isLoadingNotes
    ) { enabled, fontSp, res, loading ->
        NotesFlags(enabled, fontSp, res, loading)
    }

    val uiState: StateFlow<ViewerUiState> = combine(
        contentState,
        readingPosition,
        viewFlagsFlow,
        notesFlow,
        preferencesRepository.preferencesFlow
    ) { content, pos, flags, notes, prefs ->
        ViewerUiState(
            contentState = content,
            readingPosition = pos,
            isFavorite = flags.isFavorite,
            bookmarks = flags.bookmarks,
            isFullscreen = flags.isFullscreen,
            keepScreenAwake = flags.keepScreenAwake,
            speakerNotesEnabled = notes.enabled,
            speakerNotesFontSizeSp = notes.fontSp,
            speakerNotesResult = notes.result,
            isLoadingNotes = notes.isLoading,
            preferences = prefs,
            snackbarMessage = flags.snackbarMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ViewerUiState()
    )

    fun openUri(uriString: String, intentFlags: Int = 0) {
        openJob?.cancel()
        notesJob?.cancel()
        observersJob?.cancel()
        closeActiveSession()

        val uri = runCatching { Uri.parse(uriString) }.getOrNull()
        if (!UriSecurityValidator.isSupportedUri(uri)) {
            contentState.value = ViewerContentState.Error(
                title = "Invalid document URI",
                message = "Only local content:// or readable file:// document URIs are supported."
            )
            return
        }

        contentState.value = ViewerContentState.Loading(uri!!.lastPathSegment?.substringAfterLast('/') ?: "Document")
        speakerNotesResult.value = null

        openJob = viewModelScope.launch {
            try {
                val prefs = preferencesRepository.preferencesFlow.first()
                keepScreenAwake.value = prefs.keepScreenAwake
                speakerNotesFontSizeSp.value = prefs.speakerNotesFontSizeSp

                val source = safHelper.resolveDocumentSource(uri, intentFlags)
                if (source == null) {
                    contentState.value = ViewerContentState.Error(
                        title = "Permission revoked or unreadable",
                        message = "This document can no longer be read. Please open or reauthorize it from your device picker.",
                        isPermissionError = true
                    )
                    return@launch
                }

                contentState.value = ViewerContentState.Loading(source.displayName)

                val detection = typeDetector.detect(
                    context = application,
                    uri = uri,
                    displayName = source.displayName,
                    declaredMimeType = source.mimeType
                )

                val savedPos = if (prefs.restoreReadingPosition) {
                    libraryRepository.getSavedPosition(source.uriString)
                } else {
                    null
                }
                val initialPos = savedPos ?: ReadingPosition(zoomFactor = prefs.defaultZoom)
                readingPosition.value = initialPos

                // Speaker notes default OFF unless user configured default ON or restored preference
                val notesOn = savedPos?.speakerNotesEnabled ?: prefs.speakerNotesDefaultOn
                speakerNotesEnabled.value = notesOn

                val session = rendererRegistry.openDocument(
                    source = source,
                    detection = detection,
                    initialPosition = initialPos,
                    preferences = prefs
                )

                if (session is UnsupportedDocumentSession) {
                    session.close()
                    contentState.value = ViewerContentState.Error(
                        title = "Unsupported format",
                        message = "${source.displayName} cannot be opened: ${session.reason}"
                    )
                    return@launch
                }

                activeSession = session
                contentState.value = ViewerContentState.Ready(session)

                libraryRepository.recordOpenedDocument(
                    source = source,
                    format = session.format,
                    saveToHistory = prefs.historyEnabled
                )

                observersJob = launch {
                    launch {
                        libraryRepository.observeIsFavorite(source.uriString).collectLatest {
                            isFavorite.value = it
                        }
                    }
                    launch {
                        libraryRepository.observeBookmarks(source.uriString).collectLatest {
                            bookmarks.value = it
                        }
                    }
                }

                if (session is OfficeDocumentSession && notesOn) {
                    loadNotesForSlide(session, initialPos.pageIndex)
                }
            } catch (_: CancellationException) {
                // Cancelled when switching documents
            } catch (e: InsufficientStorageException) {
                contentState.value = ViewerContentState.Error(
                    title = "Storage cache limit reached",
                    message = e.message ?: "Insufficient storage space for temporary document copy."
                )
            } catch (e: SecurityException) {
                contentState.value = ViewerContentState.Error(
                    title = "Access denied",
                    message = "Permission to read this document was denied or revoked.",
                    isPermissionError = true
                )
            } catch (e: Exception) {
                contentState.value = ViewerContentState.Error(
                    title = "Unable to open document",
                    message = e.message ?: "The file may be corrupted or in an unsupported variant."
                )
            }
        }
    }

    fun cancelOpening() {
        openJob?.cancel()
        closeActiveSession()
    }

    fun updatePosition(transform: (ReadingPosition) -> ReadingPosition) {
        val session = activeSession ?: return
        val previous = readingPosition.value
        val updated = transform(previous)
        if (updated == previous) return
        readingPosition.value = updated
        viewModelScope.launch {
            libraryRepository.updateReadingPosition(session.source.uriString, updated)
        }
        if (session is OfficeDocumentSession && speakerNotesEnabled.value && updated.pageIndex != previous.pageIndex) {
            loadNotesForSlide(session, updated.pageIndex)
        }
    }

    fun toggleSpeakerNotes() {
        val session = activeSession as? OfficeDocumentSession ?: return
        val newValue = !speakerNotesEnabled.value
        speakerNotesEnabled.value = newValue
        val updatedPos = readingPosition.value.copy(speakerNotesEnabled = newValue)
        readingPosition.value = updatedPos
        viewModelScope.launch {
            libraryRepository.updateReadingPosition(session.source.uriString, updatedPos)
        }
        if (newValue) {
            loadNotesForSlide(session, updatedPos.pageIndex)
        } else {
            notesJob?.cancel()
            speakerNotesResult.value = null
        }
    }

    fun adjustSpeakerNotesFontSize(deltaSp: Int) {
        val next = (speakerNotesFontSizeSp.value + deltaSp).coerceIn(11, 28)
        speakerNotesFontSizeSp.value = next
        viewModelScope.launch {
            preferencesRepository.update { it.copy(speakerNotesFontSizeSp = next) }
        }
    }

    private fun loadNotesForSlide(session: OfficeDocumentSession, slideIndex: Int) {
        val provider = session.speakerNotesProvider ?: run {
            speakerNotesResult.value = SpeakerNotesResult.Unsupported("Speaker notes are not available for ${session.format.shortBadge}.")
            return
        }
        notesJob?.cancel()
        isLoadingNotes.value = true
        notesJob = viewModelScope.launch {
            val res = provider.getNotesForSlide(slideIndex)
            speakerNotesResult.value = res
            isLoadingNotes.value = false
        }
    }

    fun replaceSession(newSession: DocumentSession) {
        val previous = activeSession
        activeSession = newSession
        contentState.value = ViewerContentState.Ready(newSession)
        if (previous != null && previous !== newSession) {
            runCatching { previous.close() }
        }
    }

    fun toggleFavorite() {
        val session = activeSession ?: return
        viewModelScope.launch {
            val nowFav = libraryRepository.toggleFavorite(session.source, session.format)
            snackbarMessage.value = if (nowFav) "Added to favorites" else "Removed from favorites"
        }
    }

    fun addBookmark(label: String) {
        val session = activeSession ?: return
        val pos = readingPosition.value
        viewModelScope.launch {
            libraryRepository.addBookmark(session.source.uriString, label, pos)
            snackbarMessage.value = "Bookmark saved"
        }
    }

    fun removeBookmark(id: Long) {
        viewModelScope.launch {
            libraryRepository.removeBookmark(id)
        }
    }

    fun toggleFullscreen() {
        isFullscreen.value = !isFullscreen.value
    }

    fun toggleKeepAwake() {
        keepScreenAwake.value = !keepScreenAwake.value
    }

    fun showMessage(msg: String) {
        snackbarMessage.value = msg
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    private fun closeActiveSession() {
        runCatching { activeSession?.close() }
        activeSession = null
    }

    override fun onCleared() {
        openJob?.cancel()
        notesJob?.cancel()
        closeActiveSession()
        super.onCleared()
    }

    private data class ViewFlags(
        val isFavorite: Boolean,
        val bookmarks: List<BookmarkEntry>,
        val isFullscreen: Boolean,
        val keepScreenAwake: Boolean,
        val snackbarMessage: String?
    )

    private data class NotesFlags(
        val enabled: Boolean,
        val fontSp: Int,
        val result: SpeakerNotesResult?,
        val isLoading: Boolean
    )

    class Factory(
        private val application: Application,
        private val container: AppContainer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ViewerViewModel(
                application = application,
                typeDetector = container.typeDetector,
                safHelper = container.safHelper,
                rendererRegistry = container.rendererRegistry,
                libraryRepository = container.libraryRepository,
                preferencesRepository = container.preferencesRepository
            ) as T
        }
    }
}
