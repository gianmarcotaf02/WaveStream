package it.wavestream.app.ui.player

import android.graphics.Bitmap
import android.os.Build
import android.view.SurfaceView
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import it.wavestream.app.player.engine.AfrMode
import it.wavestream.app.player.engine.AudioOutputDeviceOption
import it.wavestream.app.player.engine.AudioOutputMode
import it.wavestream.app.player.engine.AudioPreset
import it.wavestream.app.player.engine.BufferProfile
import it.wavestream.app.player.engine.PlayerBackend
import it.wavestream.app.player.engine.PlayerStatsSnapshot
import it.wavestream.app.player.engine.SubtitlePosition
import it.wavestream.app.player.engine.SubtitleStylePreset
import it.wavestream.app.player.engine.SubtitleTextSize
import it.wavestream.app.player.engine.SubtitleTrackOption
import it.wavestream.app.player.engine.VideoDecoderMode
import it.wavestream.app.player.engine.VideoResizeMode
import it.wavestream.app.player.engine.WaveAudioConfig
import it.wavestream.app.player.engine.WaveSubtitleConfig
import it.wavestream.app.player.engine.WaveVideoConfig
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import it.wavestream.app.R
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import it.wavestream.app.player.CreditsDetector
import it.wavestream.app.player.ScreenFrameCapture
import it.wavestream.app.ui.components.WaveForm
import it.wavestream.app.ui.theme.AppAnimations
import it.wavestream.app.ui.theme.WaveStreamColors
import it.wavestream.app.ui.theme.GlassSurface
import it.wavestream.app.ui.theme.GlassTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Modern TV Player Screen with clean, fluid design
 * Netflix/Prime Video inspired UI
 */
@Composable
fun TvPlayerScreen(
    player: ExoPlayer,
    title: String,
    subtitle: String? = null,
    /** Qualità video reale del flusso (es. "1080p"); mostrata accanto al titolo. */
    videoQuality: String? = null,
    isLoading: Boolean,
    currentPosition: Long,
    duration: Long,
    isPlaying: Boolean,
    controlsVisible: Boolean,
    onControlsVisibilityChanged: (Boolean) -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Int) -> Unit,
    onSeekConfirm: () -> Unit,
    onSeekCancel: () -> Unit,
    onSeekBack: () -> Unit = {},
    onSeekForward: () -> Unit = {},
    onSubtitles: () -> Unit,
    onBack: () -> Unit,
    isLiveChannel: Boolean = false,
    isAtLiveEdge: Boolean = true,
    isLiveSeekable: Boolean = false,
    onReturnToLive: () -> Unit = {},
    isMiniPlayer: Boolean = false,
    onToggleMiniPlayer: () -> Unit = {},
    liveCategories: List<String> = emptyList(),
    liveCategoryIndex: Int = 0,
    onCategoryChange: (Int) -> Unit = {},
    liveChannels: List<MiniChannelInfo> = emptyList(),
    currentChannelId: Long = 0L,
    onChannelSelect: (Long) -> Unit = {},
    onRestart: () -> Unit = {},
    nextEpisode: NextEpisodeInfo? = null,
    onPlayNext: () -> Unit = {},
    onCancelNext: () -> Unit = {},
    playbackSpeed: Float = 1.0f,
    onSpeedChange: () -> Unit = {},
    audioTracks: List<AudioTrackInfo> = emptyList(),
    currentAudioTrack: Int = 0,
    onAudioTrackChange: (AudioTrackInfo) -> Unit = {},
    audioConfig: WaveAudioConfig = WaveAudioConfig(),
    audioFormatSummary: String = "",
    onAudioConfigChange: (WaveAudioConfig) -> Unit = {},
    audioOutputDevices: List<AudioOutputDeviceOption> = emptyList(),
    selectedAudioDeviceId: Int? = null,
    onAudioOutputDeviceSelect: (AudioOutputDeviceOption) -> Unit = {},
    videoConfig: WaveVideoConfig = WaveVideoConfig(),
    playerStats: PlayerStatsSnapshot = PlayerStatsSnapshot(),
    onVideoConfigChange: (WaveVideoConfig) -> Unit = {},
    subtitleConfig: WaveSubtitleConfig = WaveSubtitleConfig(),
    subtitleTracks: List<SubtitleTrackOption> = emptyList(),
    subtitlesDisabled: Boolean = false,
    onSubtitleConfigChange: (WaveSubtitleConfig) -> Unit = {},
    onSubtitleTrackSelect: (SubtitleTrackOption?) -> Unit = {},
    activeBackend: PlayerBackend = PlayerBackend.MEDIA3_PRO,
    onMpvSurfaceReady: (android.view.Surface) -> Unit = {},
    onMpvSurfaceDestroyed: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER")
    autoPlayEnabled: Boolean = true,
    hasNextEpisode: Boolean = false,
    hasPreviousEpisode: Boolean = false,
    onPlayPrevious: () -> Unit = {},
    creditsDetectionEnabled: Boolean = true,
    onCreditsDetected: () -> Unit = {},
    creditsDetectionDebug: Boolean = false,
    /** Cambia ad ogni salto indietro: fa ripartire il watchdog e ri-armare la detection. */
    creditsSessionKey: Int = 0,
    onMarkCredits: () -> Unit = {},
    onMarkIntro: () -> Unit = {},
    showSkipIntro: Boolean = false,
    onSkipIntro: () -> Unit = {},
    /** Annulla il pulsante "Salta sigla" (x): lo chiude senza saltare la sigla. */
    onDismissIntro: () -> Unit = {},
    /** Secondi dopo cui il pulsante "Salta sigla" si preme da solo (0 = disattivato). */
    skipIntroAutoSeconds: Int = 0,
    /** Segnale di corroborazione dal monitor audio (Fase 2). */
    audioCandidate: Boolean = false,
    cumulativeSeekSeconds: Int = 0,
    seekIndicatorVisible: Boolean = false,
    /** Feedback del seek rapido a barra nascosta (D-pad L/R): secondi +N / -N. */
    hiddenSeekSeconds: Int = 0,
    showStillWatching: Boolean = false,
    onStillWatchingContinue: () -> Unit = {},
    /** Metadati per l'overlay "in pausa" stile Netflix (solo VOD). */
    pauseInfo: PlayerPauseInfo? = null,
    /** Timer "dormire" (mezzaluna): minuti in corso (0 = spento) e secondi residui. */
    sleepTimerMinutes: Int = 0,
    sleepRemainingSeconds: Long = 0L,
    /** Scelta di una nuova durata dal menu (0 = disattiva). */
    onSleepTimerSelect: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val centerFocusRequester = remember { FocusRequester() }
    val bottomFirstFocusRequester = remember { FocusRequester() }

    // Riferimento alla view del player: serve per leggere i frame (rilevamento titoli di coda)
    val playerViewState = remember { mutableStateOf<PlayerView?>(null) }
    val creditsDebugText = remember { mutableStateOf("") }

    // Fade-through sul cambio sorgente (es. switch canale live): il video entra in
    // dissolvenza quando cambia currentChannelId. Saltato con motion ridotto.
    val reducedMotion = it.wavestream.app.ui.theme.rememberReducedMotion()
    val surfaceAlpha = remember { Animatable(1f) }
    var lastChannelId by remember { mutableStateOf(currentChannelId) }
    LaunchedEffect(currentChannelId) {
        if (currentChannelId != lastChannelId) {
            lastChannelId = currentChannelId
            if (!reducedMotion) {
                surfaceAlpha.snapTo(0f)
                surfaceAlpha.animateTo(
                    1f,
                    tween(AppAnimations.FadeEnterMs, easing = AppAnimations.Emphasized)
                )
            }
        }
    }

    CreditsWatchdog(
        playerView = playerViewState.value,
        enabled = creditsDetectionEnabled,
        isLiveChannel = isLiveChannel,
        positionMs = currentPosition,
        durationMs = duration,
        debugText = if (creditsDetectionDebug) creditsDebugText else null,
        sessionKey = creditsSessionKey,
        audioCandidate = audioCandidate,
        onCreditsDetected = onCreditsDetected
    )
    
    // Show controls when seeking
    LaunchedEffect(seekIndicatorVisible) {
        if (seekIndicatorVisible) {
            onControlsVisibilityChanged(true)
        }
    }
    
    // Timestamp dell'ultima pressione di tasto: usato per resettare l'auto-hide.
    // Cos\u00ec, finch\u00e9 l'utente naviga i controlli, la barra NON scompare.
    var lastKeyInteraction by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Timer "dormire" (mezzaluna): lo stato (minuti + secondi residui) arriva
    // dall'esterno (SleepTimerController) così il conto alla rovescia non si azzera
    // quando cambia episodio. Qui resta solo l'apertura del menu.
    var sleepMenuOpen by remember { mutableStateOf(false) }
    var audioMenuOpen by remember { mutableStateOf(false) }
    var videoMenuOpen by remember { mutableStateOf(false) }
    var subtitleMenuOpen by remember { mutableStateOf(false) }
    // Auto-hide controls dopo un periodo di INATTIVIT\u00c0 (nessun tasto premuto).
    // Non nasconde mentre si cerca, si naviga i controlli o \u00e8 aperto un menu.
    // In riproduzione spariscono dopo 3s; in pausa restano 10s e poi si nascondono con
    // la stessa animazione. L'overlay "in pausa" NON dipende da controlsVisible: resta
    // visibile anche quando i controlli svaniscono.
    LaunchedEffect(controlsVisible, isPlaying, seekIndicatorVisible, cumulativeSeekSeconds, lastKeyInteraction, sleepMenuOpen, audioMenuOpen, videoMenuOpen, subtitleMenuOpen) {
        if (controlsVisible && !sleepMenuOpen && !audioMenuOpen && !videoMenuOpen && !subtitleMenuOpen) {
            delay(if (isPlaying) 3_000L else 10_000L)
            if (!seekIndicatorVisible && cumulativeSeekSeconds == 0 && !sleepMenuOpen && !audioMenuOpen && !videoMenuOpen && !subtitleMenuOpen) {
                onControlsVisibilityChanged(false)
            }
        }
    }
    
    // Seek rapido a barra nascosta: durante (e poco dopo) il seek il player può
    // andare in buffering (isPlaying=false) e far ricomparire la barra. Non deve:
    // la modalità "visione pulita" resta pulita.
    var hiddenSeekGuardUntil by remember { mutableLongStateOf(0L) }
    LaunchedEffect(hiddenSeekSeconds) {
        if (hiddenSeekSeconds != 0) {
            hiddenSeekGuardUntil = System.currentTimeMillis() + 1_200L
        }
    }

    // Show controls when paused (ma non durante un seek a barra nascosta)
    LaunchedEffect(isPlaying) {
        if (!isPlaying && System.currentTimeMillis() >= hiddenSeekGuardUntil) {
            onControlsVisibilityChanged(true)
        }
    }
    
    // Autofocus sul bottone Play/Pausa.
    // Il focus va richiesto quando i controlli compaiono E quando il player ha
    // finito il caricamento: all'avvio i controlli sono già visibili ma il player
    // è in buffering, quindi il bottone Play non esiste ancora. Un semplice
    // LaunchedEffect(controlsVisible) non bastava (isLoading non era una chiave)
    // e il telecomando partiva "nel vuoto", cadendo poi sul tasto Indietro.
    var focusPending by remember { mutableStateOf(true) }
    LaunchedEffect(controlsVisible) {
        // Nuova comparsa dei controlli (0->1): richiedi di nuovo il focus.
        // Non lo facciamo a ogni cambio di isLoading, altrimenti un rebuffering
        // durante la navigazione dei controlli riporterebbe il focus sul Play.
        if (controlsVisible) focusPending = true
    }
    LaunchedEffect(controlsVisible, isLoading, focusPending, nextEpisode) {
        // Con l'overlay "Prossimo episodio" a schermo il focus appartiene all'overlay:
        // niente autofocus sul Play/Pausa, altrimenti il telecomando finirebbe lì.
        if (controlsVisible && !isLoading && focusPending && nextEpisode == null) {
            // Piccolo retry: al primo frame il bottone potrebbe non essere ancora
            // agganciato al FocusRequester.
            repeat(5) {
                delay(80)
                val focused = runCatching { centerFocusRequester.requestFocus() }.isSuccess
                if (focused) {
                    focusPending = false
                    return@LaunchedEffect
                }
            }
        }
    }
    
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            // Removed global OK/ENTER handler - each button handles its own click
            // This prevents play/pause when focus is on other buttons like Subtitles
            .focusable()
            // Qualsiasi tasto premuto resetta il timer di auto-hide: la barra resta
            // visibile finch\u00e9 l'utente sta navigando. Ritorna false per non
            // intercettare l'evento (i controlli lo ricevono normalmente).
            .onPreviewKeyEvent {
                lastKeyInteraction = System.currentTimeMillis()
                false
            }
    ) {
        // Larghezza video animata: full screen oppure mini player (a sinistra)
        val videoWidth by animateDpAsState(
            targetValue = if (isMiniPlayer) maxWidth * 0.42f else maxWidth,
            animationSpec = tween(250),
            label = "videoWidth"
        )
        
        // Video Player (Dual Engine: Media3 Pro / libmpv)
        val videoSurfaceModifier = Modifier
            .align(Alignment.CenterStart)
            .width(videoWidth)
            .graphicsLayer { alpha = surfaceAlpha.value }
            .then(
                if (isMiniPlayer) {
                    Modifier
                        .padding(start = 40.dp)
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                } else {
                    Modifier.height(maxHeight)
                }
            )

        if (activeBackend == PlayerBackend.LIBMPV) {
            AndroidView(
                factory = { context ->
                    SurfaceView(context).apply {
                        holder.addCallback(object : android.view.SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                                onMpvSurfaceReady(holder.surface)
                            }
                            override fun surfaceChanged(
                                holder: android.view.SurfaceHolder,
                                format: Int,
                                width: Int,
                                height: Int
                            ) {
                                onMpvSurfaceReady(holder.surface)
                            }
                            override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {
                                onMpvSurfaceDestroyed()
                            }
                        })
                    }
                },
                modifier = videoSurfaceModifier
            )
        } else {
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    this.player = player
                    useController = false
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    playerViewState.value = this
                }
            },
            update = { view ->
                view.player = player
                view.resizeMode = when (videoConfig.resizeMode) {
                    VideoResizeMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    VideoResizeMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    VideoResizeMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                }
                view.subtitleView?.let { subView ->
                    subView.setApplyEmbeddedStyles(false)
                    subView.setApplyEmbeddedFontSizes(false)
                    subView.setFractionalTextSize(subtitleConfig.textSize.fraction)
                    subView.setBottomPaddingFraction(subtitleConfig.position.bottomPaddingFraction)
                    val style = when (subtitleConfig.stylePreset) {
                        SubtitleStylePreset.WHITE_OUTLINE -> CaptionStyleCompat(
                            android.graphics.Color.WHITE,
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                            android.graphics.Color.BLACK,
                            null
                        )
                        SubtitleStylePreset.WHITE_BOX -> CaptionStyleCompat(
                            android.graphics.Color.WHITE,
                            android.graphics.Color.argb(170, 0, 0, 0),
                            android.graphics.Color.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_NONE,
                            android.graphics.Color.TRANSPARENT,
                            null
                        )
                        SubtitleStylePreset.YELLOW_OUTLINE -> CaptionStyleCompat(
                            android.graphics.Color.rgb(255, 235, 59),
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                            android.graphics.Color.BLACK,
                            null
                        )
                        SubtitleStylePreset.YELLOW_BOX -> CaptionStyleCompat(
                            android.graphics.Color.rgb(255, 235, 59),
                            android.graphics.Color.argb(170, 0, 0, 0),
                            android.graphics.Color.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_NONE,
                            android.graphics.Color.TRANSPARENT,
                            null
                        )
                    }
                    subView.setStyle(style)
                }
            },
            modifier = videoSurfaceModifier
        )
        }
        
        // Debug overlay: rilevamento titoli di coda (attivabile dalle impostazioni)
        if (creditsDetectionDebug) {
            Text(
                text = creditsDebugText.value,
                color = Color.Yellow,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 24.dp, end = 24.dp)
                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }

        // Loading indicator (minimal design) - centrato sul video anche in mini mode
        AnimatedVisibility(
            visible = isLoading,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.Center)
                .offset(
                    x = if (isMiniPlayer) (videoWidth - maxWidth) / 2f + 40.dp else 0.dp
                )
        ) {
            ModernLoadingIndicator()
        }
        
        // Mini player: pannello canali/categorie a destra
        if (isMiniPlayer) {
            LiveMiniPanel(
                categories = liveCategories,
                categoryIndex = liveCategoryIndex,
                channels = liveChannels,
                currentChannelId = currentChannelId,
                onCategoryChange = onCategoryChange,
                onChannelSelect = onChannelSelect,
                onExpand = onToggleMiniPlayer,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width((maxWidth - videoWidth).coerceAtLeast(0.dp))
            )
        }
        
        // Overlay "in pausa" stile Netflix (solo VOD): logo del titolo TMDB +
        // metadati. Mostrato quando il player è in pausa; si dissolve al resume.
        // Volutamente indipendente da controlsVisible: quando i controlli si nascondono
        // dopo 10s di pausa l'overlay resta a schermo.
        val showPauseInfo = pauseInfo != null && !isPlaying && !isLoading &&
            !isLiveChannel && !isMiniPlayer && nextEpisode == null
        // L'overlay è un layer composito STABILE (figlio diretto del Box), non un
        // AnimatedVisibility: così l'animazione di uscita dei controlli non può
        // riposizionarlo. Qui si gestisce SOLO la dissolvenza del layer; il blocco
        // testuale (logo/info/trama) si muove all'interno di PauseInfoOverlay,
        // mentre gli scrim di sfondo restano fissi.
        val pauseOverlayAnim = remember { Animatable(0f) }
        var pauseOverlayRendered by remember { mutableStateOf(false) }
        LaunchedEffect(showPauseInfo) {
            if (showPauseInfo) {
                pauseOverlayRendered = true
                pauseOverlayAnim.animateTo(
                    1f,
                    tween(AppAnimations.FadeEnterMs, easing = AppAnimations.Emphasized)
                )
            } else {
                pauseOverlayAnim.animateTo(0f, tween(AppAnimations.FadeExitMs))
                pauseOverlayRendered = false
            }
        }
        if (pauseOverlayRendered) {
            pauseInfo?.let { info ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .align(Alignment.TopStart)
                        .graphicsLayer { alpha = pauseOverlayAnim.value }
                ) {
                    PauseInfoOverlay(
                        info = info,
                        currentPosition = currentPosition,
                        duration = duration,
                        contentAtBottom = !controlsVisible
                    )
                }
            }
        }

        // Controls overlay
        AnimatedVisibility(
            visible = controlsVisible && !isMiniPlayer,
            enter = AppAnimations.overlayIn,
            exit = AppAnimations.overlayOut
        ) {
            ModernPlayerControls(
                title = title,
                subtitle = subtitle,
                hideTitle = showPauseInfo,
                videoQuality = videoQuality,
                currentPosition = currentPosition,
                duration = duration,
                isPlaying = isPlaying,
                isLoading = isLoading,
                onPlayPause = onPlayPause,
                onBack = onBack,
                isLiveChannel = isLiveChannel,
                isAtLiveEdge = isAtLiveEdge,
                isLiveSeekable = isLiveSeekable,
                onReturnToLive = onReturnToLive,
                onToggleMiniPlayer = onToggleMiniPlayer,
                onRestart = onRestart,
                onSubtitles = { subtitleMenuOpen = true },
                cumulativeSeekSeconds = cumulativeSeekSeconds, // Pass cumulative seconds
                onSeek = onSeek,
                onSeekConfirm = onSeekConfirm,
                onSeekCancel = onSeekCancel,
                onSeekBack = onSeekBack,
                onSeekForward = onSeekForward,
                playbackSpeed = playbackSpeed,
                onSpeedChange = onSpeedChange,
                audioTracks = audioTracks,
                currentAudioTrack = currentAudioTrack,
                onAudioTrackChange = onAudioTrackChange,
                audioConfig = audioConfig,
                onAudioMenuClick = { audioMenuOpen = true },
                videoConfig = videoConfig,
                onVideoMenuClick = { videoMenuOpen = true },
                hasNextEpisode = hasNextEpisode,
                hasPreviousEpisode = hasPreviousEpisode,
                onPlayNext = onPlayNext,
                onPlayPrevious = onPlayPrevious,
                onMarkCredits = onMarkCredits,
                onMarkIntro = onMarkIntro,
                sleepTimerMinutes = sleepTimerMinutes,
                sleepRemainingSeconds = sleepRemainingSeconds,
                onSleepTimerClick = { sleepMenuOpen = true },
                centerFocusRequester = centerFocusRequester,
                bottomFirstFocusRequester = bottomFirstFocusRequester
            )
        }

        // Dialog impostazione timer "dormire" (mezzaluna)
        if (sleepMenuOpen) {
            SleepTimerDialog(
                currentMinutes = sleepTimerMinutes,
                onSelect = { minutes ->
                    onSleepTimerSelect(minutes)
                    sleepMenuOpen = false
                },
                onDismiss = { sleepMenuOpen = false }
            )
        }

        // Dialog Audio Pro (Volume/Boost, DSP, Uscita, Delay, Tracce)
        if (audioMenuOpen) {
            AudioProDialog(
                config = audioConfig,
                formatSummary = audioFormatSummary,
                audioTracks = audioTracks,
                currentTrack = currentAudioTrack,
                onConfigChange = onAudioConfigChange,
                audioOutputDevices = audioOutputDevices,
                selectedAudioDeviceId = selectedAudioDeviceId,
                onAudioOutputDeviceSelect = onAudioOutputDeviceSelect,
                onTrackChange = { track ->
                    onAudioTrackChange(track)
                },
                onDismiss = { audioMenuOpen = false }
            )
        }

        // Dialog Video Pro (Formato, AFR, Stats for Nerds, Buffer, Decoder)
        if (videoMenuOpen) {
            VideoProDialog(
                config = videoConfig,
                onConfigChange = onVideoConfigChange,
                onDismiss = { videoMenuOpen = false }
            )
        }

        // Dialog Sottotitoli Pro (stile per proiettore, tracce incorporate, ricerca OpenSubtitles)
        if (subtitleMenuOpen) {
            SubtitlesProDialog(
                config = subtitleConfig,
                tracks = subtitleTracks,
                disabled = subtitlesDisabled,
                onConfigChange = onSubtitleConfigChange,
                onTrackSelect = onSubtitleTrackSelect,
                onSearchOnline = {
                    subtitleMenuOpen = false
                    onSubtitles()
                },
                onDismiss = { subtitleMenuOpen = false }
            )
        }

        // Overlay telemetrico non invasivo Stats for Nerds
        if (videoConfig.statsForNerdsEnabled && !isMiniPlayer) {
            StatsForNerdsOverlay(
                stats = playerStats,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 24.dp, start = 28.dp)
            )
        }
        
        // Seek indicator (always visible when seeking)
        AnimatedVisibility(
            visible = seekIndicatorVisible && cumulativeSeekSeconds != 0 && !isMiniPlayer,
            enter = fadeIn(tween(100)) + scaleIn(initialScale = 0.9f),
            exit = fadeOut(tween(200)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            ModernSeekIndicator(seconds = cumulativeSeekSeconds)
        }

        // Seek rapido a barra nascosta (D-pad sinistra/destra): stesso indicatore
        // ma transitorio, mostrato solo mentre la barra dei controlli è chiusa.
        AnimatedVisibility(
            visible = hiddenSeekSeconds != 0 && !controlsVisible && !isMiniPlayer,
            enter = fadeIn(tween(100)) + scaleIn(initialScale = 0.9f),
            exit = fadeOut(tween(200)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            ModernSeekIndicator(seconds = hiddenSeekSeconds)
        }
        
        // Skip intro overlay (sigla)
        if (showSkipIntro && !isMiniPlayer && !isLiveChannel) {
            SkipIntroOverlay(
                onClick = onSkipIntro,
                onDismiss = onDismissIntro,
                autoSkipSeconds = skipIntroAutoSeconds,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(32.dp)
            )
        }

        // Next episode overlay
        nextEpisode?.let { next ->
            ModernNextEpisodeOverlay(
                title = next.title,
                subtitle = next.subtitle,
                imageUrl = next.imageUrl,
                countdown = next.countdown,
                totalCountdown = next.totalCountdown,
                autoPlay = next.autoPlay,
                endsAtUptimeMs = next.endsAtUptimeMs,
                onPlayNext = onPlayNext,
                onCancel = onCancelNext,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(32.dp)
            )
        }
        
        // Fixed clock overlay (always visible, semi-transparent)
        if (!isMiniPlayer) {
            PlayerClockOverlay(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
            )
        }
        
        // Still Watching Overlay
        if (showStillWatching) {
            StillWatchingOverlay(
                onContinue = onStillWatchingContinue,
                onExit = onBack
            )
        }
    }
}

/**
 * Formatta i minuti in ore/minuti quando superano l'ora (es. "1h 34m").
 */
private fun formatDurationLabel(minutes: Int): String =
    if (minutes >= 60) {
        val h = minutes / 60
        val m = minutes % 60
        if (m > 0) "${h}h ${m}m" else "${h}h"
    } else "$minutes min"

/** Come [formatDurationLabel] ma con il suffisso "rimasti". */
private fun formatRemainingLabel(minutes: Int): String =
    if (minutes >= 60) {
        val h = minutes / 60
        val m = minutes % 60
        if (m > 0) "${h}h ${m}m rimasti" else "${h}h rimaste"
    } else "$minutes min rimasti"

/** Caratteri non alfanumerici rimossi per confrontare i titoli episodio "vuoti". */
private val EPISODE_TITLE_COMPACT = Regex("[^a-z0-9]")

/**
 * Titolo dell'episodio da mostrare nella riga bianca sotto "Stagione X • Episodio Y",
 * oppure `null` quando quel testo non aggiunge nulla.
 *
 * `TitleCleaner.resolveEpisodeDisplayTitle` ripiega su **"Episodio N"** quando il
 * titolo non esiste (playlist Xtream/M3U senza nomi episodio, o TMDB non ancora
 * arricchito): in quel caso la riga bianca ripeterebbe parola per parola la riga
 * accent, quindi non va mostrata. Se invece esiste un titolo vero (es. "Fallout"),
 * la riga resta.
 */
private fun episodeTitleToShow(info: PlayerPauseInfo): String? {
    val title = info.episodeTitle?.trim().orEmpty()
    if (title.isEmpty()) return null
    val number = info.episodeNumber ?: return title
    val n = number.toString()
    val compact = title.lowercase().replace(EPISODE_TITLE_COMPACT, "")
    val redundantForms = buildSet {
        add(n)
        add("0$n")
        add("episodio$n")
        add("episodio0$n")
        add("episode$n")
        add("episode0$n")
        add("ep$n")
        add("eps$n")
        info.seasonNumber?.let { add("s${it}e$n") }
    }
    return title.takeIf { compact !in redundantForms }
}

/**
 * Overlay mostrato quando il player è in pausa (stile Netflix).
 *
 * VOD soltanto. Logo del titolo TMDB (fallback al testo) centrato nella metà
 * sinistra dello schermo, con sotto i metadati: anno • durata • generi • minuti
 * rimasti (in ore/minuti quando superano l'ora). Per le serie: stagione/episodio
 * in corso, titolo dell'episodio e trama.
 * Puramente informativo: non cattura il focus (i controlli restano usabili).
 */
@Composable
private fun PauseInfoOverlay(
    info: PlayerPauseInfo,
    currentPosition: Long,
    duration: Long,
    contentAtBottom: Boolean = false
) {
    val remainingMinutes = if (duration > 0L) {
        ((duration - currentPosition) / 60000L).toInt().coerceAtLeast(0)
    } else null

    Box(modifier = Modifier.fillMaxSize()) {
        // Scrim grigio semi-trasparente: oscura lievemente il frame in pausa.
        // Gli scrim restano FISSI: si sposta solo il blocco testuale.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF232326).copy(alpha = 0.55f))
        )
        // Vignetta leggera sul lato sinistro per il contrasto del testo (no blur).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.00f to Color.Black.copy(alpha = 0.45f),
                        0.68f to Color.Transparent
                    )
                )
        )

        // Posizione del blocco testuale: centrato a sinistra quando i controlli
        // sono visibili; nell'angolo in basso a sinistra quando svaniscono.
        // Il Layout misura prima il contenuto (nessuna stima) e lo colloca con
        // una posizione animata: movimento preciso e fluido, scrim fermi.
        val bottomPaddingPx = with(LocalDensity.current) { 48.dp.toPx() }
        val positionProgress = animateFloatAsState(
            targetValue = if (contentAtBottom) 1f else 0f,
            animationSpec = tween(
                AppAnimations.OverlayEnterMs,
                easing = AppAnimations.Emphasized
            ),
            label = "pauseContentPosition"
        )
        Layout(
            content = {
                Column(
                    modifier = Modifier
                        // Blocco info un po' più largo: la riga meta sta su una sola riga
                        // e la trama si estende a destra senza andare a capo troppo presto.
                        .fillMaxWidth(0.62f)
                        .padding(horizontal = 48.dp),
                    horizontalAlignment = Alignment.Start
                ) {
                    // Logo TMDB (clear logo) allineato a sinistra, sulla stessa x dell'anno;
                    // fallback al testo.
                    if (!info.logoUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = info.logoUrl,
                            contentDescription = info.title,
                            alignment = Alignment.CenterStart,
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                            modifier = Modifier
                                .height(88.dp)
                                .fillMaxWidth(0.80f)
                        )
                    } else {
                        Text(
                            text = info.title,
                            style = MaterialTheme.typography.displaySmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Riga meta: anno • durata • generi • minuti rimasti.
                    // Per le serie i minuti rimasti vivono sulla riga stagione/episodio,
                    // così la riga meta resta su una sola riga; per i film restano qui.
                    val hasEpisodeLine = info.isSeries &&
                        info.seasonNumber != null && info.episodeNumber != null
                    val metaParts = buildList {
                        info.year?.let { add(it.toString()) }
                        info.durationMinutes?.takeIf { it > 0 }?.let { add(formatDurationLabel(it)) }
                        info.genres?.takeIf { it.isNotBlank() }?.let { add(it) }
                        if (!hasEpisodeLine) {
                            remainingMinutes?.takeIf { it > 0 }?.let { add(formatRemainingLabel(it)) }
                        }
                    }
                    if (metaParts.isNotEmpty()) {
                        Text(
                            text = metaParts.joinToString("   •   "),
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White.copy(alpha = 0.88f),
                            fontWeight = FontWeight.Medium,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    // Serie: stagione/episodio in corso (+ minuti rimasti sulla stessa
                    // riga, in bianco e con lo stesso corpo) + titolo episodio + trama
                    if (hasEpisodeLine) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Stagione ${info.seasonNumber}   •   Episodio ${info.episodeNumber}",
                                style = MaterialTheme.typography.titleMedium,
                                color = WaveStreamColors.Accent,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Start
                            )
                            remainingMinutes?.takeIf { it > 0 }?.let { mins ->
                                Spacer(modifier = Modifier.width(14.dp))
                                Text(
                                    text = "•   ${formatRemainingLabel(mins)}",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White.copy(alpha = 0.88f),
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        episodeTitleToShow(info)?.let { epTitle ->
                            // Staccato dalla riga stagione/episodio (gap + interlinea più
                            // ariosa) così risulta più legato alla trama che segue.
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = epTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 26.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    // Trama: per i film è quella del film, per le serie quella dell'episodio
                    // in corso (fallback alla trama della serie).
                    info.plot?.takeIf { it.isNotBlank() }?.let { plot ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = plot,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.8f),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                            maxLines = 6,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxSize()
        ) { measurables, constraints ->
            val placeable = measurables.first().measure(
                constraints.copy(minWidth = 0, minHeight = 0)
            )
            val containerHeight = constraints.maxHeight
            val centeredTop = ((containerHeight - placeable.height) / 2).coerceAtLeast(0)
            val bottomTop = (containerHeight - placeable.height -
                bottomPaddingPx.toInt()).coerceAtLeast(0)
            val top = centeredTop +
                ((bottomTop - centeredTop) * positionProgress.value).toInt()
            layout(constraints.maxWidth, containerHeight) {
                placeable.placeRelative(0, top)
            }
        }
    }
}

/**
 * Overlay "Stai ancora guardando?".
 *
 * Implementato come Dialog (non un semplice Box): un Dialog ha una propria
 * window che cattura TUTTI gli eventi del telecomando e il focus. Prima, con
 * un Box dentro la schermata del player, il D-pad continuava a finire sui
 * controlli sottostanti e i pulsanti non erano raggiungibili.
 */
@Composable
private fun StillWatchingOverlay(
    onContinue: () -> Unit,
    onExit: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }

    Dialog(
        onDismissRequest = { /* catch requests: si esce solo con i pulsanti */ },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center
    ) {
        GlassSurface(
            shape = RoundedCornerShape(24.dp),
            fill = GlassTokens.SurfaceFillStrong,
            stroke = GlassTokens.StrokeGradient,
            strokeWidth = 1.dp
        ) {
        Column(
            modifier = Modifier.padding(horizontal = 40.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Text(
                text = "Stai ancora guardando?",
                style = MaterialTheme.typography.displaySmall,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
            
            Text(
                text = "Hai guardato 3 episodi di fila.",
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White.copy(alpha = 0.7f)
            )
            
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Primary Button: Continue
                Button(
                    onClick = onContinue,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WaveStreamColors.Accent,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.focusRequester(focusRequester)
                ) {
                    Text("Continua a guardare")
                }
                
                // Secondary Button: Exit
                OutlinedButton(
                    onClick = onExit,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = Color.White
                    ),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.5f))
                ) {
                    Text("Esci")
                }
            }
        }
        }
    }
    }

    // Il focus va richiesto dopo che il Dialog è composto e agganciato:
    // un singolo tentativo con delay fisso poteva fallire e lasciare il
    // telecomando "nel vuoto". Retry brevi finché il bottone risponde.
    LaunchedEffect(Unit) {
        repeat(10) {
            delay(50)
            if (runCatching { focusRequester.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
}

/**
 * Netflix-style player controls
 * - Title at top left with back button
 * - Play/pause at bottom left next to progress bar
 * - Additional controls at bottom right below progress bar
 */
@Composable
private fun ModernPlayerControls(
    title: String,
    subtitle: String?,
    hideTitle: Boolean = false,
    videoQuality: String? = null,
    currentPosition: Long,
    duration: Long,
    isPlaying: Boolean,
    isLoading: Boolean,
    onPlayPause: () -> Unit,
    onBack: () -> Unit,
    isLiveChannel: Boolean,
    isAtLiveEdge: Boolean,
    isLiveSeekable: Boolean,
    onReturnToLive: () -> Unit,
    onToggleMiniPlayer: () -> Unit,
    onRestart: () -> Unit,
    onSubtitles: () -> Unit,
    cumulativeSeekSeconds: Int,
    onSeek: (Int) -> Unit,
    onSeekConfirm: () -> Unit,
    onSeekCancel: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    playbackSpeed: Float,
    onSpeedChange: () -> Unit,
    audioTracks: List<AudioTrackInfo>,
    currentAudioTrack: Int,
    onAudioTrackChange: (AudioTrackInfo) -> Unit,
    audioConfig: WaveAudioConfig,
    onAudioMenuClick: () -> Unit,
    videoConfig: WaveVideoConfig,
    onVideoMenuClick: () -> Unit,
    hasNextEpisode: Boolean,
    hasPreviousEpisode: Boolean,
    onPlayNext: () -> Unit,
    onPlayPrevious: () -> Unit,
    onMarkCredits: () -> Unit,
    onMarkIntro: () -> Unit,
    sleepTimerMinutes: Int,
    sleepRemainingSeconds: Long,
    onSleepTimerClick: () -> Unit,
    centerFocusRequester: FocusRequester,
    bottomFirstFocusRequester: FocusRequester
) {
    Box(modifier = Modifier.fillMaxSize()) {
        // ====================================================================
        // P1 — Guscio: scrim verticali coerenti (SrcOver, una sola passata).
        // NIENTE blur/Offscreen sopra il video (vincolo di performance 2.2).
        // Sfumano fino a trasparente: nessun bordo orizzontale netto.
        // ====================================================================
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.34f)
                .background(
                    Brush.verticalGradient(
                        0.00f to Color.Black.copy(alpha = 0.80f),
                        0.40f to Color.Black.copy(alpha = 0.42f),
                        0.72f to Color.Black.copy(alpha = 0.12f),
                        1.00f to Color.Transparent
                    )
                )
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.52f)
                .background(
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.32f to Color.Black.copy(alpha = 0.26f),
                        0.62f to Color.Black.copy(alpha = 0.72f),
                        1.00f to Color.Black.copy(alpha = 0.94f)
                    )
                )
        )

        // Top area with floating title (no opaque bar - modern floating style)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Back button
            ModernIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Indietro",
                onClick = onBack,
                size = 44.dp
            )
            
            // Title and subtitle - floating text with shadow.
            // Nascosti quando è visibile l'overlay "in pausa" (mostra il logo TMDB).
            if (!hideTitle) {
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            shadow = androidx.compose.ui.graphics.Shadow(
                                color = Color.Black.copy(alpha = 0.8f),
                                offset = androidx.compose.ui.geometry.Offset(1f, 1f),
                                blurRadius = 6f
                            )
                        ),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                    subtitle?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                shadow = androidx.compose.ui.graphics.Shadow(
                                    color = Color.Black.copy(alpha = 0.8f),
                                    offset = androidx.compose.ui.geometry.Offset(1f, 1f),
                                    blurRadius = 4f
                                )
                            ),
                            color = Color.White.copy(alpha = 0.7f)
                        )
                    }
                }
            }

            // Qualità video reale, allineata a destra (lato opposto del titolo).
            // Fa parte dell'overlay dei controlli: sparisce con barra e titolo.
            if (videoQuality != null) {
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = videoQuality,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        shadow = androidx.compose.ui.graphics.Shadow(
                            color = Color.Black.copy(alpha = 0.8f),
                            offset = androidx.compose.ui.geometry.Offset(1f, 1f),
                            blurRadius = 4f
                        )
                    ),
                    color = Color.White.copy(alpha = 0.7f),
                    fontWeight = FontWeight.Medium
                )
            }
        }
        
        // Bottom controls - Netflix style layout.
        // La barra principale (play, tempo, progresso) resta libera sullo scrim;
        // solo i comandi secondari stanno in una capsula floating in basso a destra.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = 40.dp, vertical = 24.dp)
        ) {
            // Main row: Restart + Play/Pause button + Time + Progress bar + Duration
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Live: bottone "Torna al live" con icona LIVE lampeggiante.
                // VOD: Restart Button (Bottom Left) - Expands on focus
                if (isLiveChannel) {
                    LiveButton(
                        isAtLiveEdge = isAtLiveEdge,
                        onClick = onReturnToLive
                    )
                } else {
                    RestartButton(onClick = onRestart)
                }

                // Timeshift live: indietro di 10s (solo se lo stream ha una
                // finestra DVR/seekable; i .ts progressivi non lo supportano).
                if (isLiveChannel && isLiveSeekable) {
                    LiveSkipButton(
                        icon = Icons.Default.Replay10,
                        contentDescription = "Indietro di 10 secondi",
                        onClick = onSeekBack
                    )
                }

                // Play/Pause button (LEFT - Netflix style)
                if (!isLoading) {
                    NetflixPlayPauseButton(
                        isPlaying = isPlaying,
                        onClick = onPlayPause,
                        focusRequester = centerFocusRequester
                    )
                }

                // Timeshift live: avanti di 10s (fino al bordo del diretto)
                if (isLiveChannel && isLiveSeekable) {
                    LiveSkipButton(
                        icon = Icons.Default.Forward10,
                        contentDescription = "Avanti di 10 secondi",
                        onClick = onSeekForward
                    )
                }
                
                // Current time (updates during seek to show preview position)
                val displayPosition = if (cumulativeSeekSeconds != 0) {
                    (currentPosition + cumulativeSeekSeconds * 1000L).coerceIn(0, duration)
                } else {
                    currentPosition
                }
                Text(
                    text = formatTime(displayPosition),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.9f),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.width(60.dp)
                )
                
                // Progress bar (takes remaining space)
                ModernProgressBar(
                    currentPosition = currentPosition,
                    duration = duration,
                    cumulativeSeekSeconds = cumulativeSeekSeconds,
                    onSeek = onSeek,
                    onSeekConfirm = onSeekConfirm,
                    onSeekCancel = onSeekCancel,
                    modifier = Modifier.weight(1f)
                )
                
                // Duration / Remaining time (per i live: badge LIVE o offset dal diretto)
                if (isLiveChannel) {
                    if (isAtLiveEdge) {
                        LiveEdgeBadge()
                    } else {
                        val remaining = duration - displayPosition
                        Text(
                            text = "-${formatTime(remaining.coerceAtLeast(0))}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.9f),
                            fontWeight = FontWeight.Medium
                        )
                    }
                } else {
                    val remaining = duration - displayPosition
                    Text(
                        text = "${formatTime(duration)} / -${formatTime(remaining.coerceAtLeast(0))}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.9f),
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(12.dp))
            
            // Secondary row: comandi in basso a destra, dentro una capsula in vetro
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassSurface(
                    shape = RoundedCornerShape(18.dp),
                    fill = GlassTokens.SurfaceFill,
                    stroke = GlassTokens.StrokeGradient,
                    strokeWidth = 1.dp
                ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Speed button
                    ModernPillButton(
                        text = "${playbackSpeed}x",
                        onClick = onSpeedChange,
                        focusRequester = bottomFirstFocusRequester
                    )
                    
                    // Audio Pro (sempre visibile: Volume/Boost, DSP, Uscita, Sync, Tracce)
                    ModernAudioProButton(
                        audioConfig = audioConfig,
                        onClick = onAudioMenuClick
                    )

                    // Video Pro (Formato, AFR, Stats for Nerds, Buffer, Decoder)
                    ModernVideoProButton(
                        videoConfig = videoConfig,
                        onClick = onVideoMenuClick
                    )
                    
                    // Subtitles
                    ModernIconButton(
                        icon = Icons.Default.Subtitles,
                        contentDescription = "Sottotitoli",
                        onClick = onSubtitles,
                        size = 32.dp
                    )

                    // Timer "dormire" (mezzaluna): pausa + uscita automatica
                    ModernSleepTimerButton(
                        activeMinutes = sleepTimerMinutes,
                        remainingSeconds = sleepRemainingSeconds,
                        onClick = onSleepTimerClick
                    )

                    // Fase 1 — Marker manuali (solo VOD/serie): inizio titoli di coda e sigla
                    if (!isLiveChannel) {
                        ModernIconButton(
                            icon = Icons.Default.BookmarkAdd,
                            contentDescription = "Segna inizio titoli di coda",
                            onClick = onMarkCredits,
                            size = 32.dp
                        )
                        ModernIconButton(
                            icon = Icons.Default.PlaylistAdd,
                            contentDescription = "Segna inizio sigla",
                            onClick = onMarkIntro,
                            size = 32.dp
                        )
                    }
                    
                    // Mini player con lista canali (solo live)
                    if (isLiveChannel) {
                        ModernIconButton(
                            icon = Icons.Default.Apps,
                            contentDescription = "Lista canali",
                            onClick = onToggleMiniPlayer,
                            size = 32.dp
                        )
                    }
                    
                    // Previous episode button (for series)
                    if (hasPreviousEpisode) {
                        ModernPreviousButton(onClick = onPlayPrevious)
                    }
                    
                    // Next episode button (for series)
                    if (hasNextEpisode) {
                        ModernNextButton(onClick = onPlayNext)
                    }
                }
                }
            }
        }
    }
}

/**
 * Expanding Restart Button
 * Shows text "Dall'inizio" when focused
 */
@Composable
private fun RestartButton(onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    
    val backgroundColor by animateColorAsState(
        targetValue = if (isFocused) GlassTokens.SurfaceFillFocused else Color.White.copy(alpha = 0.2f),
        label = "bg"
    )
    
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1f,
        animationSpec = AppAnimations.SpringGlass,
        label = "scale"
    )

    Row(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(backgroundColor)
            .border(
                width = if (isFocused) 1.5.dp else 0.dp,
                color = if (isFocused) WaveStreamColors.Accent else Color.Transparent,
                shape = RoundedCornerShape(24.dp)
            )
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .animateContentSize(), // Animate width change
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.SkipPrevious,
            contentDescription = "Ricomincia",
            tint = Color.White,
            modifier = Modifier.size(24.dp)
        )
        
        if (isFocused) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Dall'inizio",
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

/**
 * Colore rosso "broadcast" usato per l'identità LIVE (come Sky/DAZN)
 */
private val LiveRed = Color(0xFFE8112D)

/**
 * Bottone "Torna al live" (solo canali live):
 * - icona LIVE che lampeggia SEMPRE (anche sul diretto)
 * - sempre focusabile: premuto riporta al bordo del diretto
 * - dietro al diretto si accende in rosso ed espande "Torna al live"
 */
@Composable
private fun LiveButton(
    isAtLiveEdge: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val backgroundColor by animateColorAsState(
        targetValue = when {
            isFocused && !isAtLiveEdge -> LiveRed
            isFocused -> GlassTokens.SurfaceFillFocused
            isAtLiveEdge -> Color.Transparent
            else -> Color.White.copy(alpha = 0.2f)
        },
        label = "liveBg"
    )

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1f,
        animationSpec = AppAnimations.SpringGlass,
        label = "scale"
    )

    Row(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(backgroundColor)
            .border(
                width = if (isFocused && isAtLiveEdge) 1.5.dp else 0.dp,
                color = if (isFocused && isAtLiveEdge) WaveStreamColors.Accent else Color.Transparent,
                shape = RoundedCornerShape(24.dp)
            )
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .animateContentSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        LiveIcon(
            tint = LiveRed,
            pulsing = true,
            modifier = Modifier.size(24.dp)
        )

        val label = when {
            !isAtLiveEdge -> "Torna al live"
            isFocused -> "In diretta"
            else -> null
        }
        if (label != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

/**
 * Bottone timeshift per i canali live (indietro/avanti).
 * Stile circolare, si accende sull'accent quando è a fuoco.
 */
@Composable
private fun LiveSkipButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val backgroundColor by animateColorAsState(
        targetValue = if (isFocused) GlassTokens.SurfaceFillFocused else Color.White.copy(alpha = 0.2f),
        label = "skipBg"
    )
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.1f else 1f,
        animationSpec = AppAnimations.SpringGlass,
        label = "skipScale"
    )

    Box(
        modifier = Modifier
            .size(48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(backgroundColor)
            .border(
                width = if (isFocused) 1.5.dp else 0.dp,
                color = if (isFocused) WaveStreamColors.Accent else Color.Transparent,
                shape = CircleShape
            )
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(26.dp)
        )
    }
}

/**
 * Badge "LIVE" mostrato accanto alla barra quando si è sul diretto
 */
@Composable
private fun LiveEdgeBadge() {
    val pulse = rememberInfiniteTransition(label = "liveBadge")
    val alpha by pulse.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "alpha"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        LiveIcon(
            tint = LiveRed,
            pulsing = true,
            modifier = Modifier
                .size(18.dp)
                .graphicsLayer { this.alpha = alpha }
        )
        Text(
            text = "LIVE",
            style = MaterialTheme.typography.labelLarge,
            color = LiveRed,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp
        )
    }
}

/**
 * Icona "live" (pallino con archi di diffusione, stile broadcast)
 * disegnata via Canvas per non dipendere da drawable
 */
@Composable
private fun LiveIcon(
    tint: Color,
    pulsing: Boolean,
    modifier: Modifier = Modifier
) {
    val pulse = rememberInfiniteTransition(label = "liveIcon")
    val arcAlpha by pulse.animateFloat(
        initialValue = 0.5f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "arcAlpha"
    )

    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val stroke = Stroke(width = size.width * 0.11f, cap = StrokeCap.Round)

        // Pallino centrale
        drawCircle(
            color = tint,
            radius = size.width * 0.15f,
            center = center
        )

        // Due archi per lato (destra e sinistra)
        listOf(0.30f, 0.46f).forEach { radiusFactor ->
            val radius = size.width * radiusFactor
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2f, radius * 2f)
            val alpha = if (pulsing) arcAlpha else 1f

            // Arco destro
            drawArc(
                color = tint.copy(alpha = alpha),
                startAngle = -55f,
                sweepAngle = 110f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = stroke
            )
            // Arco sinistro
            drawArc(
                color = tint.copy(alpha = alpha),
                startAngle = 125f,
                sweepAngle = 110f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = stroke
            )
        }
    }
}

/**
 * Info ridotta di un canale per la lista del mini player
 */
data class MiniChannelInfo(
    val id: Long,
    val name: String,
    val logoUrl: String? = null
)

/**
 * Pannello laterale del mini player live:
 * - in alto: tasto espandi + selettore categoria con frecce ‹ ›
 * - sotto: lista dei canali della categoria corrente
 */
@Composable
private fun LiveMiniPanel(
    categories: List<String>,
    categoryIndex: Int,
    channels: List<MiniChannelInfo>,
    currentChannelId: Long,
    onCategoryChange: (Int) -> Unit,
    onChannelSelect: (Long) -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listFocusRequester = remember { FocusRequester() }
    val focusIndex = channels.indexOfFirst { it.id == currentChannelId }.let { if (it >= 0) it else 0 }
    
    // Focus sulla lista quando si apre il mini player o cambia categoria
    LaunchedEffect(channels) {
        if (channels.isNotEmpty()) {
            delay(120)
            try {
                listFocusRequester.requestFocus()
            } catch (_: Exception) {
            }
        }
    }
    
    Column(
        modifier = modifier
            .background(Color(0xF2101418))
            .drawBehind {
                // Limite sinistro sfumato: nessun bordo netto (design language).
                val w = 1.5.dp.toPx()
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = 0.16f),
                            Color.Transparent
                        )
                    ),
                    topLeft = Offset(0f, 0f),
                    size = Size(w, size.height)
                )
            }
            .padding(horizontal = 28.dp, vertical = 24.dp)
    ) {
        // Header: espandi + switch categoria con frecce
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ModernIconButton(
                icon = Icons.Default.Fullscreen,
                contentDescription = "Espandi player",
                onClick = onExpand,
                size = 44.dp
            )
            
            Spacer(modifier = Modifier.weight(1f))
            
            // Freccia categoria precedente
            ModernIconButton(
                icon = Icons.Default.ChevronLeft,
                contentDescription = "Categoria precedente",
                onClick = { onCategoryChange(categoryIndex - 1) },
                size = 40.dp
            )
            
            // Nome categoria corrente
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.widthIn(max = 220.dp)
            ) {
                Text(
                    text = "CATEGORIA ${categoryIndex + 1}/${categories.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = WaveStreamColors.Accent,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    maxLines = 1
                )
                Text(
                    text = categories.getOrNull(categoryIndex) ?: "",
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            
            // Freccia categoria successiva
            ModernIconButton(
                icon = Icons.Default.ChevronRight,
                contentDescription = "Categoria successiva",
                onClick = { onCategoryChange(categoryIndex + 1) },
                size = 40.dp
            )
            
            Spacer(modifier = Modifier.weight(1f))
        }
        
        Spacer(modifier = Modifier.height(8.dp))
        
        Text(
            text = "${channels.size} canali",
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.5f)
        )
        
        Spacer(modifier = Modifier.height(8.dp))
        
        // Lista canali della categoria
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            itemsIndexed(channels, key = { _, ch -> ch.id }) { index, channel ->
                MiniChannelRow(
                    channel = channel,
                    selected = channel.id == currentChannelId,
                    onClick = { onChannelSelect(channel.id) },
                    modifier = if (index == focusIndex) {
                        Modifier.focusRequester(listFocusRequester)
                    } else {
                        Modifier
                    }
                )
            }
        }
    }
}

/**
 * Riga canale della lista mini player
 */
@Composable
private fun MiniChannelRow(
    channel: MiniChannelInfo,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    
    val backgroundColor by animateColorAsState(
        targetValue = when {
            isFocused -> GlassTokens.SurfaceFillFocused
            selected -> Color.White.copy(alpha = 0.14f)
            else -> Color.Transparent
        },
        label = "channelRowBg"
    )
    
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(backgroundColor)
            .border(
                width = if (isFocused) 1.5.dp else 0.dp,
                color = if (isFocused) WaveStreamColors.Accent else Color.Transparent,
                shape = RoundedCornerShape(12.dp)
            )
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Logo canale
        if (channel.logoUrl != null) {
            AsyncImage(
                model = channel.logoUrl,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                modifier = Modifier
                    .size(width = 72.dp, height = 40.dp)
                    .clip(RoundedCornerShape(6.dp))
            )
        } else {
            Box(
                modifier = Modifier
                    .size(width = 72.dp, height = 40.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Tv,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.6f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        
        Text(
            text = channel.name,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        
        if (selected) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = "In riproduzione",
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * Netflix-style play/pause button (smaller, inline with progress bar)
 */
@Composable
private fun NetflixPlayPauseButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.15f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "scale"
    )
    
    Box(
        modifier = Modifier
            .size(48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(Color.White)
            .border(
                width = if (isFocused) 3.dp else 0.dp,
                color = if (isFocused) WaveStreamColors.Accent else Color.Transparent,
                shape = CircleShape
            )
            .focusRequester(focusRequester)
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = if (isPlaying) "Pausa" else "Play",
            tint = Color.Black,
            modifier = Modifier.size(28.dp)
        )
    }
}

/**
 * Modern progress bar with sleek thumb
 */
@Composable
private fun ModernProgressBar(
    currentPosition: Long,
    duration: Long,
    cumulativeSeekSeconds: Int,
    onSeek: (Int) -> Unit,
    onSeekConfirm: () -> Unit,
    onSeekCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Calculate preview position if seeking
    val effectivePosition = if (cumulativeSeekSeconds != 0) {
        (currentPosition + cumulativeSeekSeconds * 1000L).coerceIn(0, duration)
    } else {
        currentPosition
    }

    val progress = if (duration > 0) effectivePosition.toFloat() / duration.toFloat() else 0f
    
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    
    // Seek Mode State
    var isSeekModeActive by remember { mutableStateOf(false) }
    
    // Reset seek mode if focus is lost
    LaunchedEffect(isFocused) {
        if (!isFocused && isSeekModeActive) {
            isSeekModeActive = false
            onSeekCancel()
        }
    }
    
    val barHeight by animateDpAsState(
        targetValue = if (isFocused) 14.dp else 6.dp, // Traccia più spessa e leggibile
        animationSpec = tween(150),
        label = "barHeight"
    )
    
    val thumbScale by animateFloatAsState(
        targetValue = if (isSeekModeActive) 1.4f else if (isFocused) 1.15f else 0.8f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "thumbScale"
    )
    
    val thumbColor by animateColorAsState(
        targetValue = if (isSeekModeActive || isFocused) WaveStreamColors.Accent else Color.White,
        label = "thumbColor"
    )
    
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(30.dp) // Incresed hit area
            .onKeyEvent { keyEvent ->
                if (!isFocused) return@onKeyEvent false
                
                if (keyEvent.type == KeyEventType.KeyDown) {
                    when (keyEvent.key) {
                        // Key.DirectionCenter and Key.Enter are handled by clickable modifier
                        Key.DirectionLeft -> {
                            if (isSeekModeActive) {
                                onSeek(-10) // Seek backward 10s
                                return@onKeyEvent true
                            }
                        }
                        Key.DirectionRight -> {
                            if (isSeekModeActive) {
                                onSeek(10) // Seek forward 10s
                                return@onKeyEvent true
                            }
                        }
                        Key.Back -> {
                             if (isSeekModeActive) {
                                 isSeekModeActive = false
                                 onSeekCancel()
                                 return@onKeyEvent true
                             }
                        }
                    }
                }
                false
            }
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null, 
                onClick = { 
                    // Click handling duplicated here just in case, but onKeyEvent usually handles D-pad center
                    isSeekModeActive = !isSeekModeActive
                    if (!isSeekModeActive) {
                         onSeekConfirm()
                    }
                }
            ),
        contentAlignment = Alignment.CenterStart
    ) {
        // Background track — Aurora: più discreta, la luce sta sul fill
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(barHeight)
                .clip(RoundedCornerShape(3.dp))
                .background(Color.White.copy(alpha = 0.18f))
        )
        
        // Progress fill with gradient
        Box(
            modifier = Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(barHeight)
                .clip(RoundedCornerShape(3.dp))
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            WaveStreamColors.Accent.copy(alpha = 0.8f),
                            WaveStreamColors.Accent
                        )
                    )
                )
        )
        
    // Thumb indicator (Pallino) - centered exactly at progress point
    val thumbOffset = (maxWidth * progress.coerceIn(0f, 1f) - 12.dp).coerceAtLeast(0.dp)
    Box(
        modifier = Modifier
            .offset(x = thumbOffset)
            .size(24.dp)
            .align(Alignment.CenterStart)
            .graphicsLayer {
                scaleX = thumbScale
                scaleY = thumbScale
            }
            .background(thumbColor, CircleShape)
            .then(
                if (isFocused || isSeekModeActive) {
                    Modifier.border(2.dp, if (isSeekModeActive) Color.White else WaveStreamColors.Accent, CircleShape)
                } else Modifier
            )
            .then(
                if (isSeekModeActive) {
                    Modifier.shadow(8.dp, CircleShape, spotColor = WaveStreamColors.Accent)
                } else Modifier
            )
    )
}
}

/**
 * Modern play/pause button with clean design
 */
@Composable
private fun ModernPlayPauseButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.15f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "scale"
    )
    
    val backgroundColor by animateColorAsState(
        targetValue = if (isFocused) GlassTokens.SurfaceFillFocused else GlassTokens.SurfaceFill,
        animationSpec = tween(150),
        label = "bg"
    )

    val borderColor by animateColorAsState(
        targetValue = if (isFocused) WaveStreamColors.Accent else Color.White.copy(alpha = 0.25f),
        animationSpec = tween(150),
        label = "border"
    )
    
    Box(
        modifier = Modifier
            .size(80.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(backgroundColor)
            .border(
                width = 2.dp,
                color = borderColor,
                shape = CircleShape
            )
            .focusRequester(focusRequester)
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = if (isPlaying) "Pausa" else "Play",
            tint = Color.White,
            modifier = Modifier.size(40.dp)
        )
    }
}

/**
 * Modern icon button
 */
@Composable
private fun ModernIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    size: Dp = 44.dp,
    focusRequester: FocusRequester? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.1f else 1f,
        animationSpec = AppAnimations.SpringCardFocus,
        label = "scale"
    )

    Box(
        modifier = Modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(if (isFocused) GlassTokens.SurfaceFillFocused else Color.Transparent)
            .border(
                width = if (isFocused) 1.5.dp else 0.dp,
                color = if (isFocused) WaveStreamColors.Accent else Color.Transparent,
                shape = CircleShape
            )
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(size * 0.55f)
        )
    }
}

/**
 * Bottone "timer dormire" (icona mezzaluna).
 *
 * Quando il timer è attivo mostra il tempo residuo (es. "42m" / "1h 05m") e
 * si accende sull'accent; al focus si espande con l'etichetta. Premendolo si
 * apre il menu di scelta della durata.
 */
@Composable
private fun ModernSleepTimerButton(
    activeMinutes: Int,
    remainingSeconds: Long,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isActive = activeMinutes > 0

    val backgroundColor by animateColorAsState(
        targetValue = when {
            isFocused -> GlassTokens.SurfaceFillFocused
            isActive -> Color.White.copy(alpha = 0.25f)
            else -> Color.Transparent
        },
        label = "sleepBg"
    )

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1f,
        animationSpec = AppAnimations.SpringGlass,
        label = "sleepScale"
    )

    // Secondi -> testo compatto: 42m, 1h 05m
    val remainingLabel = remember(remainingSeconds) {
        val totalMinutes = (remainingSeconds.coerceAtLeast(0L) + 59L) / 60L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        if (hours > 0L) String.format(java.util.Locale.ITALY, "%dh %02dm", hours, minutes)
        else String.format(java.util.Locale.ITALY, "%dm", minutes)
    }

    Row(
        modifier = Modifier
            .height(32.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(18.dp))
            .background(backgroundColor)
            .border(
                width = if (isFocused) 1.5.dp else 0.dp,
                color = if (isFocused) WaveStreamColors.Accent else Color.Transparent,
                shape = RoundedCornerShape(18.dp)
            )
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Bedtime,
            contentDescription = "Timer spegnimento",
            tint = Color.White,
            modifier = Modifier.size(20.dp)
        )

        if (isActive) {
            Text(
                text = remainingLabel,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        } else if (isFocused) {
            Text(
                text = "Timer",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

/**
 * Menu del timer "dormire": durate 10/30/45 min, 1h, 1h 30, 2h + disattivazione.
 */
@Composable
private fun SleepTimerDialog(
    currentMinutes: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val options = listOf(
        0 to "Disattivato",
        10 to "10 minuti",
        30 to "30 minuti",
        45 to "45 minuti",
        60 to "1 ora",
        90 to "1 ora e 30 minuti",
        120 to "2 ore"
    )

    val selectedFocusRequester = remember { FocusRequester() }
    val rootFocusRequester = remember { FocusRequester() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        // Il contenuto DEVE riempire la finestra del dialog: con
        // usePlatformDefaultWidth=false una Column "stretta" lascia la finestra
        // senza un nodo focusabile e i tasti restano al player sottostante
        // (dialog bloccato, back ignorato). Stesso pattern di StillWatchingOverlay.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.7f))
                .focusRequester(rootFocusRequester)
                .focusable()
                // Back / Esc: annulla il menu anche se il focus e' sul contenitore
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown &&
                        (event.key == Key.Back || event.key == Key.Escape)
                    ) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            GlassSurface(
                shape = RoundedCornerShape(20.dp),
                fill = GlassTokens.SurfaceFillStrong,
                stroke = GlassTokens.StrokeGradient,
                strokeWidth = 1.dp,
                modifier = Modifier.width(380.dp)
            ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(bottom = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Bedtime,
                        contentDescription = null,
                        tint = WaveStreamColors.Accent,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "Timer spegnimento",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }

                options.forEach { (minutes, label) ->
                    val selected = minutes == currentMinutes
                    SleepTimerOptionRow(
                        label = label,
                        selected = selected,
                        onClick = { onSelect(minutes) },
                        modifier = if (selected) {
                            Modifier.focusRequester(selectedFocusRequester)
                        } else {
                            Modifier
                        }
                    )
                }
            }
            }
        }
    }

    // 1) porta il focus sulla finestra del dialog, poi 2) sulla voce selezionata.
    LaunchedEffect(Unit) {
        // requestFocus() non ritorna un Boolean in questa versione di Compose:
        // lancia se il nodo non è ancora agganciato. Quindi si ritenta finché
        // il FocusRequester del contenitore non è pronto, poi si passa alla voce.
        repeat(15) {
            delay(50)
            val attached = runCatching { rootFocusRequester.requestFocus() }.isSuccess
            if (attached) {
                delay(30)
                runCatching { selectedFocusRequester.requestFocus() }
                return@LaunchedEffect
            }
        }
    }
}

/**
 * Pulsante compatto "Audio Pro" nella barra controlli (sempre visibile).
 */
@Composable
private fun ModernAudioProButton(
    audioConfig: WaveAudioConfig,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isBoosted = audioConfig.volumePercent > 100
    val isCustomPreset = audioConfig.preset != AudioPreset.STANDARD

    val labelText = buildString {
        append("${audioConfig.volumePercent}%")
        if (isCustomPreset) {
            append(" · ")
            append(
                when (audioConfig.preset) {
                    AudioPreset.DIALOGUE_BOOST -> "Voci"
                    AudioPreset.NIGHT_MODE -> "Notte"
                    AudioPreset.CINEMA -> "Cinema"
                    AudioPreset.STANDARD -> ""
                }
            )
        }
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(
                when {
                    isFocused -> WaveStreamColors.Accent
                    isBoosted || isCustomPreset -> WaveStreamColors.Accent.copy(alpha = 0.25f)
                    else -> Color.White.copy(alpha = 0.1f)
                }
            )
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) Color.White else if (isBoosted) WaveStreamColors.Accent.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.18f),
                shape = RoundedCornerShape(20.dp)
            )
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
            contentDescription = "Audio Pro",
            tint = Color.White,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = labelText,
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/**
 * Dialog "Audio Pro" per WavePlayerEngine:
 * - Volume / Boost (0..200% con soft-limiter anti-clipping)
 * - Profili DSP (Standard, Dialoghi+, Notte DRC, Cinema)
 * - Modalità Uscita (Stereo PCM Pro DSP / Passthrough HDMI)
 * - Ritardo Audio Sync (0..500 ms)
 * - Selezione Tracce Audio con badge codec/canali
 */
@Composable
private fun AudioProDialog(
    config: WaveAudioConfig,
    formatSummary: String,
    audioTracks: List<AudioTrackInfo>,
    currentTrack: Int,
    onConfigChange: (WaveAudioConfig) -> Unit,
    audioOutputDevices: List<AudioOutputDeviceOption>,
    selectedAudioDeviceId: Int?,
    onAudioOutputDeviceSelect: (AudioOutputDeviceOption) -> Unit,
    onTrackChange: (AudioTrackInfo) -> Unit,
    onDismiss: () -> Unit
) {
    val rootFocusRequester = remember { FocusRequester() }
    val firstControlFocusRequester = remember { FocusRequester() }
    val scrollState = rememberScrollState()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .focusRequester(rootFocusRequester)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown &&
                        (event.key == Key.Back || event.key == Key.Escape)
                    ) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            GlassSurface(
                shape = RoundedCornerShape(20.dp),
                fill = GlassTokens.SurfaceFillStrong,
                stroke = GlassTokens.StrokeGradient,
                strokeWidth = 1.dp,
                modifier = Modifier
                    .width(560.dp)
                    .heightIn(max = 620.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Header + badge formato rilevato
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = null,
                                tint = WaveStreamColors.Accent,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = "Audio Pro",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (formatSummary.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.White.copy(alpha = 0.12f))
                                    .border(
                                        1.dp,
                                        Color.White.copy(alpha = 0.18f),
                                        RoundedCornerShape(10.dp)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = formatSummary,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.92f),
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    // 1. Volume / Boost (0..200%)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Volume & Boost DSP",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AudioProStepperButton(
                                label = "−",
                                onClick = {
                                    onConfigChange(
                                        config.copy(
                                            volumePercent = (config.volumePercent - WaveAudioConfig.VOLUME_STEP)
                                                .coerceIn(WaveAudioConfig.MIN_VOLUME_PERCENT, WaveAudioConfig.MAX_VOLUME_PERCENT)
                                        )
                                    )
                                },
                                modifier = Modifier.focusRequester(firstControlFocusRequester)
                            )

                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${config.volumePercent}%",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = if (config.volumePercent > 100) WaveStreamColors.Accent else Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                                if (config.volumePercent > 100) {
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(WaveStreamColors.Accent.copy(alpha = 0.25f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = "BOOST",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = WaveStreamColors.Accent,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }

                            AudioProStepperButton(
                                label = "+",
                                onClick = {
                                    onConfigChange(
                                        config.copy(
                                            volumePercent = (config.volumePercent + WaveAudioConfig.VOLUME_STEP)
                                                .coerceIn(WaveAudioConfig.MIN_VOLUME_PERCENT, WaveAudioConfig.MAX_VOLUME_PERCENT)
                                        )
                                    )
                                }
                            )
                        }
                        if (config.outputMode == AudioOutputMode.AUTO_PASSTHROUGH && config.volumePercent > 100) {
                            Text(
                                text = "In modalità Passthrough il boost DSP è disattivato oltre il 100%.",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFFFB74D)
                            )
                        }
                    }

                    // 2. Profilo Audio (DSP)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Profilo Audio",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AudioPreset.entries.forEach { preset ->
                                AudioProChip(
                                    label = when (preset) {
                                        AudioPreset.NIGHT_MODE -> "Notte"
                                        else -> preset.label
                                    },
                                    selected = config.preset == preset,
                                    onClick = { onConfigChange(config.copy(preset = preset)) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Text(
                            text = config.preset.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.65f)
                        )
                    }

                    // 3. Uscita Audio
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Uscita Audio",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AudioOutputMode.entries.forEach { mode ->
                                AudioProChip(
                                    label = if (mode == AudioOutputMode.STEREO_PCM) "Stereo PCM" else "Passthrough",
                                    selected = config.outputMode == mode,
                                    onClick = { onConfigChange(config.copy(outputMode = mode)) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Text(
                            text = config.outputMode.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.65f)
                        )
                    }

                    // 4. Dispositivo di uscita (HDMI / Bluetooth / USB / Predefinito)
                    if (audioOutputDevices.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Dispositivo di uscita",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.72f),
                                fontWeight = FontWeight.SemiBold
                            )
                            audioOutputDevices.forEach { device ->
                                AudioProOptionRow(
                                    title = device.name,
                                    badge = device.typeLabel,
                                    selected = device.id == selectedAudioDeviceId,
                                    onClick = { onAudioOutputDeviceSelect(device) }
                                )
                            }
                        }
                    }

                    // 5. Ritardo Audio (Sync)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Ritardo Audio (Sync)",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.72f),
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (config.audioDelayMs == 0) "Nessun ritardo" else "+${config.audioDelayMs} ms",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AudioProStepperButton(
                                label = "−",
                                onClick = {
                                    onConfigChange(
                                        config.copy(
                                            audioDelayMs = (config.audioDelayMs - WaveAudioConfig.DELAY_STEP_MS)
                                                .coerceIn(WaveAudioConfig.MIN_DELAY_MS, WaveAudioConfig.MAX_DELAY_MS)
                                        )
                                    )
                                }
                            )
                            AudioProStepperButton(
                                label = "+",
                                onClick = {
                                    onConfigChange(
                                        config.copy(
                                            audioDelayMs = (config.audioDelayMs + WaveAudioConfig.DELAY_STEP_MS)
                                                .coerceIn(WaveAudioConfig.MIN_DELAY_MS, WaveAudioConfig.MAX_DELAY_MS)
                                        )
                                    )
                                }
                            )
                        }
                    }

                    // 5. Tracce Audio
                    if (audioTracks.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Tracce Audio",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.72f),
                                fontWeight = FontWeight.SemiBold
                            )
                            audioTracks.forEach { track ->
                                AudioProOptionRow(
                                    title = track.label,
                                    badge = track.codecInfo,
                                    selected = track.index == currentTrack,
                                    onClick = { onTrackChange(track) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        repeat(15) {
            delay(50)
            val attached = runCatching { rootFocusRequester.requestFocus() }.isSuccess
            if (attached) {
                delay(30)
                runCatching { firstControlFocusRequester.requestFocus() }
                return@LaunchedEffect
            }
        }
    }
}

@Composable
private fun AudioProStepperButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    Box(
        modifier = modifier
            .size(width = 52.dp, height = 40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (isFocused) WaveStreamColors.Accent else Color.White.copy(alpha = 0.12f)
            )
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) Color.White else Color.White.copy(alpha = 0.2f),
                shape = RoundedCornerShape(10.dp)
            )
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun AudioProChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    isFocused -> WaveStreamColors.Accent
                    selected -> WaveStreamColors.Accent.copy(alpha = 0.28f)
                    else -> Color.White.copy(alpha = 0.08f)
                }
            )
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = when {
                    isFocused -> Color.White
                    selected -> WaveStreamColors.Accent
                    else -> Color.White.copy(alpha = 0.14f)
                },
                shape = RoundedCornerShape(10.dp)
            )
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
            fontWeight = if (selected || isFocused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AudioProOptionRow(
    title: String,
    badge: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    isFocused -> WaveStreamColors.Accent
                    selected -> Color.White.copy(alpha = 0.12f)
                    else -> Color.White.copy(alpha = 0.05f)
                }
            )
            .border(
                width = if (isFocused) 2.dp else 0.dp,
                color = if (isFocused) Color.White else Color.Transparent,
                shape = RoundedCornerShape(10.dp)
            )
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                fontWeight = if (selected || isFocused) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (badge.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.White.copy(alpha = 0.14f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.9f),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = if (isFocused) Color.White else WaveStreamColors.Accent,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * Pulsante compatto "Video Pro" nella barra controlli.
 */
@Composable
private fun ModernVideoProButton(
    videoConfig: WaveVideoConfig,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val hasActiveFeature = videoConfig.afrMode != AfrMode.OFF ||
        videoConfig.statsForNerdsEnabled ||
        videoConfig.decoderMode != VideoDecoderMode.AUTO

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(
                when {
                    isFocused -> WaveStreamColors.Accent
                    hasActiveFeature -> WaveStreamColors.Accent.copy(alpha = 0.25f)
                    else -> Color.White.copy(alpha = 0.1f)
                }
            )
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) Color.White else if (hasActiveFeature) WaveStreamColors.Accent.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.18f),
                shape = RoundedCornerShape(20.dp)
            )
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.Tune,
            contentDescription = "Video Pro",
            tint = Color.White,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = if (videoConfig.afrMode != AfrMode.OFF) "AFR" else "Video",
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/**
 * Dialog "Video Pro" per WavePlayerEngine:
 * - Formato Schermo (istantaneo)
 * - Auto Frame Rate (AFR)
 * - Stats for Nerds (HUD telemetrico)
 * - Profilo Buffer
 * - Decoder Video (HW / 4K Tunneling / SW)
 */
@Composable
private fun VideoProDialog(
    config: WaveVideoConfig,
    onConfigChange: (WaveVideoConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val rootFocusRequester = remember { FocusRequester() }
    val firstControlFocusRequester = remember { FocusRequester() }
    val scrollState = rememberScrollState()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .focusRequester(rootFocusRequester)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown &&
                        (event.key == Key.Back || event.key == Key.Escape)
                    ) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            GlassSurface(
                shape = RoundedCornerShape(20.dp),
                fill = GlassTokens.SurfaceFillStrong,
                stroke = GlassTokens.StrokeGradient,
                strokeWidth = 1.dp,
                modifier = Modifier
                    .width(560.dp)
                    .heightIn(max = 620.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = WaveStreamColors.Accent,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = "Video Pro",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // 0. Motore Player (Dual Engine: Media3 Pro / libmpv)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Motore Player",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PlayerBackend.entries.forEach { backend ->
                                AudioProChip(
                                    label = backend.label,
                                    selected = config.backend == backend,
                                    onClick = { onConfigChange(config.copy(backend = backend)) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Text(
                            text = config.backend.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.65f)
                        )
                    }

                    // 1. Formato schermo (istantaneo)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Formato Schermo",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            VideoResizeMode.entries.forEachIndexed { idx, mode ->
                                AudioProChip(
                                    label = mode.label,
                                    selected = config.resizeMode == mode,
                                    onClick = { onConfigChange(config.copy(resizeMode = mode)) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .then(
                                            if (idx == 0) Modifier.focusRequester(firstControlFocusRequester)
                                            else Modifier
                                        )
                                )
                            }
                        }
                    }

                    // 2. Auto Frame Rate (AFR)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Auto Frame Rate (HDMI)",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AfrMode.entries.forEach { mode ->
                                AudioProChip(
                                    label = mode.label,
                                    selected = config.afrMode == mode,
                                    onClick = { onConfigChange(config.copy(afrMode = mode)) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Text(
                            text = config.afrMode.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.65f)
                        )
                    }

                    // 3. Stats for Nerds
                    AudioProOptionRow(
                        title = "Stats for Nerds",
                        badge = if (config.statsForNerdsEnabled) "ON" else "OFF",
                        selected = config.statsForNerdsEnabled,
                        onClick = {
                            onConfigChange(config.copy(statsForNerdsEnabled = !config.statsForNerdsEnabled))
                        }
                    )

                    // 4. Profilo Buffer
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Profilo Buffer",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            BufferProfile.entries.forEach { profile ->
                                AudioProChip(
                                    label = profile.label,
                                    selected = config.bufferProfile == profile,
                                    onClick = { onConfigChange(config.copy(bufferProfile = profile)) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Text(
                            text = config.bufferProfile.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.65f)
                        )
                    }

                    // 5. Decoder Video
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Decoder Video",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            VideoDecoderMode.entries.forEach { mode ->
                                AudioProChip(
                                    label = mode.label,
                                    selected = config.decoderMode == mode,
                                    onClick = { onConfigChange(config.copy(decoderMode = mode)) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Text(
                            text = config.decoderMode.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.65f)
                        )
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        repeat(15) {
            delay(50)
            val attached = runCatching { rootFocusRequester.requestFocus() }.isSuccess
            if (attached) {
                delay(30)
                runCatching { firstControlFocusRequester.requestFocus() }
                return@LaunchedEffect
            }
        }
    }
}

/**
 * HUD telemetrico semi-trasparente (non focusabile) mostrato in alto a sinistra.
 */
@Composable
private fun StatsForNerdsOverlay(
    stats: PlayerStatsSnapshot,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = 0.72f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = "WAVE ENGINE · STATS",
            style = MaterialTheme.typography.labelSmall,
            color = WaveStreamColors.Accent,
            fontWeight = FontWeight.Bold
        )
        val fpsText = if (stats.videoFps > 0f) String.format("%.3f fps", stats.videoFps) else "-"
        val hzText = if (stats.displayHz > 0f) String.format("%.2f Hz", stats.displayHz) else "-"
        StatsLine(
            "Video",
            listOf(stats.videoCodec, stats.resolution, "$fpsText / $hzText")
                .filter { it.isNotBlank() }
                .joinToString(" · ")
        )
        if (stats.videoDecoder.isNotBlank()) {
            val tunnel = if (stats.tunnelingEnabled) " [Tunnel]" else ""
            StatsLine("Dec V", "${stats.videoDecoder}$tunnel")
        }
        StatsLine("Dropped", "${stats.droppedFrames}")
        if (stats.audioSummary.isNotBlank()) {
            StatsLine("Audio", stats.audioSummary)
        }
        if (stats.audioDecoder.isNotBlank()) {
            StatsLine("Dec A", stats.audioDecoder)
        }
        val bitrateText = if (stats.bitrateMbps > 0f) String.format("%.1f Mbps", stats.bitrateMbps) else "-"
        val bufText = String.format("%.1fs", stats.bufferSeconds)
        StatsLine("Rete/Buf", "$bitrateText · $bufText (${stats.bufferProfileLabel})")
    }
}

@Composable
private fun StatsLine(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "$label:",
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.6f),
            modifier = Modifier.width(64.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.95f),
            fontWeight = FontWeight.Medium
        )
    }
}

/**
 * Dialog "Sottotitoli Pro": dimensione testo (incl. Proiettore), stile/contrasto,
 * posizione verticale, selezione tracce incorporate / disattivazione e ricerca OpenSubtitles.
 */
@Composable
private fun SubtitlesProDialog(
    config: WaveSubtitleConfig,
    tracks: List<SubtitleTrackOption>,
    disabled: Boolean,
    onConfigChange: (WaveSubtitleConfig) -> Unit,
    onTrackSelect: (SubtitleTrackOption?) -> Unit,
    onSearchOnline: () -> Unit,
    onDismiss: () -> Unit
) {
    val rootFocusRequester = remember { FocusRequester() }
    val firstControlFocusRequester = remember { FocusRequester() }
    val scrollState = rememberScrollState()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .focusRequester(rootFocusRequester)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown &&
                        (event.key == Key.Back || event.key == Key.Escape)
                    ) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            GlassSurface(
                shape = RoundedCornerShape(20.dp),
                fill = GlassTokens.SurfaceFillStrong,
                stroke = GlassTokens.StrokeGradient,
                strokeWidth = 1.dp,
                modifier = Modifier
                    .width(580.dp)
                    .heightIn(max = 620.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Subtitles,
                            contentDescription = null,
                            tint = WaveStreamColors.Accent,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = "Sottotitoli Pro",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // 1. Dimensione testo
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Dimensione Testo",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SubtitleTextSize.entries.forEachIndexed { idx, size ->
                                AudioProChip(
                                    label = size.label,
                                    selected = config.textSize == size,
                                    onClick = { onConfigChange(config.copy(textSize = size)) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .then(
                                            if (idx == 0) Modifier.focusRequester(firstControlFocusRequester)
                                            else Modifier
                                        )
                                )
                            }
                        }
                    }

                    // 2. Stile & Contrasto
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Stile & Contrasto",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SubtitleStylePreset.entries.take(2).forEach { preset ->
                                AudioProChip(
                                    label = preset.label,
                                    selected = config.stylePreset == preset,
                                    onClick = { onConfigChange(config.copy(stylePreset = preset)) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SubtitleStylePreset.entries.drop(2).forEach { preset ->
                                AudioProChip(
                                    label = preset.label,
                                    selected = config.stylePreset == preset,
                                    onClick = { onConfigChange(config.copy(stylePreset = preset)) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // 3. Posizione verticale
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Posizione Verticale",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SubtitlePosition.entries.forEach { pos ->
                                AudioProChip(
                                    label = pos.label,
                                    selected = config.position == pos,
                                    onClick = { onConfigChange(config.copy(position = pos)) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // 4. Tracce sottotitoli nel video
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Tracce nel video",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold
                        )
                        AudioProOptionRow(
                            title = "Disattivati",
                            badge = "OFF",
                            selected = disabled || tracks.none { it.isSelected },
                            onClick = { onTrackSelect(null) }
                        )
                        tracks.forEach { track ->
                            AudioProOptionRow(
                                title = track.label,
                                badge = track.language.uppercase(),
                                selected = !disabled && track.isSelected,
                                onClick = { onTrackSelect(track) }
                            )
                        }
                    }

                    // 5. Ricerca online (OpenSubtitles)
                    AudioProOptionRow(
                        title = "Cerca sottotitoli online",
                        badge = "OpenSubtitles",
                        selected = false,
                        onClick = onSearchOnline
                    )
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        repeat(15) {
            delay(50)
            val attached = runCatching { rootFocusRequester.requestFocus() }.isSuccess
            if (attached) {
                delay(30)
                runCatching { firstControlFocusRequester.requestFocus() }
                return@LaunchedEffect
            }
        }
    }
}

/**
 * Riga selezionabile del menu timer
 */
@Composable
private fun SleepTimerOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val backgroundColor by animateColorAsState(
        targetValue = if (isFocused) GlassTokens.SurfaceFillFocused else Color.White.copy(alpha = 0.06f),
        label = "sleepOptionBg"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(backgroundColor)
            .border(
                width = if (isFocused) 1.5.dp else 0.dp,
                color = if (isFocused) WaveStreamColors.Accent else Color.Transparent,
                shape = RoundedCornerShape(12.dp)
            )
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = Color.White,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * Modern pill button for speed etc.
 */
@Composable
private fun ModernPillButton(
    text: String,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1f,
        label = "scale"
    )

    GlassSurface(
        shape = RoundedCornerShape(20.dp),
        fill = if (isFocused) GlassTokens.SurfaceFillFocused else Color.Transparent,
        stroke = if (isFocused) GlassTokens.accentStroke(WaveStreamColors.Accent) else SolidColor(Color.Transparent),
        strokeWidth = if (isFocused) 1.5.dp else 0.dp,
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/**
 * Modern audio track button with dropdown
 */
@Composable
private fun ModernAudioButton(
    audioTracks: List<AudioTrackInfo>,
    currentTrack: Int,
    onTrackChange: (AudioTrackInfo) -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(if (isFocused) GlassTokens.SurfaceFillFocused else Color.Transparent)
                .border(
                    width = if (isFocused) 1.5.dp else 0.dp,
                    color = if (isFocused) WaveStreamColors.Accent else Color.Transparent,
                    shape = RoundedCornerShape(20.dp)
                )
                .focusable(interactionSource = interactionSource)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = { showMenu = true }
                )
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = audioTracks.getOrNull(currentTrack)?.label ?: "Audio",
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                fontWeight = FontWeight.SemiBold
            )
        }
        
        DropdownMenu(
            expanded = showMenu,
            onDismissRequest = { showMenu = false }
        ) {
            audioTracks.forEach { track ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = track.label,
                            fontWeight = if (track.index == currentTrack) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    onClick = {
                        onTrackChange(track)
                        showMenu = false
                    },
                    leadingIcon = {
                        if (track.index == currentTrack) {
                            Icon(Icons.Default.Check, null)
                        }
                    }
                )
            }
        }
    }
}

/**
 * Modern previous episode button
 */
@Composable
private fun ModernPreviousButton(onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1f,
        animationSpec = AppAnimations.SpringGlass,
        label = "scale"
    )

    Row(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(20.dp))
            .background(if (isFocused) GlassTokens.SurfaceFillFocused else Color.Transparent)
            .border(
                width = if (isFocused) 1.5.dp else 0.dp,
                color = if (isFocused) WaveStreamColors.Accent else Color.Transparent,
                shape = RoundedCornerShape(20.dp)
            )
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.SkipPrevious,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = "Precedente",
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/**
 * Modern next episode button
 */
@Composable
private fun ModernNextButton(onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1f,
        animationSpec = AppAnimations.SpringGlass,
        label = "scale"
    )

    Row(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(20.dp))
            .background(if (isFocused) GlassTokens.SurfaceFillFocused else Color.Transparent)
            .border(
                width = if (isFocused) 1.5.dp else 0.dp,
                color = if (isFocused) WaveStreamColors.Accent else Color.Transparent,
                shape = RoundedCornerShape(20.dp)
            )
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.SkipNext,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = "Prossimo",
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/**
 * Modern seek indicator
 */
@Composable
private fun ModernSeekIndicator(seconds: Int) {
    val isForward = seconds > 0
    val absSeconds = kotlin.math.abs(seconds)
    val minutes = absSeconds / 60
    val secs = absSeconds % 60
    val timeText = if (minutes > 0) {
        "${minutes}:${secs.toString().padStart(2, '0')}"
    } else {
        "${absSeconds}s"
    }
    val text = if (isForward) "+$timeText" else "-$timeText"
    
    GlassSurface(
        shape = RoundedCornerShape(20.dp),
        fill = GlassTokens.SurfaceFillDark,
        stroke = GlassTokens.StrokeGradient,
        strokeWidth = 1.dp,
        modifier = Modifier.padding(horizontal = 28.dp, vertical = 18.dp)
    ) {
        // Freccia ad arco SOPRA il numero: verso destra in avanti, verso sinistra indietro.
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WaveSeekArrow(
                isForward = isForward,
                modifier = Modifier.size(50.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/**
 * Freccia del seek a tema "onda" (coerente con il loading del player):
 * un arco curvo e sottile con la punta discreta, un secondo arco piu' tenue
 * come eco (le sinusoidi del loader) e un alone soffuso accent.
 *
 * @param isForward true = arco orario con punta a destra, false = speculare a sinistra.
 */
@Composable
private fun WaveSeekArrow(
    isForward: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f

        // Arco: orario in avanti, antiorario indietro. La punta cade a destra/sinistra,
        // in basso, cosi' la lettura direzionale e' immediata.
        val startAngle = if (isForward) 80f else 100f
        val sweep = if (isForward) 250f else -250f

        // Alone soffuso dietro la freccia (stessa idea del loader: nessun blur).
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    WaveStreamColors.Accent.copy(alpha = 0.18f),
                    Color.Transparent
                ),
                center = Offset(cx, cy),
                radius = w * 0.55f
            ),
            radius = w * 0.55f,
            center = Offset(cx, cy)
        )

        // Gradiente "a onda": tenue in coda, pieno sulla punta.
        val mainBrush = Brush.linearGradient(
            colors = listOf(
                WaveStreamColors.Accent.copy(alpha = 0.30f),
                WaveStreamColors.Accent
            ),
            start = Offset(0f, h),
            end = Offset(w, 0f)
        )

        val baseRadius = size.minDimension / 2f
        val mainStroke = size.minDimension * 0.055f // arco sottile
        val mainRadius = baseRadius - mainStroke
        val echoRadius = mainRadius - mainStroke * 0.9f

        // Eco: arco piu' interno, piu' corto e tenue (una delle sinusoidi del loader).
        drawArc(
            color = WaveStreamColors.Accent.copy(alpha = 0.22f),
            startAngle = startAngle + 8f,
            sweepAngle = sweep * 0.84f,
            useCenter = false,
            topLeft = Offset(cx - echoRadius, cy - echoRadius),
            size = Size(echoRadius * 2f, echoRadius * 2f),
            style = Stroke(width = mainStroke * 0.6f, cap = StrokeCap.Round)
        )

        // Arco principale
        drawArc(
            brush = mainBrush,
            startAngle = startAngle,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(cx - mainRadius, cy - mainRadius),
            size = Size(mainRadius * 2f, mainRadius * 2f),
            style = Stroke(width = mainStroke, cap = StrokeCap.Round)
        )

        // Punta della freccia: triangolo orientato lungo la tangente dell'arco.
        val endRad = Math.toRadians((startAngle + sweep).toDouble())
        val endPoint = Offset(
            cx + (mainRadius * kotlin.math.cos(endRad)).toFloat(),
            cy + (mainRadius * kotlin.math.sin(endRad)).toFloat()
        )
        val sign = if (sweep >= 0f) 1f else -1f
        val dir = Offset(
            (-kotlin.math.sin(endRad)).toFloat() * sign,
            (kotlin.math.cos(endRad)).toFloat() * sign
        )
        val perp = Offset(-dir.y, dir.x)
        val headLen = mainStroke * 3.4f
        val headW = mainStroke * 2.0f
        val tip = endPoint + dir * headLen
        val b1 = endPoint + perp * headW
        val b2 = endPoint - perp * headW
        val head = Path().apply {
            moveTo(tip.x, tip.y)
            lineTo(b1.x, b1.y)
            lineTo(b2.x, b2.y)
            close()
        }
        drawPath(path = head, brush = mainBrush)
    }
}

/**
 * Aurora: loading "a brand" — un'onda fluida (tema WaveStream) al posto del
 * logo che rimbalza. Tre sinusoidi sovrapposte scorrono con continuita' e
 * l'ampiezza "respira": buffering elegante, senza scatti ne' rimbalzi.
 */
@Composable
private fun ModernLoadingIndicator() {
    val transition = rememberInfiniteTransition(label = "loadingWave")

    // Scorrimento continuo: fase 0 -> 2π con easing lineare (loop senza scatti).
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * kotlin.math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )

    // "Respiro" dell'ampiezza: rende l'onda viva ma calma.
    val amplitude by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "waveAmplitude"
    )

    Box(
        modifier = Modifier
            .width(240.dp)
            .height(84.dp),
        contentAlignment = Alignment.Center
    ) {
        // Alone soffuso dietro l'onda (radiale, nessun blur).
        Box(
            modifier = Modifier
                .size(120.dp)
                .background(
                    Brush.radialGradient(
                        listOf(
                            WaveStreamColors.Accent.copy(alpha = 0.16f),
                            Color.Transparent
                        )
                    ),
                    CircleShape
                )
        )

        Canvas(modifier = Modifier.fillMaxSize()) {
            val h = size.height

            // La geometria dell'onda vive in [WaveForm]: è la stessa usata dalla
            // splash screen, così le due schermate non possono divergere.
            fun drawWave(phaseOffset: Float, ampFactor: Float, color: Color, strokeWidth: Float) {
                drawPath(
                    path = WaveForm.wavePath(
                        width = size.width,
                        centerY = h / 2f,
                        amplitude = h * 0.24f * ampFactor * amplitude,
                        phase = phase,
                        phaseOffset = phaseOffset,
                    ),
                    color = color,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
            }

            drawWave(0f, 1.0f, WaveStreamColors.Accent.copy(alpha = 0.95f), 5.5f)
            drawWave(0.9f, 0.7f, WaveStreamColors.Accent.copy(alpha = 0.45f), 3.5f)
            drawWave(1.8f, 0.5f, Color.White.copy(alpha = 0.20f), 2.5f)
        }
    }
}

/**
 * Pulsante "Salta sigla", mostrato durante la sigla quando esiste un marker INTRO completo.
 * Si prende il focus automaticamente così è immediato da premere col telecomando.
 *
 * Con [autoSkipSeconds] > 0 il pulsante si "auto preme": una barra accent lo riempie da
 * sinistra a destra e, quando il riempimento arriva in fondo, parte [onClick]. Un click
 * manuale esce dal composable e cancella il timer: nessun doppio salto.
 */
@Composable
private fun SkipIntroOverlay(
    onClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Salta sigla",
    autoSkipSeconds: Int = 0
) {
    val focusRequester = remember { FocusRequester() }
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    // La "x" accanto al pulsante: annulla l'auto-skip e chiude il pulsante per questa
    // sigla, senza saltarla. Ha un interactionSource proprio perché è un secondo
    // focusable (D-pad destra dalla pill, sinistra per tornare).
    val dismissInteraction = remember { MutableInteractionSource() }
    val dismissFocused by dismissInteraction.collectIsFocusedAsState()

    LaunchedEffect(Unit) {
        delay(100)
        runCatching { focusRequester.requestFocus() }
    }

    // Tempo misurato SULL'OROLOGIO, non con una animazione Compose: `tween` viene
    // moltiplicato per la scala animazioni di sistema (`ANIMATOR_DURATION_SCALE`), e su
    // molte TV/box vale 0.5x — la barra si riempiva in metà tempo e il click partiva
    // prima dei secondi dichiarati. Qui il progresso è (adesso - inizio) / durata, quindi
    // la barra e il click seguono il tempo reale qualunque sia la scala.
    val totalMs = autoSkipSeconds * 1000L
    var elapsedMs by remember(autoSkipSeconds) { mutableLongStateOf(0L) }
    // Il countdown si METTE IN PAUSA mentre il focus è sulla "x": chi sta per annullare
    // non deve vedersi saltare la sigla sotto le dita. Riprende da dove era.
    LaunchedEffect(autoSkipSeconds, dismissFocused) {
        if (autoSkipSeconds <= 0 || dismissFocused) return@LaunchedEffect
        val startNanos = android.os.SystemClock.elapsedRealtimeNanos() - elapsedMs * 1_000_000L
        while (true) {
            val e = (android.os.SystemClock.elapsedRealtimeNanos() - startNanos) / 1_000_000L
            elapsedMs = e.coerceAtMost(totalMs)
            if (e >= totalMs) break
            withFrameNanos { } // ridisegna al frame, ma il tempo lo detta l'orologio
        }
        onClick()
    }

    val fillFraction = if (totalMs > 0) (elapsedMs.toFloat() / totalMs).coerceIn(0f, 1f) else 0f

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.06f else 1f,
        animationSpec = AppAnimations.SpringGlass,
        label = "skipScale"
    )
    val dismissScale by animateFloatAsState(
        targetValue = if (dismissFocused) 1.12f else 1f,
        animationSpec = AppAnimations.SpringGlass,
        label = "skipDismissScale"
    )

    val shape = RoundedCornerShape(24.dp)
    // Il testo parte nero sul pill bianco e diventa bianco man mano che il riempimento
    // accent lo copre: resta leggibile per tutta l'animazione.
    val contentColor = androidx.compose.ui.graphics.lerp(Color.Black, Color.White, fillFraction)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .focusRequester(focusRequester)
                .clip(shape)
                .background(Color.White.copy(alpha = if (isFocused) 1f else 0.92f))
                .drawBehind {
                    if (fillFraction > 0f) {
                        drawRect(
                            color = WaveStreamColors.Accent,
                            size = Size(size.width * fillFraction, size.height)
                        )
                    }
                }
                .border(
                    width = 2.dp,
                    color = if (isFocused) WaveStreamColors.Accent else Color.Transparent,
                    shape = shape
                )
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick
                )
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            Icon(
                imageVector = Icons.Default.SkipNext,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = label,
                color = contentColor,
                fontWeight = FontWeight.SemiBold
            )
        }

        // "x" di annullamento: piccola, floating, accanto al pulsante.
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .graphicsLayer {
                    scaleX = dismissScale
                    scaleY = dismissScale
                }
                .clip(CircleShape)
                .background(Color.White.copy(alpha = if (dismissFocused) 1f else 0.85f))
                .border(
                    width = 2.dp,
                    color = if (dismissFocused) WaveStreamColors.Accent else Color.Transparent,
                    shape = CircleShape
                )
                .clickable(
                    interactionSource = dismissInteraction,
                    indication = null,
                    onClick = onDismiss
                )
                .padding(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Ignora sigla",
                tint = Color.Black,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/**
 * Modern next episode overlay
 */
@Composable
private fun ModernNextEpisodeOverlay(
    title: String,
    subtitle: String?,
    /** Copertina del prossimo episodio: riempita dal bordo del countdown. */
    imageUrl: String? = null,
    countdown: Int,
    totalCountdown: Int = 10,
    autoPlay: Boolean,
    /** Scadenza (uptime ms) del countdown: anello e numero leggono questa, non un tween. */
    endsAtUptimeMs: Long = 0L,
    onPlayNext: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val primaryInteraction = remember { MutableInteractionSource() }
    val primaryFocused by primaryInteraction.collectIsFocusedAsState()
    val cancelInteraction = remember { MutableInteractionSource() }
    val cancelFocused by cancelInteraction.collectIsFocusedAsState()

    val borderColor by animateColorAsState(
        targetValue = if (primaryFocused || cancelFocused) WaveStreamColors.Accent
        else Color.White.copy(alpha = 0.2f),
        label = "border"
    )

    // Anello + numero dalla STESSA fonte (la scadenza assoluta), misurata sull'orologio.
    // Prima l'anello era un `tween` di `totalCountdown` secondi: Compose moltiplica quella
    // durata per la scala animazioni di sistema (su molte TV 0.5x), quindi la barra si
    // riempiva in metà tempo mentre il numero scendeva a 1s reali — e il salto avveniva
    // alla fine dei secondi, con la barra già piena. Ora non c'è più nessuna animazione
    // coinvolta nel timing: barra, numero e salto leggono tutti `endsAtUptimeMs`.
    val totalMs = (totalCountdown * 1000).toLong()
    var nowMs by remember(endsAtUptimeMs) {
        mutableLongStateOf(android.os.SystemClock.uptimeMillis())
    }
    LaunchedEffect(title, endsAtUptimeMs, autoPlay) {
        if (!autoPlay || endsAtUptimeMs <= 0L) return@LaunchedEffect
        while (true) {
            nowMs = android.os.SystemClock.uptimeMillis()
            if (nowMs >= endsAtUptimeMs) break
            withFrameNanos { }
        }
    }

    val progressFraction = if (autoPlay && totalMs > 0L && endsAtUptimeMs > 0L) {
        ((endsAtUptimeMs - nowMs).toFloat() / totalMs).let { (1f - it).coerceIn(0f, 1f) }
    } else 0f

    // Autofocus sul pulsante principale quando compare l'overlay.
    // Retry robusto: il primo frame potrebbe non avere ancora il nodo agganciato.
    LaunchedEffect(title) {
        repeat(10) {
            delay(60)
            val focused = runCatching { primaryFocus.requestFocus() }.isSuccess
            if (focused) return@LaunchedEffect
        }
    }

    // Il numero è lo stesso calcolo dell'anello (secondi rimasti alla scadenza), quindi
    // non può più sfasarsi rispetto alla barra.
    val secondsLeft = if (autoPlay && endsAtUptimeMs > 0L) {
        kotlin.math.ceil((endsAtUptimeMs - nowMs).toDouble() / 1000.0).toInt().coerceAtLeast(0)
    } else {
        countdown.coerceAtLeast(0)
    }

    GlassSurface(
        shape = RoundedCornerShape(16.dp),
        // Pannello più scuro del vetro standard (18% bianco): sopra il video
        // l'overlay deve staccare, non schiarirsi.
        fill = GlassTokens.SurfaceFillDarker,
        stroke = SolidColor(borderColor),
        strokeWidth = 2.dp,
        modifier = modifier.width(360.dp)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Copertina del prossimo episodio: il countdown non è più un
                // cerchio ma il bordo della copertina che si riempie.
                NextEpisodeCoverWithBorder(
                    imageUrl = imageUrl,
                    progress = progressFraction,
                    active = autoPlay && totalCountdown > 0,
                    secondsLeft = secondsLeft,
                    modifier = Modifier.size(width = 96.dp, height = 54.dp)
                )

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "PROSSIMO EPISODIO",
                        style = MaterialTheme.typography.labelSmall,
                        color = WaveStreamColors.Accent,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    subtitle?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.6f),
                            maxLines = 1
                        )
                    }
                }
            }

            // Pulsanti: azione primaria + "Ignora" (chiude e blocca l'autoplay).
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = onPlayNext,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (primaryFocused) WaveStreamColors.Accent else WaveStreamColors.Accent.copy(alpha = 0.85f),
                        contentColor = Color.White
                    ),
                    // Bordo di focus bianco SOLO su "Guarda ora" (pulsante principale
                    // dell'overlay "Prossimo episodio"): all'apparizione l'autofocus
                    // cade qui, quindi l'indicatore è subito visibile.
                    border = if (primaryFocused) BorderStroke(2.dp, Color.White) else null,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(primaryFocus)
                        .focusable(interactionSource = primaryInteraction)
                ) {
                    Text("Guarda ora", fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = onCancel,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    border = BorderStroke(
                        1.dp,
                        if (cancelFocused) WaveStreamColors.Accent else Color.White.copy(alpha = 0.5f)
                    ),
                    modifier = Modifier
                        .focusRequester(cancelFocus)
                        .focusable(interactionSource = cancelInteraction)
                ) {
                    Text("Ignora", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * Copertina del prossimo episodio con il countdown disegnato **come bordo che si
 * riempie**: stessa fonte di verità dell'overlay (`progress`), quindi bordo e
 * numero restano allineati.
 *
 * Sostituisce il vecchio cerchio timer: la copertina dà un colpo d'occhio
 * immediato su cosa sta per partire, il bordo mantiene la lettura del tempo.
 *
 * @param imageUrl copertina (thumbnail provider o still TMDb); se null si
 *        mostra un segnaposto con l'icona play.
 * @param progress frazione 0..1 del bordo da riempire (in senso orario).
 * @param active false = nessun riempimento (autoplay disattivato): solo traccia.
 * @param secondsLeft secondi rimasti, mostrati come badge sulla copertina.
 */
@Composable
private fun NextEpisodeCoverWithBorder(
    imageUrl: String?,
    progress: Float,
    active: Boolean,
    secondsLeft: Int,
    modifier: Modifier = Modifier
) {
    val coverShape = RoundedCornerShape(8.dp)
    val strokeWidth = 3.dp
    val trackColor = Color.White.copy(alpha = 0.22f)

    Box(modifier) {
        // Copertina: inset di strokeWidth, così il bordo resta FUORI dall'immagine
        // e non ne mangia i pixel laterali.
        Box(
            modifier = Modifier
                .matchParentSize()
                .padding(strokeWidth)
                .clip(coverShape)
                .background(Color(0xFF101820))
        ) {
            if (!imageUrl.isNullOrBlank()) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.75f),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(26.dp)
                )
            }

            // Secondi rimasti: badge discreto sull'angolo della copertina.
            if (active) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.62f))
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = "$secondsLeft",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Bordo: traccia neutra sempre presente + segmento accent che avanza.
        //
        // Il perimetro è costruito A MANO partendo dall'angolo in alto a
        // sinistra e proseguendo in senso ORARIO: così il riempimento è
        // cronologico (0% = nulla, 50% = metà giro, 100% = giro completo).
        // Con `addRoundRect` il punto di partenza del path dipende
        // dall'implementazione di Skia e il fill partiva da un punto
        // arbitrario del perimetro.
        Canvas(modifier = Modifier.matchParentSize()) {
            val strokePx = strokeWidth.toPx()
            val inset = strokePx / 2f
            val radius = 8.dp.toPx()
            val left = inset
            val top = inset
            val right = size.width - inset
            val bottom = size.height - inset

            fun perimeter(): Path = Path().apply {
                moveTo(left + radius, top)
                lineTo(right - radius, top)
                quadraticBezierTo(right, top, right, top + radius)
                lineTo(right, bottom - radius)
                quadraticBezierTo(right, bottom, right - radius, bottom)
                lineTo(left + radius, bottom)
                quadraticBezierTo(left, bottom, left, bottom - radius)
                lineTo(left, top + radius)
                quadraticBezierTo(left, top, left + radius, top)
                close()
            }

            drawPath(perimeter(), color = trackColor, style = Stroke(width = strokePx))

            if (active && progress > 0f) {
                val outline = perimeter()
                val measure = PathMeasure().apply { setPath(outline, false) }
                val filled = Path()
                measure.getSegment(0f, measure.length * progress.coerceIn(0f, 1f), filled, true)
                drawPath(filled, color = WaveStreamColors.Accent, style = Stroke(width = strokePx))
            }
        }
    }
}

/**
 * Data class for next episode info
 */
data class NextEpisodeInfo(
    val title: String,
    val subtitle: String? = null,
    /** Copertina del prossimo episodio (thumbnail provider o still TMDb). */
    val imageUrl: String? = null,
    val countdown: Int,
    val totalCountdown: Int = 10,
    val autoPlay: Boolean = true,
    /** Scadenza assoluta del countdown (`SystemClock.uptimeMillis`), 0 = non attiva. */
    val endsAtUptimeMs: Long = 0L
)

/**
 * Format time from milliseconds to HH:MM:SS or MM:SS
 */
private fun formatTime(ms: Long): String {
    val seconds = (ms / 1000) % 60
    val minutes = (ms / 60_000) % 60
    val hours = ms / 3600_000
    return if (hours > 0) {
        String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%02d:%02d", minutes, seconds)
    }
}

/**
 * Fixed clock overlay for player - always visible, subtle semi-transparent text (no box)
 */
@Composable
private fun PlayerClockOverlay(modifier: Modifier = Modifier) {
    var currentTime by remember { mutableStateOf(getPlayerCurrentTime()) }
    
    LaunchedEffect(Unit) {
        while (true) {
            currentTime = getPlayerCurrentTime()
            delay(1000L)
        }
    }
    
    Text(
        text = currentTime,
        color = Color.White.copy(alpha = 0.45f),
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.Normal,
        modifier = modifier
    )
}

private fun getPlayerCurrentTime(): String {
    val formatter = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
    return formatter.format(java.util.Date())
}


// ============================================================================
// Rilevamento titoli di coda (lettura frame, nessuna IA)
// ============================================================================

private const val CREDITS_TAG = "CreditsWatchdog"

/** Tag dedicato alla diagnostica Passo 0: log machine-readable da raccogliere via adb. */
private const val CREDITS_DIAG_TAG = "CreditsDiag"

/** Sotto questa luminanza media (0-255) un frame è considerato "nero". */
private const val CREDITS_BLACK_FRAME_LUMA = 18f

private const val CREDITS_MAX_CAPTURE_FAILURES = 6

/**
 * Campiona periodicamente un frame del video e chiede a [CreditsDetector] se sono
 * iniziati i titoli di coda. Quando il rilevamento è confermato chiama
 * [onCreditsDetected] una sola volta per episodio.
 *
 * Il campionamento avviene solo negli ultimi minuti del contenuto (vedi
 * [CreditsDetector.WINDOW_MS]) e mai su canali live o in mini player.
 * In caso di catture non disponibili (surface protette, box problematici) il
 * watchdog si spegne silenziosamente e resta attivo il trigger temporale del player.
 *
 * Con [debugText] non nullo scrive a video lo stato corrente (overlay di debug).
 */
@Composable
private fun CreditsWatchdog(
    playerView: PlayerView?,
    enabled: Boolean,
    isLiveChannel: Boolean,
    positionMs: Long,
    durationMs: Long,
    debugText: MutableState<String>?,
    sessionKey: Int,
    audioCandidate: Boolean,
    onCreditsDetected: () -> Unit
) {
    val latestPosition by rememberUpdatedState(positionMs)
    val latestDuration by rememberUpdatedState(durationMs)
    val latestCallback by rememberUpdatedState(onCreditsDetected)
    val latestAudioCandidate by rememberUpdatedState(audioCandidate)

    // Il detector si conserva tra un seek e l'altro (chiave `sessionKey`): così il grid
    // del frame precedente non si perde e la latenza al rientro in finestra resta bassa.
    val detector = remember(playerView) { CreditsDetector() }

    LaunchedEffect(enabled, isLiveChannel, playerView, sessionKey) {
        debugText?.value = when {
            !enabled -> "credits: OFF (impostazione disattivata)"
            isLiveChannel -> "credits: OFF (canale live)"
            playerView == null -> "credits: in attesa della PlayerView..."
            else -> "credits: avvio watchdog..."
        }

        if (!enabled || isLiveChannel || playerView == null) return@LaunchedEffect

        detector.rearm()
        var frame: Bitmap? = null
        var failedCaptures = 0

        // ===== Diagnostica Passo 0 (nessun cambio di comportamento) =====
        var sampleCount = 0
        var pcFailCount = 0
        var blackFrameCount = 0
        var blackStreak = 0
        var maxBlackStreak = 0
        var hitCount = 0
        var wasInWindow = false

        android.util.Log.i(
            CREDITS_DIAG_TAG,
            "start contentType=${if (isLiveChannel) "CHANNEL" else "VOD"} " +
                "windowMs=${CreditsDetector.WINDOW_MS} minPosMs=${CreditsDetector.MIN_POSITION_MS} " +
                "sampleIntervalMs=${CreditsDetector.SAMPLE_INTERVAL_MS} " +
                "debug=${debugText != null} sdk=${Build.VERSION.SDK_INT}"
        )

        try {
            while (isActive && !detector.isTriggered) {
                delay(CreditsDetector.SAMPLE_INTERVAL_MS)

                val duration = latestDuration
                if (duration <= 0L) {
                    debugText?.value = "credits: durata non disponibile"
                    continue
                }

                val position = latestPosition
                val remaining = duration - position

                // Finestra utile: ultimi minuti dell'episodio, esclusa l'intro.
                val inWindow = position >= CreditsDetector.MIN_POSITION_MS &&
                        remaining <= CreditsDetector.WINDOW_MS

                // Diagnosi: log delle transizioni di finestra (una sola volta per lato),
                // così dai log si capisce subito se il detector è stato escluso (rem > 5 min).
                if (inWindow != wasInWindow) {
                    wasInWindow = inWindow
                    android.util.Log.i(
                        CREDITS_DIAG_TAG,
                        (if (inWindow) "windowEnter" else "windowExit") +
                            " pos=$position rem=$remaining rel=%.3f".format(
                                if (duration > 0) position.toFloat() / duration else 0f
                            )
                    )
                }

                // Fuori finestra: senza debug non si campiona affatto (risparmio CPU)
                if (!inWindow && debugText == null) {
                    detector.reset()
                    continue
                }
                if (inWindow && remaining < 1_000L) continue

                val surfaceView = playerView.videoSurfaceView as? SurfaceView
                if (surfaceView == null) {
                    android.util.Log.w(
                        CREDITS_TAG,
                        "videoSurfaceView non è una SurfaceView (${playerView.videoSurfaceView?.javaClass?.name}): watchdog interrotto"
                    )
                    debugText?.value = "credits: view non supportata"
                    break
                }

                val width = surfaceView.width
                val height = surfaceView.height
                if (width <= 0 || height <= 0) {
                    debugText?.value = "credits: view ${width}x${height}"
                    continue
                }

                var bitmap = frame
                if (bitmap == null || bitmap.width != width || bitmap.height != height) {
                    bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    frame = bitmap
                }

                val pcResult = ScreenFrameCapture.capture(surfaceView, bitmap)
                if (pcResult != ScreenFrameCapture.SUCCESS) {
                    failedCaptures++
                    pcFailCount++
                    android.util.Log.w(CREDITS_TAG, "Cattura frame fallita ($failedCaptures/$CREDITS_MAX_CAPTURE_FAILURES)")
                    android.util.Log.w(
                        CREDITS_DIAG_TAG,
                        "pcFail pcResult=$pcResult failStreak=$failedCaptures totalFails=$pcFailCount"
                    )
                    debugText?.value = "credits: cattura fallita x$failedCaptures"
                    if (failedCaptures >= CREDITS_MAX_CAPTURE_FAILURES) {
                        android.util.Log.w(
                            CREDITS_TAG,
                            "Frame non leggibili: rilevamento credits disattivato per questo episodio"
                        )
                        break
                    }
                    continue
                }
                failedCaptures = 0

                if (!inWindow) {
                    // Debug fuori finestra: si mostrano i valori ma non si accumulano hit
                    detector.clearAccumulator()
                }
                val result = detector.analyze(
                    bitmap,
                    relaxed = latestAudioCandidate,
                    lateWindow = remaining <= 20_000L
                )
                val line = detector.describe(result)

                sampleCount++
                val isBlack = result.meanLuma < CREDITS_BLACK_FRAME_LUMA
                if (isBlack) {
                    blackFrameCount++
                    blackStreak++
                    if (blackStreak > maxBlackStreak) maxBlackStreak = blackStreak
                } else {
                    blackStreak = 0
                }
                if (result.hit) hitCount++

                android.util.Log.d(
                    CREDITS_DIAG_TAG,
                    ("sample n=%d inWindow=%s pos=%d rem=%d rel=%.3f pcResult=%d black=%s blackStreak=%d " +
                        "luma=%.1f dark=%.3f text=%.4f peak=%.3f rows=%d static=%.3f hit=%s triggered=%s")
                        .format(
                            sampleCount, inWindow, position, remaining,
                            if (duration > 0) position.toFloat() / duration else 0f,
                            pcResult, isBlack, blackStreak,
                            result.meanLuma, result.darkness, result.textDensity,
                            result.peakRowDensity, result.textRowCount, result.staticScore,
                            result.hit, result.triggered
                        )
                )

                debugText?.value = if (inWindow) {
                    "credits: $line pcFail=$pcFailCount  (mancano ${formatRemainingTime(remaining)})"
                } else {
                    "credits TEST fuori finestra: $line  (mancano ${formatRemainingTime(remaining)})"
                }

                if (inWindow && result.triggered) {
                    android.util.Log.i(
                        CREDITS_DIAG_TAG,
                        "trigger pos=$position rem=$remaining rel=%.3f samples=$sampleCount blackStreak=$blackStreak".format(
                            if (duration > 0) position.toFloat() / duration else 0f
                        )
                    )
                    latestCallback()
                }
            }
        } finally {
            android.util.Log.i(
                CREDITS_DIAG_TAG,
                "summary samples=$sampleCount pcFail=$pcFailCount blackFrames=$blackFrameCount " +
                    "maxBlackStreak=$maxBlackStreak hits=$hitCount triggered=${detector.isTriggered}"
            )
        }
    }
}

private fun formatRemainingTime(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSeconds = ms / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}
