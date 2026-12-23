package com.example.features.viewer

import android.app.Application
import android.content.ContentResolver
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
import com.example.core.storage.LocalCopyManager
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
    val snackbarMessage: String? = null,
    val canSaveLocalCopy: Boolean = false,
    val showSaveLocalCopyPrompt: Boolean = false,
    val isSavingLocalCopy: Boolean = false
)

class ViewerViewModel(
    private val application: Application,
    private val typeDetector: DocumentTypeDetector,
    private val safHelper: SafDocumentHelper,
    private val rendererRegistry: RendererRegistry,
    private val libraryRepository: DocumentLibraryRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val localCopyManager: LocalCopyManager? = null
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
    private val canSaveLocalCopy = MutableStateFlow(false)
    private val showSaveLocalCopyPrompt = MutableStateFlow(false)
    private val isSavingLocalCopy = MutableStateFlow(false)

    private var activeSession: DocumentSession? = null
    private var activeLibraryUri: String? = null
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

    private val localCopyFlagsFlow = combine(
        canSaveLocalCopy,
        showSaveLocalCopyPrompt,
        isSavingLocalCopy
    ) { canSave, showPrompt, saving ->
        LocalCopyFlags(canSave, showPrompt, saving)
    }

    private val baseStateFlow = combine(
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
    }

    val uiState: StateFlow<ViewerUiState> = combine(
        baseStateFlow,
        localCopyFlagsFlow
    ) { base, copyFlags ->
        base.copy(
            canSaveLocalCopy = copyFlags.canSave,
            showSaveLocalCopyPrompt = copyFlags.showPrompt,
            isSavingLocalCopy = copyFlags.isSaving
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
        activeLibraryUri = null
        canSaveLocalCopy.value = false
        showSaveLocalCopyPrompt.value = false
        isSavingLocalCopy.value = false

        openJob = viewModelScope.launch {
            try {
                val prefs = preferencesRepository.preferencesFlow.first()
                keepScreenAwake.value = prefs.keepScreenAwake
                speakerNotesFontSizeSp.value = prefs.speakerNotesFontSizeSp

                val source = safHelper.resolveDocumentSource(uri, intentFlags)
                if (source == null) {
                    contentState.value = ViewerContentState.Error(
                        title = "Document access expired",
                        message = "This document link is no longer readable (for example after a temporary 'Open with' or cloud link expired). Reopen it from your device picker to restore access.",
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
                activeLibraryUri = source.uriString
                contentState.value = ViewerContentState.Ready(session)

                val isTemporarySharedContent =
                    uri.scheme == ContentResolver.SCHEME_CONTENT &&
                        !source.isPersistable &&
                        localCopyManager != null &&
                        !localCopyManager.isSavedCopyUri(source.uriString)
                canSaveLocalCopy.value = isTemporarySharedContent
                showSaveLocalCopyPrompt.value = isTemporarySharedContent && prefs.askToSaveSharedCopy

                libraryRepository.recordOpenedDocument(
                    source = source,
                    format = session.format,
                    saveToHistory = prefs.historyEnabled
                )

                startLibraryObservers(source.uriString)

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
        val targetUri = activeLibraryUri ?: session.source.uriString
        val previous = readingPosition.value
        val updated = transform(previous)
        if (updated == previous) return
        readingPosition.value = updated
        viewModelScope.launch {
            libraryRepository.updateReadingPosition(targetUri, updated)
        }
        if (session is OfficeDocumentSession && speakerNotesEnabled.value && updated.pageIndex != previous.pageIndex) {
            loadNotesForSlide(session, updated.pageIndex)
        }
    }

    fun toggleSpeakerNotes() {
        val session = activeSession as? OfficeDocumentSession ?: return
        val targetUri = activeLibraryUri ?: session.source.uriString
        val newValue = !speakerNotesEnabled.value
        speakerNotesEnabled.value = newValue
        val updatedPos = readingPosition.value.copy(speakerNotesEnabled = newValue)
        readingPosition.value = updatedPos
        viewModelScope.launch {
            libraryRepository.updateReadingPosition(targetUri, updatedPos)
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
        val targetUri = activeLibraryUri ?: session.source.uriString
        viewModelScope.launch {
            val nowFav = libraryRepository.toggleFavorite(session.source, session.format, overrideUri = targetUri)
            snackbarMessage.value = if (nowFav) "Added to favorites" else "Removed from favorites"
        }
    }

    fun addBookmark(label: String) {
        val session = activeSession ?: return
        val targetUri = activeLibraryUri ?: session.source.uriString
        val pos = readingPosition.value
        viewModelScope.launch {
            libraryRepository.addBookmark(targetUri, label, pos)
            snackbarMessage.value = "Bookmark saved"
        }
    }

    fun confirmSaveLocalCopy() {
        val session = activeSession ?: return
        val manager = localCopyManager ?: return
        if (isSavingLocalCopy.value) return
        val oldUri = activeLibraryUri ?: session.source.uriString
        val sourceUri = runCatching { Uri.parse(session.source.uriString) }.getOrNull() ?: return

        showSaveLocalCopyPrompt.value = false
        isSavingLocalCopy.value = true
        viewModelScope.launch {
            try {
                val savedFile = manager.saveCopy(
                    sourceUri = sourceUri,
                    displayName = session.source.displayName,
                    expectedSizeBytes = session.source.sizeBytes
                )
                val savedUriString = Uri.fromFile(savedFile).toString()
                libraryRepository.migrateUriToLocalCopy(
                    oldUriString = oldUri,
                    newLocalUriString = savedUriString,
                    source = session.source,
                    format = session.format,
                    position = readingPosition.value,
                    savedSizeBytes = savedFile.length()
                )
                activeLibraryUri = savedUriString
                canSaveLocalCopy.value = false
                startLibraryObservers(savedUriString)
                snackbarMessage.value = "Local copy saved for offline access."
            } catch (e: Exception) {
                snackbarMessage.value = e.message ?: "Unable to save a local copy."
            } finally {
                isSavingLocalCopy.value = false
            }
        }
    }

    fun dismissSaveLocalCopyPrompt(dontAskAgain: Boolean = false) {
        showSaveLocalCopyPrompt.value = false
        if (dontAskAgain) {
            viewModelScope.launch {
                preferencesRepository.update { it.copy(askToSaveSharedCopy = false) }
            }
        }
    }

    private fun startLibraryObservers(uriString: String) {
        observersJob?.cancel()
        observersJob = viewModelScope.launch {
            launch {
                libraryRepository.observeIsFavorite(uriString).collectLatest {
                    isFavorite.value = it
                }
            }
            launch {
                libraryRepository.observeBookmarks(uriString).collectLatest {
                    bookmarks.value = it
                }
            }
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

    fun setFullscreen(enabled: Boolean) {
        isFullscreen.value = enabled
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

    private data class LocalCopyFlags(
        val canSave: Boolean,
        val showPrompt: Boolean,
        val isSaving: Boolean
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
                preferencesRepository = container.preferencesRepository,
                localCopyManager = container.localCopyManager
            ) as T
        }
    }
}
