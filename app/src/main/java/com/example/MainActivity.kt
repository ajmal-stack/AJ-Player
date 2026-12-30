package com.example

import android.Manifest
import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.VerticalDivider
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.OfflinePin
import androidx.compose.material.icons.outlined.OndemandVideo
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.db.VideoEntity
import com.example.data.model.AppTab
import com.example.player.YouTubePlaybackService
import com.example.ui.KinoPlayViewModel
import com.example.ui.components.MiniPlayerBar
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.PlayerScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.YouTubePlayerOverlay
import com.example.ui.screens.YouTubeScreen
import com.example.ui.theme.KinoPlayTheme

class MainActivity : ComponentActivity() {

    private val viewModel: KinoPlayViewModel by viewModels {
        KinoPlayViewModel.factory((application as KinoPlayApp).container)
    }

    private var isInPipState by mutableStateOf(false)
    private var mediaObserverRegistered = false

    private val videoMediaObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            super.onChange(selfChange)
            viewModel.onMediaStoreChanged()
        }
    }

    private fun registerMediaObserver() {
        if (mediaObserverRegistered) return
        runCatching {
            contentResolver.registerContentObserver(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                true,
                videoMediaObserver,
            )
            mediaObserverRegistered = true
        }
    }

    private fun unregisterMediaObserver() {
        if (!mediaObserverRegistered) return
        runCatching {
            contentResolver.unregisterContentObserver(videoMediaObserver)
        }
        mediaObserverRegistered = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        } else {
            handleYouTubeNotificationIntent(intent)
        }

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            KinoPlayTheme(themeMode = settings.themeMode) {
                AJPlayerRoot(
                    viewModel = viewModel,
                    isInPipMode = isInPipState,
                    onEnterPip = { enterPipIfSupported() },
                    onOpenAppSettings = { openAppSettings() },
                    onRegisterMediaObserver = { registerMediaObserver() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            viewModel.handleSharedText(sharedText)
            return
        }
        if (intent.action == Intent.ACTION_VIEW) {
            val uri = intent.data
            val scheme = uri?.scheme?.lowercase()
            val mime = intent.type?.lowercase().orEmpty()
            val looksLikeVideo = mime.startsWith("video/") ||
                uri?.lastPathSegment?.lowercase()?.let {
                    it.endsWith(".mp4") || it.endsWith(".mkv") || it.endsWith(".webm") ||
                        it.endsWith(".avi") || it.endsWith(".mov") || it.endsWith(".3gp")
                } == true
            if (uri != null && (scheme == "content" || scheme == "file") && (mime.isEmpty() || looksLikeVideo)) {
                viewModel.handleExternalVideoUri(uri)
                return
            }
        }
        handleYouTubeNotificationIntent(intent)
    }

    private fun handleYouTubeNotificationIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(YouTubePlaybackService.EXTRA_OPEN_YOUTUBE_PLAYER, false) == true) {
            viewModel.youTubeController.expand()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipState = isInPictureInPictureMode
    }

    override fun onStart() {
        super.onStart()
        viewModel.playerEngine.onAppForegrounded()
        viewModel.youTubeController.onAppForegrounded()
        val status = checkVideoPermissionStatus(this)
        viewModel.updateStoragePermission(
            hasAccess = status.first,
            isPartial = status.second,
            triggerScan = false,
        )
        if (status.first) {
            registerMediaObserver()
            viewModel.scanDeviceStorage(showFeedback = false)
        }
    }

    override fun onStop() {
        super.onStop()
        unregisterMediaObserver()
        if (!isInPictureInPictureMode && !isChangingConfigurations) {
            viewModel.playerEngine.onAppBackgrounded()
            viewModel.youTubeController.onAppBackgrounded(isInPip = false)
        } else if (isInPictureInPictureMode) {
            viewModel.youTubeController.onAppBackgrounded(isInPip = true)
        }
    }

    private fun enterPipIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            runCatching { enterPictureInPictureMode(params) }
        }
    }

    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        runCatching { startActivity(intent) }
    }
}

private fun requiredVideoPermissions(): Array<String> {
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
            Manifest.permission.READ_MEDIA_VIDEO,
        )
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
}

private fun checkVideoPermissionStatus(context: android.content.Context): Pair<Boolean, Boolean> {
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
            val full = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_VIDEO,
            ) == PackageManager.PERMISSION_GRANTED
            val partial = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            ) == PackageManager.PERMISSION_GRANTED
            Pair(full || partial, !full && partial)
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            val full = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_VIDEO,
            ) == PackageManager.PERMISSION_GRANTED
            Pair(full, false)
        }
        else -> {
            val full = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
            Pair(full, false)
        }
    }
}

@Composable
private fun AJPlayerRoot(
    viewModel: KinoPlayViewModel,
    isInPipMode: Boolean,
    onEnterPip: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onRegisterMediaObserver: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val allVideos by viewModel.allVideos.collectAsStateWithLifecycle()
    val youTubeItems by viewModel.youTubeItems.collectAsStateWithLifecycle()
    val totalVideoBytes by viewModel.totalVideoBytes.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val youTubeState by viewModel.youTubeState.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncingAll.collectAsStateWithLifecycle()
    val lastSyncMessage by viewModel.lastSyncMessage.collectAsStateWithLifecycle()
    val pendingSyncCount by viewModel.pendingSyncCount.collectAsStateWithLifecycle()
    val deleteConfirmationEvent by viewModel.deleteConfirmationEvent.collectAsStateWithLifecycle()

    var pendingSubtitleVideoId by remember { mutableStateOf<String?>(null) }
    var pendingSubtitleInPlayer by remember { mutableStateOf(false) }
    var inAppDeleteCandidates by remember { mutableStateOf<List<VideoEntity>>(emptyList()) }
    var pendingWriteDeleteVideos by remember { mutableStateOf<List<VideoEntity>>(emptyList()) }
    var navBarHeightPx by remember { mutableIntStateOf(0) }
    val navBarHeightDp = with(density) { navBarHeightPx.toDp() }.let { if (it > 0.dp) it else 80.dp }

    val snackbarHostState = remember { SnackbarHostState() }
    val playerSnackbarHostState = remember { SnackbarHostState() }

    val videoPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val status = checkVideoPermissionStatus(context)
        viewModel.updateStoragePermission(
            hasAccess = status.first,
            isPartial = status.second,
            triggerScan = false,
        )
        if (status.first) {
            onRegisterMediaObserver()
            viewModel.scanDeviceStorage(showFeedback = true)
        } else {
            viewModel.showToast("Video read permission is required to show your device videos")
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional */ }

    LaunchedEffect(Unit) {
        val status = checkVideoPermissionStatus(context)
        viewModel.updateStoragePermission(
            hasAccess = status.first,
            isPartial = status.second,
            triggerScan = false,
        )
        if (!status.first) {
            videoPermLauncher.launch(requiredVideoPermissions())
        } else {
            onRegisterMediaObserver()
            viewModel.scanDeviceStorage(showFeedback = false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val subtitlePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val targetId = pendingSubtitleVideoId
        if (uri != null && targetId != null) {
            viewModel.importSubtitleForVideo(targetId, uri, activateInPlayer = pendingSubtitleInPlayer)
        }
        pendingSubtitleVideoId = null
        pendingSubtitleInPlayer = false
    }

    val deleteConfirmLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onDeleteConfirmationResult(result.resultCode == Activity.RESULT_OK)
    }

    val legacyWritePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val targets = pendingWriteDeleteVideos
        pendingWriteDeleteVideos = emptyList()
        if (granted && targets.isNotEmpty()) {
            viewModel.requestDeleteVideos(targets)
        } else if (!granted) {
            viewModel.showToast("Storage write permission is required to delete videos")
        }
    }

    val executeDeleteVideos: (List<VideoEntity>) -> Unit = { videos ->
        if (videos.isNotEmpty()) {
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                pendingWriteDeleteVideos = videos
                legacyWritePermLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                viewModel.requestDeleteVideos(videos)
            }
        }
    }

    val onRequestDeleteVideos: (List<VideoEntity>) -> Unit = { videos ->
        if (videos.isNotEmpty()) {
            val allMediaStore = videos.all { video ->
                val uri = Uri.parse(video.localFilePath ?: video.streamUrl)
                uri.scheme.equals("content", ignoreCase = true) &&
                    (uri.authority.equals(MediaStore.AUTHORITY, ignoreCase = true) ||
                        uri.authority?.startsWith("media", ignoreCase = true) == true)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && allMediaStore) {
                executeDeleteVideos(videos)
            } else {
                inAppDeleteCandidates = videos
            }
        }
    }

    val onRequestDeleteVideo: (VideoEntity) -> Unit = { video ->
        onRequestDeleteVideos(listOf(video))
    }

    LaunchedEffect(deleteConfirmationEvent) {
        val req = deleteConfirmationEvent ?: return@LaunchedEffect
        viewModel.markDeleteConfirmationLaunched()
        runCatching {
            deleteConfirmLauncher.launch(IntentSenderRequest.Builder(req.intentSender).build())
        }.onFailure {
            viewModel.onDeleteConfirmationResult(false)
            viewModel.showToast("Could not open system delete confirmation")
        }
    }

    LaunchedEffect(uiState.toastMessage) {
        val msg = uiState.toastMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearToast()
    }

    val undoLabel = stringResource(R.string.action_undo)
    val deletedYtItem = uiState.lastDeletedYouTubeItem
    val deletedYtLabel = deletedYtItem?.let { stringResource(R.string.youtube_toast_removed, it.title) }
    LaunchedEffect(deletedYtItem?.id) {
        if (deletedYtItem != null && deletedYtLabel != null) {
            val res = snackbarHostState.showSnackbar(
                message = deletedYtLabel,
                actionLabel = undoLabel,
                duration = SnackbarDuration.Short,
            )
            if (res == SnackbarResult.ActionPerformed) {
                viewModel.undoDeleteYouTubeItem()
            } else {
                viewModel.clearLastDeletedYouTubeItem()
            }
        }
    }

    val resumedFromText = uiState.resumeBannerText
    val resumedLabel = resumedFromText?.let { stringResource(R.string.toast_resumed_from, it) }
    val startOverActionLabel = stringResource(R.string.action_start_over)
    LaunchedEffect(resumedFromText, uiState.isPlayerExpanded) {
        if (resumedFromText != null && uiState.isPlayerExpanded && resumedLabel != null) {
            val res = playerSnackbarHostState.showSnackbar(
                message = resumedLabel,
                actionLabel = startOverActionLabel,
                duration = SnackbarDuration.Short,
            )
            if (res == SnackbarResult.ActionPerformed) {
                viewModel.startCurrentVideoOver()
            } else {
                viewModel.clearResumeBanner()
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp && !isInPipMode
        val showChrome = !uiState.isPlayerExpanded && !youTubeState.isExpanded && !isInPipMode

        val renderTabContent: @Composable (Modifier) -> Unit = { contentModifier ->
            when (uiState.selectedTab) {
                AppTab.LIBRARY -> LibraryScreen(
                    videos = allVideos,
                    hasStoragePermission = uiState.hasStoragePermission,
                    isPartialAccess = uiState.isPartialAccess,
                    isScanning = uiState.isScanning,
                    selectedFolder = uiState.selectedFolder,
                    selectedSort = uiState.selectedSort,
                    searchQuery = uiState.searchQuery,
                    darkMode = settings.darkMode,
                    onRequestPermission = { videoPermLauncher.launch(requiredVideoPermissions()) },
                    onOpenAppSettings = onOpenAppSettings,
                    onRescanStorage = { viewModel.scanDeviceStorage(showFeedback = true) },
                    onFolderSelected = { viewModel.selectFolder(it) },
                    onSortSelected = { viewModel.selectSort(it) },
                    onSearchQueryChange = { viewModel.updateSearchQuery(it) },
                    onToggleDarkMode = { viewModel.toggleDarkMode() },
                    onPlayVideo = { video, playlist -> viewModel.openPlayer(video, playlist) },
                    onDeleteVideo = onRequestDeleteVideo,
                    onDeleteVideos = onRequestDeleteVideos,
                    onMarkWatched = { viewModel.markVideosWatched(it) },
                    onClearContinueWatching = { viewModel.clearContinueWatching(it) },
                    modifier = contentModifier,
                )

                AppTab.YOUTUBE -> YouTubeScreen(
                    items = youTubeItems,
                    activePlayback = youTubeState,
                    isAdding = uiState.isAddingYouTube,
                    isRefreshingMetadata = uiState.isRefreshingYouTubeMetadata,
                    errorMessage = uiState.youTubeInputError,
                    darkMode = settings.darkMode,
                    onToggleDarkMode = { viewModel.toggleDarkMode() },
                    onRefreshMetadata = { viewModel.refreshYouTubeMetadata() },
                    onAddAndPlay = { url, playNow -> viewModel.addYouTubeUrl(url, playNow) },
                    onClearError = { viewModel.clearYouTubeError() },
                    onPlayItem = { viewModel.playYouTubeItem(it) },
                    onDeleteItem = { viewModel.deleteYouTubeItem(it) },
                    onExpandActive = { viewModel.youTubeController.expand() },
                    modifier = contentModifier,
                )

                AppTab.DOWNLOADS -> DownloadsScreen(
                    videos = allVideos,
                    totalVideoBytes = totalVideoBytes,
                    offlineSubtitleBytes = uiState.offlineSubtitleBytes,
                    offlineSubtitleCount = uiState.offlineSubtitleCount,
                    pendingSyncCount = pendingSyncCount,
                    hiddenCount = settings.hiddenVideoIds.size,
                    isSyncing = isSyncing,
                    lastSyncTimestampMs = settings.lastSyncTimestampMs,
                    lastSyncMessage = lastSyncMessage,
                    onSyncNow = { viewModel.syncAllOffline() },
                    onRestoreHidden = { viewModel.restoreHiddenVideos() },
                    onImportVideos = {
                        if (uiState.hasStoragePermission) {
                            viewModel.scanDeviceStorage(showFeedback = true)
                        } else {
                            videoPermLauncher.launch(requiredVideoPermissions())
                        }
                    },
                    onImportSubtitleForVideo = { videoId ->
                        pendingSubtitleVideoId = videoId
                        pendingSubtitleInPlayer = false
                        subtitlePickerLauncher.launch(arrayOf("*/*"))
                    },
                    onPlayVideo = { viewModel.openPlayer(it, allVideos) },
                    onRemoveVideo = onRequestDeleteVideo,
                    modifier = contentModifier,
                )

                AppTab.SETTINGS -> SettingsScreen(
                    settings = settings,
                    indexedVideoCount = allVideos.size,
                    offlineSubtitleCount = uiState.offlineSubtitleCount,
                    totalVideoBytes = totalVideoBytes,
                    offlineSubtitleBytes = uiState.offlineSubtitleBytes,
                    cacheSizeBytes = uiState.cacheSizeBytes,
                    onSelectThemeMode = { viewModel.setThemeMode(it) },
                    onToggleBackgroundAudio = { viewModel.setBackgroundAudioEnabled(it) },
                    onToggleYouTubeBackgroundAudio = { viewModel.setYouTubeBackgroundAudioEnabled(it) },
                    onToggleAutoPlayNext = { viewModel.setAutoPlayNext(it) },
                    onToggleAutoSelectTracks = { viewModel.setAutoSelectPreferredTracks(it) },
                    onSelectSpeed = { viewModel.setDefaultSpeed(it) },
                    onSelectSeekDuration = { viewModel.setSeekDurationSeconds(it) },
                    onClearCache = { viewModel.clearAppCache() },
                    onSelectBufferProfile = { viewModel.applyBufferProfile(it) },
                    onApplyCustomBuffer = { min, max, start, back ->
                        viewModel.applyCustomBuffer(min, max, start, back)
                    },
                    onSelectAudioLang = { viewModel.setPreferredAudioLanguage(it) },
                    onSelectSubLang = { viewModel.setPreferredSubtitleLanguage(it) },
                    onSubtitleAppearanceChanged = { size, opacity ->
                        viewModel.setSubtitleAppearance(size, opacity)
                    },
                    modifier = contentModifier,
                )
            }
        }

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (showChrome) {
                    Column(
                        modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars),
                    ) {
                        if (youTubeState.activeItem == null) {
                            MiniPlayerBar(
                                playbackState = playbackState,
                                onExpand = { viewModel.expandMiniPlayer() },
                                onTogglePlayPause = { viewModel.playerEngine.togglePlayPause() },
                                onClose = { viewModel.closeAndStopPlayer() },
                            )
                        }

                        if (!useNavRail) {
                            NavigationBar(
                                windowInsets = WindowInsets(0, 0, 0, 0),
                                containerColor = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.onSizeChanged { navBarHeightPx = it.height },
                            ) {
                                AppTab.entries.forEach { tab ->
                                    val selected = uiState.selectedTab == tab
                                    val icon = when (tab) {
                                        AppTab.LIBRARY -> if (selected) Icons.Rounded.VideoLibrary else Icons.Outlined.VideoLibrary
                                        AppTab.YOUTUBE -> if (selected) Icons.Rounded.OndemandVideo else Icons.Outlined.OndemandVideo
                                        AppTab.DOWNLOADS -> if (selected) Icons.Rounded.OfflinePin else Icons.Outlined.OfflinePin
                                        AppTab.SETTINGS -> if (selected) Icons.Rounded.Tune else Icons.Outlined.Tune
                                    }
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { viewModel.selectTab(tab) },
                                        icon = {
                                            if (tab == AppTab.DOWNLOADS && pendingSyncCount > 0) {
                                                BadgedBox(badge = { Badge { Text(pendingSyncCount.toString()) } }) {
                                                    Icon(imageVector = icon, contentDescription = tab.label)
                                                }
                                            } else {
                                                Icon(imageVector = icon, contentDescription = tab.label)
                                            }
                                        },
                                        label = { Text(tab.label) },
                                        modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}"),
                                    )
                                }
                            }
                        }
                    }
                }
            },
        ) { innerPadding ->
            if (useNavRail && showChrome) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight(),
                    ) {
                        Spacer(Modifier.weight(1f))
                        AppTab.entries.forEach { tab ->
                            val selected = uiState.selectedTab == tab
                            val icon = when (tab) {
                                AppTab.LIBRARY -> if (selected) Icons.Rounded.VideoLibrary else Icons.Outlined.VideoLibrary
                                AppTab.YOUTUBE -> if (selected) Icons.Rounded.OndemandVideo else Icons.Outlined.OndemandVideo
                                AppTab.DOWNLOADS -> if (selected) Icons.Rounded.OfflinePin else Icons.Outlined.OfflinePin
                                AppTab.SETTINGS -> if (selected) Icons.Rounded.Tune else Icons.Outlined.Tune
                            }
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(tab) },
                                icon = {
                                    if (tab == AppTab.DOWNLOADS && pendingSyncCount > 0) {
                                        BadgedBox(badge = { Badge { Text(pendingSyncCount.toString()) } }) {
                                            Icon(imageVector = icon, contentDescription = tab.label)
                                        }
                                    } else {
                                        Icon(imageVector = icon, contentDescription = tab.label)
                                    }
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("nav_rail_${tab.name.lowercase()}"),
                            )
                        }
                        Spacer(Modifier.weight(1f))
                    }
                    VerticalDivider()
                    renderTabContent(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                renderTabContent(
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                )
            }
        }

        AnimatedVisibility(
            visible = uiState.isPlayerExpanded && playbackState.currentVideo != null,
            enter = slideInVertically { it / 3 } + fadeIn(),
            exit = slideOutVertically { it / 3 } + fadeOut(),
        ) {
            PlayerScreen(
                exoPlayer = viewModel.playerEngine.getPlayer(),
                state = playbackState,
                settings = settings,
                onBack = { viewModel.minimizePlayer() },
                onTogglePlayPause = { viewModel.playerEngine.togglePlayPause() },
                onSeekTo = { viewModel.playerEngine.seekTo(it) },
                onSeekBy = { viewModel.playerEngine.seekBy(it) },
                onPrevious = { viewModel.playerEngine.playPrevious() },
                onNext = { viewModel.playerEngine.playNext() },
                onSetSpeed = { viewModel.setActivePlaybackSpeed(it) },
                onSelectAudioTrack = { viewModel.selectAudioTrack(it) },
                onSelectSubtitleTrack = { viewModel.selectSubtitleTrack(it) },
                onAdjustSubtitleOffset = { viewModel.adjustSubtitleOffset(it) },
                onResetSubtitleOffset = { viewModel.resetSubtitleOffset() },
                onImportSubtitle = {
                    val activeVideoId = playbackState.currentVideo?.id ?: return@PlayerScreen
                    pendingSubtitleVideoId = activeVideoId
                    pendingSubtitleInPlayer = true
                    subtitlePickerLauncher.launch(arrayOf("*/*"))
                },
                onToggleAudioOnly = { viewModel.playerEngine.setAudioOnlyMode(it) },
                onToggleRepeat = { viewModel.toggleRepeatCurrentVideo() },
                onCycleAspectMode = { viewModel.cycleAspectMode() },
                onSelectSleepTimer = { viewModel.setSleepTimer(it) },
                onSelectBufferProfile = { viewModel.applyBufferProfile(it) },
                onSelectAudioBoost = { viewModel.setAudioBoostPercent(it) },
                onSetLoopA = { viewModel.setAbLoopPointA() },
                onSetLoopB = { viewModel.setAbLoopPointB() },
                onClearLoop = { viewModel.clearAbLoop() },
                onSelectQueueVideo = { viewModel.playFromQueue(it) },
                onEnterPip = onEnterPip,
            )
        }

        if (uiState.isPlayerExpanded && !isInPipMode) {
            SnackbarHost(
                hostState = playerSnackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 84.dp),
            )
        }

        // Persistent single-WebView YouTube player overlay (Expanded <-> Minimized Live Mini-Player <-> PiP)
        if (youTubeState.activeItem != null) {
            YouTubePlayerOverlay(
                controller = viewModel.youTubeController,
                state = youTubeState,
                savedItems = youTubeItems,
                isInPipMode = isInPipMode,
                seekDurationSeconds = settings.seekDurationSeconds,
                bottomNavClearanceDp = if (useNavRail) 0.dp else navBarHeightDp,
                onEnterPip = onEnterPip,
                onPlayItem = { viewModel.playYouTubeItem(it) },
                onToggleBackgroundAudio = {
                    viewModel.setYouTubeBackgroundAudioEnabled(!youTubeState.backgroundAudioAllowed)
                },
            )
        }

        if (inAppDeleteCandidates.isNotEmpty()) {
            val count = inAppDeleteCandidates.size
            AlertDialog(
                onDismissRequest = { inAppDeleteCandidates = emptyList() },
                title = {
                    Text(
                        if (count == 1) stringResource(R.string.dialog_delete_title)
                        else stringResource(R.string.dialog_delete_multiple_title, count)
                    )
                },
                text = {
                    Text(
                        if (count == 1) stringResource(R.string.dialog_delete_message, inAppDeleteCandidates.first().title)
                        else stringResource(R.string.dialog_delete_multiple_message)
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val toDelete = inAppDeleteCandidates
                            inAppDeleteCandidates = emptyList()
                            executeDeleteVideos(toDelete)
                        },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        modifier = Modifier.testTag("confirm_delete_video_button"),
                    ) {
                        Text(stringResource(R.string.action_delete_permanently))
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { inAppDeleteCandidates = emptyList() },
                        modifier = Modifier.testTag("cancel_delete_video_button"),
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }
    }
}
