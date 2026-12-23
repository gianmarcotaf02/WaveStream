package it.wavestream.app.ui.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultLivePlaybackSpeedControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.session.MediaSession
import dagger.hilt.android.AndroidEntryPoint
import it.wavestream.app.data.cache.NetworkMonitor
import it.wavestream.app.data.database.dao.WatchProgressDao
import it.wavestream.app.data.database.entity.ContentType
import it.wavestream.app.data.database.entity.WatchProgress
import it.wavestream.app.player.PlayNextManager
import it.wavestream.app.player.SleepTimerController
import it.wavestream.app.player.SubtitleManager
import it.wavestream.app.ui.theme.WaveStreamTheme
import it.wavestream.app.util.TitleCleaner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import javax.inject.Inject
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.common.util.UnstableApi
import it.wavestream.app.data.repository.DownloadContentManager
import it.wavestream.app.data.repository.CreditsSegmentEstimator
import it.wavestream.app.data.repository.MediaSegmentRepository
import it.wavestream.app.data.database.entity.SegmentType
import it.wavestream.app.data.database.entity.MediaSegment
import it.wavestream.app.credits.CreditsAudioMonitor
import it.wavestream.app.credits.AudioFingerprintCodec
import it.wavestream.app.player.CreditsDetector
import it.wavestream.app.player.engine.AudioOutputDeviceOption
import it.wavestream.app.player.engine.PlayerBackend
import it.wavestream.app.player.engine.PlayerStatsSnapshot
import it.wavestream.app.player.engine.SubtitleTrackOption
import it.wavestream.app.player.engine.VideoDecoderMode
import it.wavestream.app.player.engine.WaveAudioConfig
import it.wavestream.app.player.engine.WaveFrameRateManager
import it.wavestream.app.player.engine.WaveMpvEngine
import it.wavestream.app.player.engine.WavePlayerEngine
import it.wavestream.app.player.engine.WaveSubtitleConfig
import it.wavestream.app.player.engine.WaveVideoConfig
import it.wavestream.app.data.database.dao.DownloadedContentDao
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

/**
 * Video Player Activity with Media3 ExoPlayer + Jetpack Compose
 * Supports VOD, Live TV, subtitles, and auto-play next
 */
@AndroidEntryPoint
class PlayerActivity : ComponentActivity() {
    
    @Inject lateinit var networkMonitor: NetworkMonitor
    @Inject lateinit var watchProgressDao: WatchProgressDao
    @Inject lateinit var playNextManager: PlayNextManager
    @Inject lateinit var subtitleManager: SubtitleManager

    /**
     * true quando un sottotitolo è appena stato applicato al MediaItem e la sua traccia va
     * selezionata: Media3 la carica ma non la attiva da sola (i file scaricati hanno lingua
     * "und", nessuna lingua preferita corrisponde). Vedi selectPendingSubtitleTrack().
     */
    private var pendingSubtitleSelection = false
    @Inject lateinit var sleepTimerController: SleepTimerController
    @Inject lateinit var userPreferences: it.wavestream.app.data.preferences.UserPreferences
    @Inject lateinit var movieDao: it.wavestream.app.data.database.dao.MovieDao
    @Inject lateinit var seriesDao: it.wavestream.app.data.database.dao.SeriesDao
    @Inject lateinit var channelDao: it.wavestream.app.data.database.dao.ChannelDao
    @Inject lateinit var episodeDao: it.wavestream.app.data.database.dao.EpisodeDao
    @Inject lateinit var playlistRepository: it.wavestream.app.data.repository.PlaylistRepository
    @Inject lateinit var downloadContentManager: DownloadContentManager
    @Inject lateinit var downloadedContentDao: DownloadedContentDao
    @Inject lateinit var mediaSegmentRepository: MediaSegmentRepository
    @Inject lateinit var creditsAudioMonitor: CreditsAudioMonitor
    @Inject lateinit var streamProviderDao: it.wavestream.app.data.database.dao.StreamProviderDao
    
    private lateinit var player: ExoPlayer
    private lateinit var waveEngine: WavePlayerEngine
    private var mpvEngine: WaveMpvEngine? = null
    private val _activeBackend = mutableStateOf(PlayerBackend.MEDIA3_PRO)
    private val isMpvActive: Boolean get() = _activeBackend.value == PlayerBackend.LIBMPV
    private val _playerState = mutableStateOf<ExoPlayer?>(null)
    private var isHotReloading = false
    private var vodRetryCount = 0
    private var vodSwFallbackTried = false
    
    // Content data
    private var contentId: Long = 0
    private var contentType: ContentType = ContentType.MOVIE
    private var streamUrl: String = ""
    private var title: String = ""
    private var subtitle: String? = null
    private var profileId: Long = 1L
    private var seriesId: Long? = null
    private var season: Int? = null
    private var episode: Int? = null
    private var groupId: Long? = null

    // Fase 1 — marker esatti dei titoli di coda (Livello 0).
    private var creditsMarkerStartMs: Long? = null
    private var creditsMarkerEndMs: Long? = null
    private var creditsMarkerLoaded = false
    // Riferimento CREDITS di un episodio della stessa serie: usato per stimare la coda
    // quando IntroDB/marker non hanno il dato (evita di ripartire da zero ogni puntata).
    private var seriesCreditsReference: MediaSegment? = null
    // Sigla (intro): marker manuale inizio/fine + visibilità del pulsante "Salta sigla"
    private var introStartMs: Long? = null
    private var introEndMs: Long? = null
    private var seriesIntroReference: MediaSegment? = null
    private var introFingerprintActive = false
    private val _showSkipIntro = mutableStateOf(false)
    // Auto-skip della sigla: ON/OFF dalla preferenza `skip_intro`, con re-arm per episodio.
    // Il flag è legato a `introEndMs` (l'identità del marker in riproduzione): così torna
    // attivo su ogni nuovo episodio ma resta "consumato" se ti riporti indietro a rivedere
    // la stessa sigla.
    private val _skipIntroAutoEnabled = mutableStateOf(true)
    private var skipIntroAutoDoneForEnd: Long? = null
    // Sigla ignorata con la "x": il pulsante non ricompare per QUESTO marker (si azzera al
    // cambio episodio in onPlaybackContentChanged).
    private var skipIntroDismissedForEnd: Long? = null
    // Fase 2: esito del monitor audio, passato al watchdog come corroborazione.
    private val _audioCandidate = mutableStateOf(false)
    // Generazione di sessione: si incrementa ad ogni salto indietro e fa ripartire/re-armare
    // il watchdog video, oltre a resettare lo stato del trigger.
    private val _creditsSeekGeneration = mutableIntStateOf(0)
    
    // State for Compose
    private val _isLoading = mutableStateOf(true)
    private val _currentPosition = mutableLongStateOf(0L)
    private val _duration = mutableLongStateOf(0L)
    private val _isPlaying = mutableStateOf(false)
    private val _nextEpisode = mutableStateOf<NextEpisodeInfo?>(null)
    private val _playbackSpeed = mutableFloatStateOf(1.0f)
    private val _audioTracks = mutableStateOf<List<AudioTrackInfo>>(emptyList())
    private val _currentAudioTrack = mutableIntStateOf(0)
    private val _audioConfig = mutableStateOf(WaveAudioConfig())
    private val _audioFormatSummary = mutableStateOf("")
    private val _audioOutputDevices = mutableStateOf<List<AudioOutputDeviceOption>>(emptyList())
    private val _selectedAudioDeviceId = mutableStateOf<Int?>(null)
    private val _videoConfig = mutableStateOf(WaveVideoConfig())
    private val _playerStats = mutableStateOf(PlayerStatsSnapshot())
    private val _subtitleConfig = mutableStateOf(WaveSubtitleConfig())
    private val _subtitleTracks = mutableStateOf<List<SubtitleTrackOption>>(emptyList())
    private val _subtitlesDisabled = mutableStateOf(false)
    private val frameRateManager = WaveFrameRateManager()

    private var audioManagerForCallback: AudioManager? = null
    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshAudioOutputDevices()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshAudioOutputDevices()
        }
    }
    private val _autoPlayNextEnabled = mutableStateOf(true)
    private val _hasNextEpisode = mutableStateOf(false)
    private val _hasPreviousEpisode = mutableStateOf(false)
    private val _creditsDetectionEnabled = mutableStateOf(true)
    private val _creditsAudioEnabled = mutableStateOf(true)
    private val _creditsDebugEnabled = mutableStateOf(false)
    private val _introDbEnabled = mutableStateOf(true)
    private val _controlsVisible = mutableStateOf(true)

    // Live/DVR state (solo canali live) - timeshift stile Sky/DAZN
    private val _isLive = mutableStateOf(false)
    private val _isAtLiveEdge = mutableStateOf(true)
    // True solo se lo stream live espone una finestra DVR (HLS sliding window /
    // playlist EVENT): il timeshift indietro è possibile solo in quel caso.
    // Un MPEG-TS live progressivo non è seekable e non permette di tornare indietro.
    private val _isLiveSeekable = mutableStateOf(false)

    // Mini player live: video ridotto + lista canali della categoria
    private val _isMiniPlayer = mutableStateOf(false)
    private val _liveCategories = mutableStateOf<List<String>>(emptyList())
    private val _liveCategoryIndex = mutableIntStateOf(0)
    private val _liveChannels = mutableStateOf<List<MiniChannelInfo>>(emptyList())
    private val _currentChannelId = mutableLongStateOf(0L)

    // Categoria del canale live corrente: mostrata come sottotitolo sotto il
    // titolo nel player dei canali (testo più chiaro).
    private val _liveCategory = mutableStateOf<String?>(null)

    // Qualità video reale del flusso in riproduzione (es. "1080p"). Mostrata
    // nell'overlay dei controlli, a destra del titolo. Null finché la traccia
    // video non è nota; segue automaticamente i cambi di risoluzione (HLS adattivo).
    private val _videoQuality = mutableStateOf<String?>(null)

    // Metadati per l'overlay "in pausa" (stile Netflix). Solo VOD.
    private val _pauseInfo = mutableStateOf<PlayerPauseInfo?>(null)

    // Titolo mostrato in alto nel player. Per gli episodi il formato è **sempre**
    // "Nome serie • Titolo episodio" (fallback "Episodio X" quando il provider non
    // fornisce un titolo reale). Viene ricalcolato da `refreshPlayerTitle()` ad ogni
    // cambio di contenuto: apertura, "Prossimo" e "Precedente".
    private val _playerTitle = mutableStateOf("")

    // Sorgente (stream_providers.id) in riproduzione: serve a salvarne la qualità reale
    // al primo onVideoSizeChanged. -1 = non nota (es. serie/canali).
    private var sourceProviderId: Long = -1L
    // Ultima altezza già scritta in DB in questa sessione. onVideoSizeChanged scatta più
    // volte (primo frame, cambio traccia, rotazione) e i valori iniziali possono essere
    // provvisori: si aggiorna finché il valore cambia, così in DB resta quello finale.
    private var lastSavedHeight = -1
    
    // Seek state management - prevents reset during hold-to-seek
    private var isSeekingForward = false
    private var isSeekingBackward = false
    private var seekForwardSeconds = 10  // Loaded from preferences in onCreate
    private var seekBackwardSeconds = 10 // Loaded from preferences in onCreate
    private val _cumulativeSeekSeconds = mutableIntStateOf(0)
    private val _seekIndicatorVisible = mutableStateOf(false)
    private var seekAccumulationJob: kotlinx.coroutines.Job? = null

    // Feedback del seek "a barra nascosta" (D-pad sinistra/destra con controlli
    // chiusi): mostra per ~1s l'indicatore +N s / -N s senza riaprire la barra.
    private val _hiddenSeekSeconds = mutableIntStateOf(0)
    private val hiddenSeekHandler = Handler(Looper.getMainLooper())
    private val hiddenSeekClearRunnable = Runnable { _hiddenSeekSeconds.intValue = 0 }

    // Seek a barra nascosta con long-press (D-pad L/R tenuto premuto):
    // la ripetizione è gestita esplicitamente, così il seek continua avanti/indietro
    // senza dipendere dal key-repeat del framework (inaffidabile su Android TV).
    private val hiddenSeekRepeatHandler = Handler(Looper.getMainLooper())
    private var hiddenSeekRepeatRunnable: Runnable? = null
    private var hiddenSeekRepeatSeconds = 0
    private var hiddenSeekAccumulatedSeconds = 0

    // Callback stabile del timer "dormire": registrato sul singleton a ogni onCreate
    // e sganciato in onDestroy (confronto per identità, così una nuova Activity non
    // viene scalzata dalla vecchia in fase di chiusura).
    private val sleepTimerExpireCallback: () -> Unit = { onSleepTimerExpired() }
    
    // Countdown overlay "Prossimo episodio" (uniforme: 15s)
    private val DEFAULT_NEXT_COUNTDOWN_SECONDS = 15
    private val CREDITS_NEXT_COUNTDOWN_SECONDS = 15

    // "Salta sigla": dopo questo tempo il pulsante si preme da solo (riempimento accent).
    private val SKIP_INTRO_AUTO_SECONDS = 5

    // Finestra finale entro cui la card si arma anche senza un marker affidabile
    // (fallback: ultimi secondi dell'episodio). Combacia col countdown della card, cosi`
    // anello e numero restano coerenti.
    private val CREDITS_AUTOPLAY_TAIL_MS = 15_000L

    private val progressHandler = Handler(Looper.getMainLooper())
    private val nextEpisodeHandler = Handler(Looper.getMainLooper())
    private val bufferingHandler = Handler(Looper.getMainLooper())
    private var autoSaveCounter = 0
    private var nextEpisodeCountdown = DEFAULT_NEXT_COUNTDOWN_SECONDS
    // Scadenza assoluta del countdown dell'overlay (SystemClock.uptimeMillis): numero,
    // anello e salto leggono tutti questa, così non possono sfasarsi.
    private var nextEpisodeEndsAtMs = 0L
    private var nextEpisodeTriggered = false  // Prevent double trigger
    private var nextEpisodeLookupInFlight = false // Evita lookup concorrenti ripetute
    private var nextEpisodeUnavailable = false    // Nessun episodio successivo: stop ai retry
    // Evita switch di contenuto concorrenti: il countdown dell'overlay (tick a 0) e
    // `onPlaybackEnded` possono scattare nello stesso istante e avviare due volte la
    // stessa commutazione (doppio `setMediaItem` e contatore autoplay falsato, con
    // rischio di saltare un episodio).
    private var contentSwitchInFlight = false
    private var creditsTriggerLogged = false      // Diagnosi: log una volta per episodio
    private var creditsDetected = false       // Titoli di coda rilevati dall'analisi frame
    private var creditsDismissed = false      // L'utente ha ignorato l'overlay: non riproporlo per questo contenuto
    private var creditsTunnelLogged = false   // Diagnostica Passo 0: log tunneling una volta per playback
    
    // Auto-retry for live channel buffering
    private var bufferingRetryCount = 0
    private val MAX_BUFFERING_RETRIES = 8
    private val FIRST_RETRY_DELAY_MS = 3000L
    private val MAX_RETRY_DELAY_MS = 30000L

    // Varianti di formato per i canali live: molti provider servono lo stesso canale
    // sia come MPEG-TS (.ts) sia come HLS (.m3u8). Se il formato scelto non parte
    // (caricamento infinito) si passa automaticamente all'altro. Indice corrente in
    // streamVariantIndex, 0 = URL originale memorizzato in DB.
    private var streamVariants: List<String> = emptyList()
    private var streamVariantIndex = 0

    // True dopo il primo STATE_READY del canale corrente: su un rebuffer a flusso già
    // avviato il cambio di formato è rimandato, per non penalizzare la stabilità con
    // uno switch inutile durante un singhiozzo transitorio.
    private var hasReachedReady = false

    // Memorizza per ogni canale quale formato (.m3u8/.ts) ha funzionato, così gli avvii
    // successivi partono direttamente con quello giusto: nessun tentativo a vuoto.
    private val streamFormatPrefs by lazy {
        getSharedPreferences("stream_format_prefs", Context.MODE_PRIVATE)
    }
    
    // Sotto questa soglia (ms) si considera il player "sul live"
    private val LIVE_EDGE_THRESHOLD_MS = 5_000L

    // Passo del timeshift live (tasti indietro/avanti nel player)
    private val LIVE_TIMESHIFT_STEP_MS = 10_000L

    // Passo del seek rapido con la barra dei controlli nascosta (D-pad L/R)
    private val HIDDEN_SEEK_STEP_SECONDS = 10

    // Long-press: attesa iniziale e intervallo tra un passo e l'altro del seek rapido.
    private val HIDDEN_SEEK_REPEAT_INITIAL_DELAY_MS = 400L
    private val HIDDEN_SEEK_REPEAT_INTERVAL_MS = 250L

    // Sotto questa differenza (ms) un seek non è considerato un "salto indietro"
    // (evita reset inutili su micro-aggiustamenti del player).
    private val BACKWARD_SEEK_RESET_MS = 10_000L

    // Finestra iniziale in cui il monitor audio cerca la sigla (Fase 4).
    private val INTRO_SCAN_MS = 15 * 60 * 1000L

    /** Etichetta della qualità a partire dall'altezza della traccia video (0 = ignota). */
    private fun videoQualityLabel(height: Int): String? = when {
        height >= 2160 -> "4K"
        height >= 1440 -> "1440p"
        height >= 1080 -> "1080p"
        height >= 720 -> "720p"
        height >= 576 -> "576p"
        height >= 480 -> "480p"
        height >= 360 -> "360p"
        height > 0 -> "${height}p"
        else -> null
    }

    private fun calculateRetryDelay(attempt: Int): Long {
        return (FIRST_RETRY_DELAY_MS + (attempt.toLong() * attempt * 500L))
            .coerceAtMost(MAX_RETRY_DELAY_MS)
    }
    
    // Auto-retry runnable for buffering - must use explicit function to avoid recursive type inference
    private val bufferingTimeoutRunnable: Runnable = object : Runnable {
        override fun run() {
            handleBufferingTimeout()
        }
    }
    
    private fun handleBufferingTimeout() {
        if (contentType == ContentType.CHANNEL && ::player.isInitialized) {
            // Prima di ritentare lo stesso URL, prova il formato alternativo (es. .ts -> .m3u8).
            // È la causa tipica del "caricamento infinito" sui canali live serviti in HLS.
            if (trySwitchStreamVariant()) return

            bufferingRetryCount++
            android.util.Log.w("PlayerActivity", "Buffering timeout - retry attempt $bufferingRetryCount of $MAX_BUFFERING_RETRIES")
            
            if (bufferingRetryCount >= MAX_BUFFERING_RETRIES) {
                // All retries failed - close player
                android.util.Log.e("PlayerActivity", "All $MAX_BUFFERING_RETRIES retry attempts failed - closing player")
                android.widget.Toast.makeText(this, "Impossibile riprodurre il canale. Riprova più tardi.", android.widget.Toast.LENGTH_LONG).show()
                finish()
                return
            }
            
            // Show retry feedback
            if (bufferingRetryCount > 1) {
                android.widget.Toast.makeText(
                    this,
                    "Riconnessione... (tentativo $bufferingRetryCount/$MAX_BUFFERING_RETRIES)",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            
            // Aggressive retry: completely recreate media item
            forceReloadStream()
        }
    }
    
    /**
     * Force reload the stream completely - recreates the media item
     * More aggressive than just calling prepare()
     */
    private fun forceReloadStream() {
        if (!::player.isInitialized) return
        
        try {
            val urlToLoad = currentVariantUrl()
            android.util.Log.d("PlayerActivity", "Force reloading stream: $urlToLoad")
            
            player.stop()
            player.clearMediaItems()
            
            val mediaItem = androidx.media3.common.MediaItem.Builder()
                .setUri(android.net.Uri.parse(urlToLoad))
                .build()
            
            player.setMediaItem(mediaItem)
            player.prepare()
            player.play()
            
            val nextDelay = calculateRetryDelay(bufferingRetryCount)
            android.util.Log.d("PlayerActivity", "Next retry in ${nextDelay}ms (attempt $bufferingRetryCount)")
            bufferingHandler.postDelayed(bufferingTimeoutRunnable, nextDelay)
        } catch (e: Exception) {
            android.util.Log.e("PlayerActivity", "Force reload failed: ${e.message}", e)
            if (bufferingRetryCount >= MAX_BUFFERING_RETRIES) {
                finish()
            } else {
                bufferingRetryCount++
                val retryDelay = calculateRetryDelay(bufferingRetryCount)
                bufferingHandler.postDelayed({ forceReloadStream() }, retryDelay)
            }
        }
    }

    /**
     * Costruisce le varianti di URL per un canale live. Per un URL Xtream/M3U .ts
     * aggiunge la variante .m3u8 (e viceversa), preservando l'eventuale query string.
     *
     * Ordine: se per questo canale è già noto il formato che funziona, si parte da quello;
     * altrimenti si preferisce HLS (.m3u8), più resiliente ai singhiozzi del provider.
     * Il fallback automatico copre comunque i canali serviti solo in uno dei due formati.
     */
    private fun buildStreamVariants(url: String): List<String> {
        if (contentType != ContentType.CHANNEL || url.isBlank()) return listOf(url)
        val queryIndex = url.indexOf('?')
        val pathEnd = if (queryIndex >= 0) queryIndex else url.length
        val path = url.substring(0, pathEnd)
        val ext = when {
            path.endsWith(".ts", ignoreCase = true) -> ".ts"
            path.endsWith(".m3u8", ignoreCase = true) -> ".m3u8"
            else -> return listOf(url)
        }
        val hlsUrl = if (ext == ".m3u8") url else url.replaceRange(pathEnd - 3, pathEnd, ".m3u8")
        val tsUrl = if (ext == ".ts") url else url.replaceRange(pathEnd - 5, pathEnd, ".ts")
        return when (preferredFormatIsHls(url)) {
            true -> listOf(hlsUrl, tsUrl)
            false -> listOf(tsUrl, hlsUrl)
            null -> listOf(hlsUrl, tsUrl)
        }
    }

    /** Chiave stabile per canale: URL senza query string ed estensione. */
    private fun streamFormatKey(url: String): String =
        url.substringBefore('?').substringBeforeLast('.')

    /** Formato preferito memorizzato per il canale: true=HLS, false=TS, null=mai provato. */
    private fun preferredFormatIsHls(url: String): Boolean? {
        val key = streamFormatKey(url)
        if (key.isBlank()) return null
        return when (streamFormatPrefs.getString(key, null)) {
            "hls" -> true
            "ts" -> false
            else -> null
        }
    }

    /** Salva il formato attualmente in riproduzione come preferito per il canale. */
    private fun rememberCurrentStreamFormat() {
        if (streamUrl.isBlank()) return
        val key = streamFormatKey(streamUrl)
        if (key.isBlank()) return
        val activeIsHls = currentVariantUrl().substringBefore('?').endsWith(".m3u8", ignoreCase = true)
        val value = if (activeIsHls) "hls" else "ts"
        if (streamFormatPrefs.getString(key, null) != value) {
            streamFormatPrefs.edit().putString(key, value).apply()
        }
    }

    /** URL attualmente in uso (variante selezionata). */
    private fun currentVariantUrl(): String =
        streamVariants.getOrElse(streamVariantIndex) { streamUrl }

    /**
     * Se esiste una variante di formato non ancora provata, passa alla successiva e
     * ricarica. Ritorna true se il reload è stato avviato.
     */
    private fun trySwitchStreamVariant(): Boolean {
        if (contentType != ContentType.CHANNEL) return false
        if (streamVariantIndex >= streamVariants.lastIndex) return false
        streamVariantIndex++
        bufferingRetryCount = 0
        bufferingHandler.removeCallbacks(bufferingTimeoutRunnable)
        android.util.Log.w(
            "PlayerActivity",
            "Cambio formato stream -> ${currentVariantUrl()} (variante ${streamVariantIndex + 1}/${streamVariants.size})"
        )
        forceReloadStream()
        return true
    }
    
    // MediaSession for headphone/Bluetooth button controls
    private var mediaSession: MediaSession? = null
    
    // Receiver for when headphones are unplugged
    private val audioNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                // Pause playback when headphones are unplugged
                if (::player.isInitialized && player.isPlaying) {
                    player.pause()
                }
            }
        }
    }
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Aggancia esplicitamente i tasti volume fisici allo stream media (Android TV / Stick)
        volumeControlStream = AudioManager.STREAM_MUSIC

        // Timer "dormire": la nuova istanza del player prende in carico la scadenza,
        // mantenendo attivo il conto alla rovescia impostato sull'episodio precedente.
        sleepTimerController.bindOnExpire(sleepTimerExpireCallback)
        
        // Get intent data
        contentId = intent.getLongExtra("content_id", 0)
        contentType = ContentType.valueOf(intent.getStringExtra("content_type") ?: "MOVIE")
        streamUrl = intent.getStringExtra("stream_url") ?: ""
        title = intent.getStringExtra("title") ?: ""
        subtitle = intent.getStringExtra("subtitle")
        profileId = intent.getLongExtra("profile_id", -1L).takeIf { it > 0L }
            // Il player non riceve sempre il profilo dall'intent (hero, griglie, ecc.):
            // senza questo fallback restava il default 1L e i progressi finivano sul
            // profilo sbagliato → niente "Riprendi"/"Continua a guardare".
            ?: userPreferences.getCurrentProfileIdSync()
            ?: 1L
        seriesId = intent.getLongExtra("series_id", -1).takeIf { it > 0 }
        season = intent.getIntExtra("season", -1).takeIf { it > 0 }
        episode = intent.getIntExtra("episode", -1).takeIf { it > 0 }
        groupId = intent.getLongExtra("group_id", -1).takeIf { it > 0 }
        sourceProviderId = intent.getLongExtra("source_provider_id", -1L)
        
        // Titolo subito disponibile: verrà raffinato in "Nome serie • Titolo episodio"
        // appena l'episodio in riproduzione è risolto dal DB.
        _playerTitle.value = title
        android.util.Log.d("PlayerActivity", "Intent: contentId=$contentId, type=$contentType, streamUrl=$streamUrl, title=$title")
        
        // Register receiver for headphone unplugged events
        val intentFilter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(audioNoisyReceiver, intentFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(audioNoisyReceiver, intentFilter)
        }
        
        // Keep screen on during playback to prevent standby
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        
        try {
            initPlayer()
            setupMediaSession()
            
            // START PLAYBACK IMMEDIATELY if URL is already available
            if (streamUrl.isNotEmpty()) {
                android.util.Log.d("PlayerActivity", "Stream URL available from intent - starting playback immediately")
                startPlayback()
            }
        } catch (e: Exception) {
            android.util.Log.e("PlayerActivity", "Player init failed: ${e.message}", e)
            android.util.Log.e("PlayerActivity", "Stacktrace: ${android.util.Log.getStackTraceString(e)}")
            android.widget.Toast.makeText(
                this, 
                "Errore player: ${e.message?.take(80) ?: "sconosciuto"}", 
                android.widget.Toast.LENGTH_LONG
            ).show()
            // Release resources if player was partially initialized
            try { if (::player.isInitialized) player.release() } catch (_: Exception) {}
            finish()
            return
        }
        
        // Metadati per l'overlay "in pausa" (stile Netflix): caricati dal DB già
        // arricchito da TMDB. Solo per VOD (film/serie), mai per i canali live.
        if (contentType != ContentType.CHANNEL) {
            lifecycleScope.launch { _pauseInfo.value = loadPauseInfo() }
        }

        // Load remaining data in background (preferences, DB fetches, next/prev episodes)
        lifecycleScope.launch {
            // Load seek preferences
            seekForwardSeconds = userPreferences.getSeekForwardSeconds()
            seekBackwardSeconds = userPreferences.getSeekBackwardSeconds()
            android.util.Log.d("PlayerActivity", "Seek settings loaded: forward=${seekForwardSeconds}s, backward=${seekBackwardSeconds}s")

            // Canali live: carica la categoria da mostrare come sottotitolo sotto il titolo
            if (contentType == ContentType.CHANNEL && contentId > 0) {
                withContext(Dispatchers.IO) { channelDao.getChannelById(contentId)?.category }
                    ?.takeIf { it.isNotBlank() }
                    ?.let { _liveCategory.value = it }
            }
            
            if (streamUrl.isEmpty() && contentId > 0) {
                android.util.Log.d("PlayerActivity", "Stream URL empty, fetching from database...")
                streamUrl = fetchStreamUrlFromDatabase() ?: ""
                android.util.Log.d("PlayerActivity", "Fetched streamUrl: $streamUrl")
                
                if (streamUrl.isEmpty()) {
                    android.util.Log.e("PlayerActivity", "Stream URL is empty!")
                    android.widget.Toast.makeText(this@PlayerActivity, "Errore: URL streaming mancante", android.widget.Toast.LENGTH_LONG).show()
                    finish()
                    return@launch
                }
                
                // Start playback now that we have the URL
                startPlayback()
                // La serie è stata risolta nell'episodio da riprodurre: aggiorna subito
                // il titolo nel formato "Nome serie • Titolo episodio".
                _playerTitle.value = computePlayerTitle()
            }
            
            // Check for downloaded content (only for VOD) and switch to cache if found
            if (contentType != ContentType.CHANNEL) {
                val isDownloaded = withContext(Dispatchers.IO) {
                    downloadedContentDao.getByContent(contentType, contentId)?.isComplete == true
                }
                if (isDownloaded) {
                    android.util.Log.d("PlayerActivity", "Switching to offline cache: $title")
                    player.stop()
                    player.clearMediaItems()
                    val cacheFactory = downloadContentManager.cacheDataSourceFactory
                    val cacheMediaSourceFactory = DefaultMediaSourceFactory(cacheFactory)
                    val cacheMediaSource = cacheMediaSourceFactory.createMediaSource(
                        MediaItem.fromUri(Uri.parse(streamUrl))
                    )
                    player.setMediaSource(cacheMediaSource)
                    player.prepare()
                    player.play()
                }
            }
            
            // Note: il volume iniziale (0..200%, default 100%) e la modalità DSP sono applicati
            // direttamente da WavePlayerEngine in initPlayer().
            
            // Restore watch progress for VOD
            if (contentType != ContentType.CHANNEL) {
                val progress = withContext(Dispatchers.IO) {
                    watchProgressDao.getProgress(profileId, contentType, contentId)
                }
                progress?.let {
                    if (it.position > 0 && it.position < it.duration - 30_000) {
                        player.seekTo(it.position)
                    }
                }
            }
            
            // Check auto-play preferences
            _autoPlayNextEnabled.value = userPreferences.getAutoPlayNext()
            _creditsDetectionEnabled.value = userPreferences.getCreditsDetectionEnabled()
            _creditsDebugEnabled.value = userPreferences.getCreditsDebugEnabled()
            _creditsAudioEnabled.value = userPreferences.getCreditsAudioEnabled()
            _introDbEnabled.value = userPreferences.getIntroDbEnabled()
            _skipIntroAutoEnabled.value = userPreferences.getSkipIntroEnabled()
            creditsAudioMonitor.enabled = _creditsAudioEnabled.value
            
            // Check if next episode exists
            val next = playNextManager.getNext(
                contentType = contentType,
                contentId = contentId,
                seriesId = seriesId,
                season = season,
                episode = episode,
                groupId = groupId
            )
            _hasNextEpisode.value = next != null
            
            // Check if previous episode exists
            val prev = playNextManager.getPrevious(
                contentType = contentType,
                contentId = contentId,
                seriesId = seriesId,
                season = season,
                episode = episode,
                groupId = groupId
            )
            _hasPreviousEpisode.value = prev != null

            // Titolo uniforme anche quando il player si apre direttamente su un episodio
            // (dettaglio, "guarda ora", download) invece che passando dal hero.
            _playerTitle.value = computePlayerTitle()
        }
        
        setContent {
            WaveStreamTheme {
                val isLoading by remember { _isLoading }
                val currentPosition by remember { _currentPosition }
                val duration by remember { _duration }
                val isPlaying by remember { _isPlaying }
                val nextEpisode by remember { _nextEpisode }
                val playbackSpeed by remember { _playbackSpeed }
                val audioTracks by remember { _audioTracks }
                val currentAudioTrack by remember { _currentAudioTrack }
                val videoQuality by remember { _videoQuality }
                val hasNextEpisode by remember { _hasNextEpisode }
                val hasPreviousEpisode by remember { _hasPreviousEpisode }
                val cumulativeSeekSeconds by remember { _cumulativeSeekSeconds }
                val seekIndicatorVisible by remember { _seekIndicatorVisible }
                val hiddenSeekSeconds by remember { _hiddenSeekSeconds }
                
                val controlsVisible by remember { _controlsVisible }
                // Timer "dormire" condiviso: sopravvive al cambio di episodio (prec./succ.)
                // invece di ripartire da zero a ogni ricomposizione del player.
                val sleepTimerState by sleepTimerController.state.collectAsState()
                val activePlayer = _playerState.value ?: player
                
                TvPlayerScreen(
                    player = activePlayer,
                    title = _playerTitle.value,
                    subtitle = if (contentType == ContentType.CHANNEL) _liveCategory.value else subtitle,
                    videoQuality = videoQuality,
                    isLoading = isLoading,
                    currentPosition = currentPosition,
                    duration = duration,
                    isPlaying = isPlaying,
                    controlsVisible = controlsVisible,
                    onControlsVisibilityChanged = { visible -> _controlsVisible.value = visible },
                    onPlayPause = { togglePlayPause() },
                    onSeek = { updateSeekOffset(it) },
                    onSeekConfirm = { confirmSeek() },
                    onSeekCancel = { cancelSeek() },
                    onSeekBack = { seekBy(-LIVE_TIMESHIFT_STEP_MS, fromLiveControls = true) },
                    onSeekForward = { seekBy(LIVE_TIMESHIFT_STEP_MS, fromLiveControls = true) },
                    onRestart = { 
                        resetAutoPlayCounter()
                        player.seekTo(0) 
                    },
                    onSubtitles = { showSubtitlePicker() },
                    onBack = { finish() },
                    nextEpisode = nextEpisode,
                    onPlayNext = { playNextEpisode() },
                    onCancelNext = { cancelNextEpisodeOverlay() },
                    playbackSpeed = playbackSpeed,
                    onSpeedChange = { 
                        resetAutoPlayCounter()
                        cyclePlaybackSpeed() 
                    },
                    audioTracks = audioTracks,
                    currentAudioTrack = currentAudioTrack,
                    onAudioTrackChange = { 
                        resetAutoPlayCounter()
                        selectAudioTrack(it) 
                    },
                    audioConfig = _audioConfig.value,
                    audioFormatSummary = _audioFormatSummary.value,
                    onAudioConfigChange = { newConfig ->
                        resetAutoPlayCounter()
                        onAudioConfigChanged(newConfig)
                    },
                    audioOutputDevices = _audioOutputDevices.value,
                    selectedAudioDeviceId = _selectedAudioDeviceId.value,
                    onAudioOutputDeviceSelect = { option ->
                        resetAutoPlayCounter()
                        onAudioOutputDeviceSelected(option)
                    },
                    videoConfig = _videoConfig.value,
                    playerStats = _playerStats.value,
                    onVideoConfigChange = { newConfig ->
                        resetAutoPlayCounter()
                        onVideoConfigChanged(newConfig)
                    },
                    subtitleConfig = _subtitleConfig.value,
                    subtitleTracks = _subtitleTracks.value,
                    subtitlesDisabled = _subtitlesDisabled.value,
                    onSubtitleConfigChange = { newConfig ->
                        resetAutoPlayCounter()
                        onSubtitleConfigChanged(newConfig)
                    },
                    onSubtitleTrackSelect = { track ->
                        resetAutoPlayCounter()
                        selectSubtitleTrack(track)
                    },
                    activeBackend = _activeBackend.value,
                    onMpvSurfaceReady = { surface -> mpvEngine?.attachSurface(surface) },
                    onMpvSurfaceDestroyed = { mpvEngine?.detachSurface() },
                    autoPlayEnabled = _autoPlayNextEnabled.value,
                    hasNextEpisode = hasNextEpisode,
                    hasPreviousEpisode = hasPreviousEpisode,
                    onPlayPrevious = { playPreviousEpisode() },
                    creditsDetectionEnabled = _creditsDetectionEnabled.value,
                    onCreditsDetected = { onCreditsDetected() },
                    creditsDetectionDebug = _creditsDebugEnabled.value,
                    creditsSessionKey = _creditsSeekGeneration.intValue,
                    onMarkCredits = { markSegmentNow(SegmentType.CREDITS) },
                    onMarkIntro = { markIntroNow() },
                    showSkipIntro = _showSkipIntro.value,
                    onSkipIntro = { skipIntro() },
                    onDismissIntro = { dismissSkipIntro() },
                    skipIntroAutoSeconds = if (_skipIntroAutoEnabled.value && skipIntroAutoDoneForEnd != introEndMs) {
                        SKIP_INTRO_AUTO_SECONDS
                    } else 0,
                    audioCandidate = _audioCandidate.value,
                    isLiveChannel = contentType == ContentType.CHANNEL,
                    isAtLiveEdge = _isAtLiveEdge.value,
                    isLiveSeekable = _isLiveSeekable.value,
                    onReturnToLive = { returnToLive() },
                    isMiniPlayer = _isMiniPlayer.value,
                    onToggleMiniPlayer = { toggleMiniPlayer() },
                    liveCategories = _liveCategories.value,
                    liveCategoryIndex = _liveCategoryIndex.intValue,
                    onCategoryChange = { loadChannelsForCategory(it) },
                    liveChannels = _liveChannels.value,
                    currentChannelId = _currentChannelId.longValue,
                    onChannelSelect = { onMiniChannelSelected(it) },
                    cumulativeSeekSeconds = cumulativeSeekSeconds,
                    seekIndicatorVisible = seekIndicatorVisible,
                    hiddenSeekSeconds = hiddenSeekSeconds,
                    showStillWatching = remember { _showStillWatching }.value,
                    pauseInfo = _pauseInfo.value,
                    onStillWatchingContinue = { 
                        resetAutoPlayCounter()
                        player.play()
                    },
                    sleepTimerMinutes = sleepTimerState.minutes,
                    sleepRemainingSeconds = sleepTimerState.remainingSeconds,
                    onSleepTimerSelect = { minutes -> sleepTimerController.setTimer(minutes) }
                )
            }
        }
    }
    
    @Suppress("DEPRECATION")
    override fun finish() {
        super.finish()
        overridePendingTransition(it.wavestream.app.R.anim.zoom_out_enter, it.wavestream.app.R.anim.zoom_out_exit)
    }
    
    @androidx.annotation.OptIn(UnstableApi::class)
    private fun initPlayer(
        overrideAudio: WaveAudioConfig? = null,
        overrideVideo: WaveVideoConfig? = null
    ) {
        val isLive = contentType == ContentType.CHANNEL

        // Carica le configurazioni Audio Pro, Video Pro e Sottotitoli Pro prima di costruire motore e LoadControl
        val initialAudioConfig = overrideAudio ?: runCatching {
            kotlinx.coroutines.runBlocking(Dispatchers.IO) { userPreferences.getWaveAudioConfig() }
        }.getOrDefault(WaveAudioConfig())
        _audioConfig.value = initialAudioConfig

        val initialVideoConfig = overrideVideo ?: runCatching {
            kotlinx.coroutines.runBlocking(Dispatchers.IO) { userPreferences.getWaveVideoConfig() }
        }.getOrDefault(WaveVideoConfig())
        _videoConfig.value = initialVideoConfig

        if (overrideAudio == null && overrideVideo == null) {
            _subtitleConfig.value = runCatching {
                kotlinx.coroutines.runBlocking(Dispatchers.IO) { userPreferences.getWaveSubtitleConfig() }
            }.getOrDefault(WaveSubtitleConfig())
        }

        _activeBackend.value = initialVideoConfig.backend

        // WavePlayerEngine: sempre creato per esporre i helper e mantenere `player` valido
        // come fallback sicuro anche quando è attivo libmpv.
        waveEngine = WavePlayerEngine(
            context = this,
            audioBufferSink = creditsAudioMonitor.sink,
            initialConfig = initialAudioConfig,
            initialVideoConfig = initialVideoConfig
        )
        val loadControl = waveEngine.createLoadControl(isLive, initialVideoConfig.bufferProfile)

        if (initialVideoConfig.backend == PlayerBackend.LIBMPV) {
            val mpv = WaveMpvEngine(object : WaveMpvEngine.Listener {
                override fun onStateChanged(isLoading: Boolean, isPlaying: Boolean) {
                    _isLoading.value = isLoading
                    _isPlaying.value = isPlaying
                }

                override fun onProgressChanged(positionMs: Long, durationMs: Long) {
                    _currentPosition.longValue = positionMs
                    if (durationMs > 0L) _duration.longValue = durationMs
                    if (_videoConfig.value.statsForNerdsEnabled) {
                        mpvEngine?.let { engine ->
                            _playerStats.value = engine.collectStatsSnapshot(
                                displayHz = frameRateManager.getCurrentRefreshRate(this@PlayerActivity),
                                bufferProfile = _videoConfig.value.bufferProfile
                            )
                        }
                    }
                }

                override fun onTracksChanged(
                    audioTracks: List<AudioTrackInfo>,
                    subtitleTracks: List<SubtitleTrackOption>,
                    audioSummary: String
                ) {
                    _audioTracks.value = audioTracks
                    audioTracks.firstOrNull { it.isSelected }?.let { _currentAudioTrack.intValue = it.index }
                    _subtitleTracks.value = subtitleTracks
                    _subtitlesDisabled.value = subtitleTracks.isNotEmpty() && subtitleTracks.none { it.isSelected }
                    _audioFormatSummary.value = if (audioSummary.isNotBlank()) "mpv · $audioSummary" else "libmpv"
                }

                override fun onVideoSizeChanged(width: Int, height: Int, fps: Float) {
                    if (height > 0 && fps > 0f) {
                        frameRateManager.applyFrameRate(this@PlayerActivity, fps, _videoConfig.value.afrMode)
                    }
                }

                override fun onPlaybackEnded() {
                    onPlaybackEnded()
                }

                override fun onError(message: String) {
                    android.widget.Toast.makeText(this@PlayerActivity, message, android.widget.Toast.LENGTH_LONG).show()
                }
            })
            mpv.initialize(this, initialAudioConfig, initialVideoConfig, _subtitleConfig.value)
            mpvEngine = mpv
        }

        // OkHttp DataSource: connection pooling + keep-alive RIUSATI tra segmenti HLS e
        // cambi canale (zapping più rapido: niente nuovo handshake DNS/TLS a ogni canale),
        // redirect cross-protocol (http↔https) gestiti nativamente — con
        // DefaultHttpDataSource i canali dietro redirect spesso non partivano
        val streamingHttpClient = okhttp3.OkHttpClient.Builder()
            .connectTimeout(if (isLive) 10_000 else 15_000, java.util.concurrent.TimeUnit.MILLISECONDS)
            .readTimeout(if (isLive) 15_000 else 20_000, java.util.concurrent.TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .connectionPool(okhttp3.ConnectionPool(6, 5, java.util.concurrent.TimeUnit.MINUTES))
            .build()
        val httpDataSourceFactory = OkHttpDataSource.Factory(streamingHttpClient)
            .setUserAgent("WaveStream/1.0")

        val dataSourceFactory = DefaultDataSource.Factory(this, httpDataSourceFactory)

        // Factory "live-aware": sui canali HLS (.m3u8) usa chunkless preparation
        // (avvio senza scaricare prima l'intera playlist media), il resto invariato
        val hlsFactory = HlsMediaSource.Factory(dataSourceFactory)
            .setAllowChunklessPreparation(true)
        val delegateFactory = DefaultMediaSourceFactory(dataSourceFactory)
        val mediaSourceFactory = object : MediaSource.Factory {
            override fun setDrmSessionManagerProvider(
                drmSessionManagerProvider: androidx.media3.exoplayer.drm.DrmSessionManagerProvider
            ): MediaSource.Factory {
                hlsFactory.setDrmSessionManagerProvider(drmSessionManagerProvider)
                delegateFactory.setDrmSessionManagerProvider(drmSessionManagerProvider)
                return this
            }

            override fun setLoadErrorHandlingPolicy(
                loadErrorHandlingPolicy: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
            ): MediaSource.Factory {
                hlsFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
                delegateFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
                return this
            }

            override fun createMediaSource(mediaItem: MediaItem): MediaSource {
                val url = mediaItem.localConfiguration?.uri?.toString().orEmpty()
                return if (isLive && url.contains(".m3u8")) {
                    hlsFactory.createMediaSource(mediaItem)
                } else {
                    delegateFactory.createMediaSource(mediaItem)
                }
            }

            override fun getSupportedTypes(): IntArray = intArrayOf(
                androidx.media3.common.C.CONTENT_TYPE_HLS,
                androidx.media3.common.C.CONTENT_TYPE_OTHER
            )
        }

        // Crea il player usando WavePlayerEngine già inizializzato sopra
        player = waveEngine.createPlayer(
            loadControl = loadControl,
            mediaSourceFactory = mediaSourceFactory,
            isLive = isLive
        )
        _playerState.value = player
        refreshAudioOutputDevices()
        val audioMgr = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        audioManagerForCallback = audioMgr
        audioMgr?.registerAudioDeviceCallback(audioDeviceCallback, Handler(Looper.getMainLooper()))
        
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> {
                        _isLoading.value = true
                        
                        // Timeout per i canali live: corto all'avvio (zapping rapido, si
                        // passa subito al formato alternativo se non parte), più lungo dopo
                        // che il flusso era già partito (evita switch su singhiozzi brevi).
                        if (contentType == ContentType.CHANNEL) {
                            val timeoutMs = if (hasReachedReady) 6_000L else 3_000L
                            bufferingHandler.removeCallbacks(bufferingTimeoutRunnable)
                            bufferingHandler.postDelayed(bufferingTimeoutRunnable, timeoutMs)
                        }
                    }
                    Player.STATE_READY -> {
                        _isLoading.value = false
                        bufferingHandler.removeCallbacks(bufferingTimeoutRunnable) // Cancel timeout
                        bufferingRetryCount = 0  // Reset retry counter on successful playback
                        vodRetryCount = 0
                        hasReachedReady = true
                        // Il formato corrente funziona: memorizzalo per gli avvii successivi
                        if (contentType == ContentType.CHANNEL) rememberCurrentStreamFormat()
                        updateAudioTracks()  // Populate audio tracks when ready
                        updateSubtitleTracks()
                        _audioFormatSummary.value = waveEngine.formatAudioSummary(player.audioFormat)
                        frameRateManager.applyFrameRate(
                            this@PlayerActivity,
                            player.videoFormat?.frameRate ?: 0f,
                            _videoConfig.value.afrMode
                        )
                        if (contentType == ContentType.CHANNEL) updateLiveState()

                        // ===== Diagnostica Passo 0: tunneling + formato video =====
                        if (!creditsTunnelLogged) {
                            creditsTunnelLogged = true
                            val tunneling = try {
                                if (::player.isInitialized) player.isTunnelingEnabled else false
                            } catch (_: Exception) { false }
                            val vFormat = player.videoFormat
                            val aFormat = player.audioFormat
                            android.util.Log.i(
                                "CreditsDiag",
                                "playback contentType=$contentType contentId=$contentId " +
                                    "tunneling=$tunneling video=${vFormat?.sampleMimeType ?: "-"}@${vFormat?.width ?: 0}x${vFormat?.height ?: 0} " +
                                    "audio=${aFormat?.sampleMimeType ?: "-"} durMs=${player.duration} " +
                                    "streamIsHls=${currentVariantUrl().substringBefore('?').endsWith(".m3u8", true)}"
                            )
                        }
                    }
                    Player.STATE_ENDED, Player.STATE_IDLE -> {
                         bufferingHandler.removeCallbacks(bufferingTimeoutRunnable) // Cancel timeout
                         if (state == Player.STATE_ENDED) onPlaybackEnded()
                    }
                    else -> {}
                }
            }
            
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                if (videoSize.height > 0) {
                    frameRateManager.applyFrameRate(
                        this@PlayerActivity,
                        player.videoFormat?.frameRate ?: 0f,
                        _videoConfig.value.afrMode
                    )
                }
                _videoQuality.value = videoQualityLabel(videoSize.height)
                // Qualità REALE della sorgente: è l'unico dato verificato sul contenuto
                // effettivamente riproducibile (quello nel DB è dedotto dal nome).
                // Salvato una volta per sessione, così il menu delle versioni può
                // mostrare un badge affidabile invece di una supposizione.
                val height = videoSize.height
                if (height > 0 && height != lastSavedHeight && sourceProviderId > 0) {
                    lastSavedHeight = height
                    lifecycleScope.launch {
                        runCatching { streamProviderDao.updateDetectedHeight(sourceProviderId, height) }
                    }
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                // L'elenco audio non e' definitivo al primo STATE_READY: su manifest HLS e
                // flussi live le tracce arrivano (o cambiano) dopo. Senza questo refresh
                // il pulsante "audio" restava nascosto perche' la lista era quella del
                // primo ready, spesso con una sola traccia.
                updateAudioTracks()
                updateSubtitleTracks()
                _audioFormatSummary.value = waveEngine.formatAudioSummary(player.audioFormat)

                // La traccia testuale compare qui dopo replaceMediaItem: è il momento in cui
                // possiamo forzarne la selezione.
                selectPendingSubtitleTrack()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlaying.value = isPlaying
                if (isPlaying) {
                    startProgressUpdates()
                } else {
                    stopProgressUpdates()
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                // Salto indietro: annulla overlay/trigger e ri-arma la detection,
                // così il meccanismo non resta "acceso" mentre si riavvolge.
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    // Qualsiasi seek rompe la continuità dei frame: ri-arma il watchdog.
                    _creditsSeekGeneration.intValue++
                    if (newPosition.positionMs < oldPosition.positionMs - BACKWARD_SEEK_RESET_MS) {
                        onBackwardSeek()
                    }
                }
            }
            
            override fun onPlayerError(error: PlaybackException) {
                android.util.Log.e("PlayerActivity", "Playback error: ${error.message}")
                
                // Auto-retry on error for live channels
                if (contentType == ContentType.CHANNEL) {
                    // Prova prima il formato alternativo (.ts <-> .m3u8) invece di
                    // ritentare all'infinito lo stesso URL che non parte.
                    if (trySwitchStreamVariant()) return

                    bufferingRetryCount++
                    
                    if (bufferingRetryCount < MAX_BUFFERING_RETRIES) {
                        android.util.Log.w("PlayerActivity", "Error recovery - retry attempt $bufferingRetryCount")
                        if (bufferingRetryCount > 1) {
                            android.widget.Toast.makeText(
                                this@PlayerActivity,
                                "Errore stream, riconnessione... (tentativo $bufferingRetryCount/$MAX_BUFFERING_RETRIES)",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                        
                        // Exponential backoff for retry delay
                        val retryDelay = calculateRetryDelay(bufferingRetryCount)
                        bufferingHandler.postDelayed({ forceReloadStream() }, retryDelay)
                    } else {
                        android.util.Log.e("PlayerActivity", "All error recovery attempts failed")
                        android.widget.Toast.makeText(
                            this@PlayerActivity,
                            "Impossibile riprodurre il canale. Riprova più tardi.",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                        finish()
                    }
                    return
                }

                // Auto-recovery intelligente per VOD/Film/Episodi
                val code = error.errorCode
                val isDecoderError = code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    code == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    code == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                    code == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES

                if (isDecoderError &&
                    !vodSwFallbackTried &&
                    _videoConfig.value.decoderMode != VideoDecoderMode.SOFTWARE_FALLBACK
                ) {
                    vodSwFallbackTried = true
                    android.widget.Toast.makeText(
                        this@PlayerActivity,
                        "Errore decoder HW → passaggio automatico a decoder software",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    hotReloadPlayer(
                        overrideVideo = _videoConfig.value.copy(decoderMode = VideoDecoderMode.SOFTWARE_FALLBACK)
                    )
                    return
                }

                val isNetworkError = code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                    code == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
                    code == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                    code == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE

                if (isNetworkError && vodRetryCount < 3) {
                    vodRetryCount++
                    val retryDelay = 1_500L * (1 shl (vodRetryCount - 1)) // 1.5s, 3s, 6s
                    android.widget.Toast.makeText(
                        this@PlayerActivity,
                        "Connessione persa, ripristino ($vodRetryCount/3)...",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                    bufferingHandler.postDelayed({
                        if (::player.isInitialized && !isFinishing) {
                            val pos = player.currentPosition.coerceAtLeast(0L)
                            if (pos > 0L) player.seekTo(pos)
                            player.prepare()
                            player.play()
                        }
                    }, retryDelay)
                    return
                }

                android.widget.Toast.makeText(
                    this@PlayerActivity,
                    "Errore riproduzione: ${error.errorCodeName}",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        })
    }
    
    /**
     * Fetch stream URL from database when not passed via intent
     */
    private suspend fun fetchStreamUrlFromDatabase(): String? {
        return when (contentType) {
            ContentType.MOVIE -> {
                movieDao.getMovieById(contentId)?.streamUrl
            }
            ContentType.SERIES -> {
                // For series, find the most recent episode being watched
                val progress = watchProgressDao.getSeriesProgress(profileId, contentId)
                var episode: it.wavestream.app.data.database.entity.Episode? = null
                if (progress != null) {
                    episode = episodeDao.getEpisodeById(progress.contentId)
                    // Se l'ultimo episodio visto è completato, passa al successivo non ancora visto
                    // (coerente col detail view: "Riproduci SxEy" dopo aver finito un episodio)
                    if (episode != null && progress.isCompleted) {
                        findNextUnwatchedEpisode(episode)?.let { episode = it }
                    }
                    // Id orfano nei progressi: un re-sync rigenera le PK degli episodi
                    // (INSERT OR REPLACE) → il vecchio contentId può non esistere più.
                    // Rimappiamo via (stagione, numero episodio) salvati nel progresso.
                    if (episode == null && (progress.season ?: 0) > 0 && (progress.episode ?: 0) > 0) {
                        episode = episodeDao.getEpisode(contentId, progress.season!!, progress.episode!!)
                        if (episode != null && progress.isCompleted) {
                            findNextUnwatchedEpisode(episode)?.let { episode = it }
                        }
                    }
                }
                if (episode == null) {
                    // No progress (o progresso non rimappabile) — primo episodio disponibile
                    episode = episodeDao.getFirstEpisodeForSeries(contentId)
                }
                // Gli episodi vengono sincronizzati nel DB solo aprendo il dettaglio della
                // serie: se il play arriva direttamente dall'hero (senza passare dal
                // dettaglio) la tabella episodes può essere vuota e si finiva con
                // "URL streaming mancante" — sia col bottone "Riproduci" sia con
                // "Riprendi". Sincronizziamo ora dal provider e riproviamo.
                if (episode == null) {
                    android.util.Log.d("PlayerActivity", "Nessun episodio in DB per la serie $contentId — sync episodi dal provider…")
                    android.widget.Toast.makeText(this@PlayerActivity, "Caricamento episodi in corso…", android.widget.Toast.LENGTH_SHORT).show()
                    try {
                        playlistRepository.loadSeriesEpisodes(contentId)
                    } catch (e: Exception) {
                        android.util.Log.e("PlayerActivity", "Sync episodi fallita per serie $contentId: ${e.message}")
                    }
                    if (progress != null && (progress.season ?: 0) > 0 && (progress.episode ?: 0) > 0) {
                        // Riprendi: risale all'episodio del progresso via (stagione, episodio)
                        episode = episodeDao.getEpisode(contentId, progress.season!!, progress.episode!!)
                        if (episode != null && progress.isCompleted) {
                            findNextUnwatchedEpisode(episode)?.let { episode = it }
                        }
                    }
                    episode = episode ?: episodeDao.getFirstEpisodeForSeries(contentId)
                }
                if (episode != null) {
                    // Update local state for proper progress tracking
                    this.seriesId = contentId
                    this.contentId = episode.id
                    this.contentType = ContentType.EPISODE
                    this.season = episode.seasonNumber
                    this.episode = episode.episodeNumber
                    this.subtitle = "Stagione ${episode.seasonNumber} Episodio ${episode.episodeNumber}"
                    episode.streamUrl
                } else {
                    null
                }
            }
            ContentType.CHANNEL -> {
                channelDao.getChannelById(contentId)?.streamUrl
            }
            ContentType.EPISODE -> {
                // Episode playback with episode ID
                val episode = episodeDao.getEpisodeById(contentId)
                episode?.streamUrl
            }
        }
    }
    
    /**
     * Trova il prossimo episodio non ancora completato nella sequenza della serie
     * (prossimo nella stessa stagione, altrimenti stagioni successive), o null se finiti.
     */
    private suspend fun findNextUnwatchedEpisode(current: it.wavestream.app.data.database.entity.Episode): it.wavestream.app.data.database.entity.Episode? {
        var season = current.seasonNumber
        var episodeNumber = current.episodeNumber
        var attempts = 0
        while (attempts < 500) {
            attempts++
            val next = episodeDao.getEpisode(current.seriesId, season, episodeNumber + 1)
                ?: episodeDao.getEpisodesBySeasonList(current.seriesId, season + 1).minByOrNull { it.episodeNumber }
                ?: return null
            val progress = watchProgressDao.getProgress(profileId, ContentType.EPISODE, next.id)
            if (progress == null || !progress.isCompleted) return next
            season = next.seasonNumber
            episodeNumber = next.episodeNumber
        }
        return null
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun startPlayback() {
        try {
            creditsTunnelLogged = false
            hasReachedReady = false
            onPlaybackContentChanged()
            streamVariants = buildStreamVariants(streamUrl)
            streamVariantIndex = 0
            val mediaItem = MediaItem.fromUri(Uri.parse(currentVariantUrl()))
            if (isMpvActive) {
                mpvEngine?.loadMedia(currentVariantUrl())
                return
            }
            player.setMediaItem(mediaItem)
            player.prepare()
            player.play()
        } catch (e: Exception) {
            android.util.Log.e("PlayerActivity", "startPlayback failed: ${e.message}", e)
            android.widget.Toast.makeText(this, "Errore nell'avvio dello stream", android.widget.Toast.LENGTH_SHORT).show()
            finish()
        }
    }
    
    /**
     * Aggiorna lo stato live/DVR del canale (sul live o dietro al diretto)
     */
    private fun updateLiveState() {
        if (!::player.isInitialized) return
        _isLive.value = player.isCurrentMediaItemLive || player.duration == androidx.media3.common.C.TIME_UNSET
        val behindLiveMs = if (player.duration > 0) {
            player.duration - player.currentPosition
        } else {
            player.currentLiveOffset
        }
        _isAtLiveEdge.value = behindLiveMs < LIVE_EDGE_THRESHOLD_MS
        // Sui live il timeshift è possibile solo con una finestra DVR (HLS sliding
        // window / EVENT). I .ts progressivi non sono seekable: niente indietro.
        _isLiveSeekable.value = player.isCurrentMediaItemSeekable
    }

    /**
     * Torna al bordo del live (solo canali live) - stile Sky/DAZN
     */
    private fun returnToLive() {
        resetAutoPlayCounter()
        if (!::player.isInitialized) return
        android.util.Log.d("PlayerActivity", "Returning to live edge")
        player.seekToDefaultPosition()
        player.play()
        _isAtLiveEdge.value = true
        if (player.duration > 0) {
            _currentPosition.longValue = player.duration
        }
    }

    /**
     * Limite superiore del seek per i live: il bordo del diretto
     */
    private fun liveSeekMaxMs(): Long {
        return if (player.duration > 0) player.duration else player.currentPosition
    }

    // ===================== Mini Player Live =====================

    /**
     * Attiva/disattiva la modalità mini player (solo canali live):
     * video ridotto a sinistra + lista canali della categoria a destra
     */
    private fun toggleMiniPlayer() {
        if (contentType != ContentType.CHANNEL) return
        resetAutoPlayCounter()
        _isMiniPlayer.value = !_isMiniPlayer.value
        if (_isMiniPlayer.value) {
            _controlsVisible.value = false
            _currentChannelId.longValue = contentId
            loadMiniPlayerData()
        } else {
            _controlsVisible.value = true
        }
    }

    /**
     * Carica categorie e canali per il mini player
     */
    private fun loadMiniPlayerData() {
        lifecycleScope.launch {
            try {
                val cats = withContext(Dispatchers.IO) { channelDao.getCategoriesList() }
                if (cats.isEmpty()) return@launch
                _liveCategories.value = cats

                val current = withContext(Dispatchers.IO) { channelDao.getChannelById(contentId) }
                val currentCategory = current?.category
                val idx = cats.indexOf(currentCategory).takeIf { it >= 0 } ?: 0
                _liveCategoryIndex.intValue = idx
                loadChannelsForCategory(idx)
            } catch (e: Exception) {
                android.util.Log.e("PlayerActivity", "Mini player data load failed: ${e.message}", e)
            }
        }
    }

    /**
     * Cambia categoria nel mini player (chiamato dalle frecce ‹ ›)
     */
    private fun loadChannelsForCategory(index: Int) {
        val cats = _liveCategories.value
        if (cats.isEmpty()) return
        val clamped = index.coerceIn(0, cats.size - 1)
        _liveCategoryIndex.intValue = clamped
        lifecycleScope.launch {
            try {
                val channels = withContext(Dispatchers.IO) {
                    channelDao.getChannelsByCategoryList(cats[clamped])
                }
                _liveChannels.value = channels.map {
                    MiniChannelInfo(it.id, it.name, it.logoUrl)
                }
            } catch (e: Exception) {
                android.util.Log.e("PlayerActivity", "Mini channel list load failed: ${e.message}", e)
            }
        }
    }

    /**
     * Switch canale dal mini player: cambia stream senza uscire dal player
     */
    private fun onMiniChannelSelected(channelId: Long) {
        if (channelId == contentId) return
        lifecycleScope.launch {
            try {
                val channel = withContext(Dispatchers.IO) { channelDao.getChannelById(channelId) }
                    ?: return@launch

                contentId = channel.id
                streamUrl = channel.streamUrl
                title = channel.name
                subtitle = channel.category
                _liveCategory.value = channel.category
                _currentChannelId.longValue = channel.id
                _isAtLiveEdge.value = true
                bufferingRetryCount = 0
                resetAutoPlayCounter()

                android.util.Log.d("PlayerActivity", "Mini player switching to channel: ${channel.name}")
                refreshPlayerTitle()
                player.setMediaItem(MediaItem.fromUri(Uri.parse(channel.streamUrl)))
                player.prepare()
                player.play()
            } catch (e: Exception) {
                android.util.Log.e("PlayerActivity", "Mini channel switch failed: ${e.message}", e)
                android.widget.Toast.makeText(
                    this@PlayerActivity,
                    "Errore nel cambio canale",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    /**
     * Simple seek by milliseconds (for media keys)
     */
    /**
     * Seek rapido con la barra dei controlli nascosta: D-pad sinistra/destra.
     * Applica subito lo spostamento e mostra per ~1s l'indicatore "+N s / -N s",
     * senza riaprire la barra (modalità di visione pulita).
     */
    private fun hiddenBarSeek(seconds: Int, displaySeconds: Int = seconds) {
        if (!::player.isInitialized) return
        if (contentType == ContentType.CHANNEL) {
            updateLiveState()
            if (!player.isCurrentMediaItemSeekable) {
                android.widget.Toast.makeText(
                    this,
                    "Questo canale non supporta il timeshift",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                return
            }
        }
        seekBy(seconds * 1000L, fromLiveControls = true)

        // Feedback visivo transitorio (l'overlay appare solo a barra chiusa).
        // NON si tocca la visibilità dei controlli: il seek a barra nascosta
        // deve restare pulito.
        _hiddenSeekSeconds.intValue = displaySeconds
        hiddenSeekHandler.removeCallbacks(hiddenSeekClearRunnable)
        hiddenSeekHandler.postDelayed(hiddenSeekClearRunnable, 1_000L)
    }

    /**
     * Avvia il seek rapido con la barra nascosta e lo ripete finché il tasto
     * resta premuto. La prima iterazione è immediata; le successive seguono
     * [HIDDEN_SEEK_REPEAT_INITIAL_DELAY_MS] e poi [HIDDEN_SEEK_REPEAT_INTERVAL_MS].
     */
    private fun startHiddenSeekRepeat(stepSeconds: Int) {
        stopHiddenSeekRepeat()
        hiddenSeekRepeatSeconds = stepSeconds
        hiddenSeekAccumulatedSeconds = stepSeconds
        hiddenBarSeek(stepSeconds, hiddenSeekAccumulatedSeconds)

        val runnable = object : Runnable {
            override fun run() {
                if (_controlsVisible.value || _isMiniPlayer.value) {
                    stopHiddenSeekRepeat()
                    return
                }
                hiddenSeekAccumulatedSeconds += hiddenSeekRepeatSeconds
                hiddenBarSeek(hiddenSeekRepeatSeconds, hiddenSeekAccumulatedSeconds)
                hiddenSeekRepeatHandler.postDelayed(this, HIDDEN_SEEK_REPEAT_INTERVAL_MS)
            }
        }
        hiddenSeekRepeatRunnable = runnable
        hiddenSeekRepeatHandler.postDelayed(runnable, HIDDEN_SEEK_REPEAT_INITIAL_DELAY_MS)
    }

    /** Ferma la ripetizione del seek a barra nascosta (rilascio del tasto o cambio modalità). */
    private fun stopHiddenSeekRepeat() {
        hiddenSeekRepeatRunnable?.let { hiddenSeekRepeatHandler.removeCallbacks(it) }
        hiddenSeekRepeatRunnable = null
        hiddenSeekAccumulatedSeconds = 0
    }

    private fun seekBy(ms: Long, fromLiveControls: Boolean = false) {
        resetAutoPlayCounter()
        if (isMpvActive) {
            mpvEngine?.seekBy(ms)
            return
        }
        if (contentType == ContentType.CHANNEL) {
            updateLiveState()
            // Indietro/avanti esplicito sui live: se lo stream non è seekable il
            // telecomando non deve restare bloccato su un comando che non fa nulla.
            if (fromLiveControls && !player.isCurrentMediaItemSeekable) {
                android.widget.Toast.makeText(
                    this,
                    "Questo canale non supporta il timeshift",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                return
            }
            val target = player.currentPosition + ms
            if (target >= liveSeekMaxMs() - 2_000) {
                // Oltre il bordo del live: torna al diretto
                returnToLive()
            } else {
                player.seekTo(target.coerceAtLeast(0))
                // Feedback immediato: siamo dietro al diretto (il tick da 1s riconferma)
                _isAtLiveEdge.value = false
            }
            return
        }
        val newPosition = (player.currentPosition + ms).coerceIn(0, player.duration.coerceAtLeast(0))
        player.seekTo(newPosition)
    }
    
    /**
     * Update the cumulative seek offset manually
     */
    private fun updateSeekOffset(seconds: Int) {
        resetAutoPlayCounter()
        
        // Show indicator if not visible
        if (!_seekIndicatorVisible.value) {
            _seekIndicatorVisible.value = true
        }
        
        _cumulativeSeekSeconds.intValue += seconds
        
        // Ensure we don't seek beyond bounds (optional visual clamp)
        val currentMs = player.currentPosition
        val durationMs = player.duration
        val targetMs = currentMs + (_cumulativeSeekSeconds.intValue * 1000L)
        
        if (targetMs < 0) {
            _cumulativeSeekSeconds.intValue = ((-currentMs) / 1000).toInt()
        } else if (durationMs > 0 && targetMs > durationMs) {
             _cumulativeSeekSeconds.intValue = ((durationMs - currentMs) / 1000).toInt()
        }
    }
    
    /**
     * Apply the accumulated seek offset to the player
     */
    private fun confirmSeek() {
        resetAutoPlayCounter()
        if (_cumulativeSeekSeconds.intValue != 0) {
            val offsetMs = _cumulativeSeekSeconds.intValue * 1000L
            val currentPos = if (isMpvActive) mpvEngine?.currentPositionMs ?: 0L else player.currentPosition // Use fresh position
            
            // Calculate new position
            val duration = if (isMpvActive) mpvEngine?.durationMs ?: 0L else player.duration
            val newPosition = if (duration > 0) {
                (currentPos + offsetMs).coerceIn(0, duration)
            } else {
                // If duration is unknown/live, just add offset but ensure not negative
                (currentPos + offsetMs).coerceAtLeast(0)
            }
            
            // Live: non si può andare oltre il diretto (stile Sky/DAZN)
            if (contentType == ContentType.CHANNEL && newPosition >= liveSeekMaxMs() - 2_000) {
                returnToLive()
                cancelSeek()
                return
            }

            if (isMpvActive) {
                mpvEngine?.seekTo(newPosition)
                cancelSeek()
                return
            }
            
            android.util.Log.d("PlayerActivity", "Confirming seek: current=$currentPos, offset=$offsetMs, new=$newPosition")
            
            // Optimistic UI update for instant feedback
            _currentPosition.longValue = newPosition
            
            player.seekTo(newPosition)
        }
        
        // Reset state
        cancelSeek()
    }
    
    private fun cancelSeek() {
        _cumulativeSeekSeconds.intValue = 0
        _seekIndicatorVisible.value = false
        // Ensure seek mode is reset in UI via other means if needed, 
        // but simple state reset + optimistic update should be enough
    }
    
    /**
     * Stop accumulating and apply the total seek
     */

    
    private fun startProgressUpdates() {
        progressHandler.post(object : Runnable {
            override fun run() {
                if (contentType == ContentType.CHANNEL) {
                    updateLiveState()
                }
                if (_videoConfig.value.statsForNerdsEnabled && ::waveEngine.isInitialized) {
                    _playerStats.value = waveEngine.collectStatsSnapshot(
                        displayHz = frameRateManager.getCurrentRefreshRate(this@PlayerActivity),
                        bufferProfile = _videoConfig.value.bufferProfile
                    )
                }
                if (player.duration > 0) {
                    _currentPosition.longValue = player.currentPosition
                    _duration.longValue = player.duration
                    
                    // Auto-save progress every 30 seconds for data safety
                    // This ensures minimal progress loss on unexpected TV shutdown
                    autoSaveCounter++
                    if (autoSaveCounter >= 30) {
                        autoSaveCounter = 0
                        saveProgress()
                    }
                    
                    // Show next episode overlay: ultimi 10s del file, oppure appena
                    // vengono rilevati i titoli di coda (marker esatto o analisi immagini).
                    // Il trigger anticipato è attivo solo con autoplay attivo: altrimenti
                    // l'overlay coprirebbe lo schermo per l'intera durata dei credits.
                    // Fase 4: il monitor audio aggiorna la posizione e resta attivo nella
                    // parte iniziale dell'episodio per riconoscere la sigla.
                    creditsAudioMonitor.enabled = _creditsAudioEnabled.value
                    creditsAudioMonitor.playerPositionMs = player.currentPosition
                    creditsAudioMonitor.introActive =
                        contentType == ContentType.EPISODE && player.currentPosition < INTRO_SCAN_MS

                    // Riconoscimento della sigla via fingerprint: appena la testa della
                    // sigla combacia, ricostruiamo inizio/fine e mostriamo "Salta sigla".
                    if (introStartMs == null && creditsAudioMonitor.introMatch && player.duration > 0) {
                        val refDur = creditsAudioMonitor.referenceDurationMs()
                        if (refDur > 0) {
                            val start = (player.currentPosition - creditsAudioMonitor.prefixDurationMs()).coerceAtLeast(0)
                            introStartMs = start
                            introEndMs = (start + refDur).coerceAtMost(player.duration)
                            android.util.Log.i(
                                "CreditsDiag",
                                "introDetectedByFingerprint start=$introStartMs end=$introEndMs"
                            )
                        }
                    }

                    // Sigla: se non c'è fingerprint né marker, stima dalla serie.
                    if (introStartMs == null && introEndMs == null && !introFingerprintActive &&
                        seriesIntroReference != null && player.duration > 0
                    ) {
                        mediaSegmentRepository.estimateIntro(seriesIntroReference!!, player.duration)?.let {
                            introStartMs = it.first
                            introEndMs = it.second
                            android.util.Log.i("CreditsDiag", "introEstimated start=${it.first} end=${it.second}")
                        }
                    }

                    // Sigla: mostra "Salta sigla" se esiste un segmento INTRO completo.
                    val iStart = introStartMs
                    val iEnd = introEndMs
                    if (iStart != null && iEnd != null && iEnd > iStart) {
                        val p = player.currentPosition
                        _showSkipIntro.value =
                            p >= iStart && p < iEnd - 1_500 && skipIntroDismissedForEnd != iEnd
                    } else if (_showSkipIntro.value) {
                        _showSkipIntro.value = false
                    }

                    // Titoli di coda: mostra "Salta titoli di coda" mentre si è dentro
                    // la finestra nota (IntroDB/marker). Indipendente dall'autoplay.
                    //
                    // Prima dell'uso il marker viene validato contro la durata reale: i marker
                    // comunitari (IntroDB) sono misurati su una release che può non essere la
                    // nostra, quindi l'inizio può cadere oltre la fine del file. In quel caso va
                    // ri-ancorato alla coda, altrimenti il pulsante non compare mai.
                    val rawMarkerStart = creditsMarkerStartMs
                    if (player.duration > 0 && rawMarkerStart != null) {
                        when (val fit = CreditsSegmentEstimator.fitToDuration(
                            rawMarkerStart, creditsMarkerEndMs, player.duration
                        )) {
                            is CreditsSegmentEstimator.MarkerFit.Reanchored -> {
                                android.util.Log.i(
                                    "CreditsDiag",
                                    "creditsMarkerReanchored start=$rawMarkerStart -> ${fit.startMs} " +
                                        "end=${fit.endMs} duration=${player.duration}"
                                )
                                creditsMarkerStartMs = fit.startMs
                                creditsMarkerEndMs = fit.endMs
                            }
                            CreditsSegmentEstimator.MarkerFit.Unusable -> {
                                android.util.Log.i(
                                    "CreditsDiag",
                                    "creditsMarkerUnusable start=$rawMarkerStart end=$creditsMarkerEndMs " +
                                        "duration=${player.duration}: scartato"
                                )
                                creditsMarkerStartMs = null
                                creditsMarkerEndMs = null
                            }
                            is CreditsSegmentEstimator.MarkerFit.InRange -> Unit
                        }
                    }
                    // Fase 2: arma il monitor audio solo nella finestra finale del VOD.
                    val inCreditsWindow = contentType != ContentType.CHANNEL &&
                        (player.duration - player.currentPosition) <= CreditsDetector.WINDOW_MS
                    creditsAudioMonitor.windowActive = inCreditsWindow
                    _audioCandidate.value = creditsAudioMonitor.candidate

                    if (!creditsDismissed && !nextEpisodeTriggered && contentType == ContentType.EPISODE) {
                        // Stima della coda a partire da un marker (IntroDB/utente) di un altro
                        // episodio della stessa serie. Richiede la durata, nota solo qui.
                        if (creditsMarkerStartMs == null && seriesCreditsReference != null && player.duration > 0) {
                            mediaSegmentRepository.estimateCreditsStart(seriesCreditsReference!!, player.duration)?.let {
                                creditsMarkerStartMs = it
                                android.util.Log.i(
                                    "CreditsDiag",
                                    "creditsEstimatedFromSeries start=$it duration=${player.duration}"
                                )
                            }
                        }
                        // Livello 0: marker esatto (IntroDB EXTERNAL_DB, utente, o stima per serie).
                        val markerStart = creditsMarkerStartMs
                        if (markerStart != null && !creditsDetected &&
                            player.currentPosition >= markerStart
                        ) {
                            android.util.Log.i(
                                "CreditsDiag",
                                "markerTrigger pos=${player.currentPosition} marker=$markerStart"
                            )
                            onCreditsDetected()
                        }
                        val remainingMs = player.duration - player.currentPosition
                        // La card "PROSSIMO EPISODIO" compare quando iniziano i titoli di coda,
                        // ma solo se quel momento e` affidabile:
                        //   - marker raggiunto (IntroDB validato/ri-ancorato, utente, stima serie), oppure
                        //   - finestra finale dell'episodio (fallback, quando il marker non c'e`).
                        // Il solo rilevamento euristico del watchdog NON arma la card in anticipo:
                        // era la causa della card che usciva prima dei titoli di coda veri.
                        val markerReached = markerStart != null && player.currentPosition >= markerStart
                        val inFinalTail = remainingMs in 1..CREDITS_AUTOPLAY_TAIL_MS
                        val creditsTrigger = creditsDetected &&
                            _creditsDetectionEnabled.value &&
                            _autoPlayNextEnabled.value &&
                            (markerReached || inFinalTail)
                        if (creditsTrigger && !creditsTriggerLogged) {
                            creditsTriggerLogged = true
                            android.util.Log.i(
                                "CreditsDiag",
                                "creditsTrigger armed pos=${player.currentPosition} remaining=$remainingMs " +
                                    "markerStart=$creditsMarkerStartMs markerReached=$markerReached tail=$inFinalTail"
                            )
                        }
                        if (remainingMs in 1..10_000 || creditsTrigger) {
                            triggerNextEpisode(fromCredits = creditsTrigger)
                        }
                    }
                }
                progressHandler.postDelayed(this, 1000)
            }
        })
    }
    
    /**
     * Chiamato dal watchdog dei frame quando i titoli di coda vengono rilevati a video.
     */
    private fun onCreditsDetected() {
        if (creditsDetected) return
        creditsDetected = true
        android.util.Log.d("PlayerActivity", "Titoli di coda rilevati: overlay prossimo episodio anticipato")
        persistDetectedCredits()
    }

    /**
     * Quando i titoli di coda sono riconosciuti dal watchdog (nessun marker/IntroDB/stima)
     * salva la posizione come marker DETECTOR: le puntate successive della stessa serie
     * potranno stimarne l'inizio dalla coda, senza ripartire da zero.
     */
    private fun persistDetectedCredits() {
        if (!::player.isInitialized) return
        if (creditsMarkerStartMs != null) return
        val position = player.currentPosition
        val duration = player.duration
        if (duration <= 0L || position <= 0L) return
        val ct = contentType
        val cid = contentId
        val sid = seriesId
        val s = season
        val e = episode
        lifecycleScope.launch {
            try {
                val (tmdbId, imdbId) = resolveContentIdentity()
                mediaSegmentRepository.setDetectedMarker(
                    contentType = ct,
                    contentId = cid,
                    type = SegmentType.CREDITS,
                    startMs = position,
                    endMs = null,
                    durationMs = duration,
                    seriesId = sid,
                    season = s,
                    episode = e,
                    tmdbId = tmdbId,
                    imdbId = imdbId
                )
                creditsMarkerStartMs = position
                creditsMarkerLoaded = true
            } catch (ex: Exception) {
                android.util.Log.w("CreditsDiag", "persistDetectedCredits failed: ${ex.message}")
            }
        }
    }

    /**
     * Token indietro rilevato: annulla overlay/countdown e ri-arma la detection.
     */
    private fun onBackwardSeek() {
        android.util.Log.i(
            "CreditsDiag",
            "backwardSeek reset pos=${if (::player.isInitialized) player.currentPosition else 0} " +
                "creditsDetected=$creditsDetected nextTriggered=$nextEpisodeTriggered overlay=${_nextEpisode.value != null}"
        )
        // Tornando indietro il meccanismo si ri-arma: l'eventuale "ignora" decade.
        creditsDismissed = false
        nextEpisodeUnavailable = false
        creditsTriggerLogged = false
        creditsAudioMonitor.reset()
        _audioCandidate.value = false
        hideNextEpisodeOverlay() // resetta nextEpisodeTriggered e creditsDetected
    }

    /**
     * L'utente ha ignorato l'overlay "Prossimo episodio": lo chiude e non lo ripropone
     * per questo contenuto (così il timer scaduto non fa partire l'episodio successivo).
     */
    private fun cancelNextEpisodeOverlay() {
        android.util.Log.i("CreditsDiag", "nextEpisodeOverlay dismissed by user")
        creditsDismissed = true
        hideNextEpisodeOverlay()
    }

    /**
     * Cambio di contenuto nello stesso PlayerActivity (start, prossimo/precedente episodio):
     * azzera lo stato del trigger e ricarica il marker del NUOVO contenuto.
     * Senza questo, il marker dell'episodio precedente resterebbe attivo (bug).
     */
    private fun onPlaybackContentChanged() {
        creditsDetected = false
        creditsDismissed = false
        nextEpisodeTriggered = false
        nextEpisodeUnavailable = false
        nextEpisodeLookupInFlight = false
        creditsTriggerLogged = false
        creditsMarkerStartMs = null
        creditsMarkerEndMs = null
        creditsMarkerLoaded = false
        seriesCreditsReference = null
        introStartMs = null
        introEndMs = null
        // Nuovo episodio/contenuto: l'auto-skip della sigla torna armato.
        skipIntroAutoDoneForEnd = null
        skipIntroDismissedForEnd = null
        seriesIntroReference = null
        introFingerprintActive = false
        creditsAudioMonitor.setIntroReference(null)
        _showSkipIntro.value = false
        creditsAudioMonitor.reset()
        creditsAudioMonitor.windowActive = false
        _audioCandidate.value = false
        hideNextEpisodeOverlay()
        _creditsSeekGeneration.intValue++
        loadCreditsMarker()
        // Ricarica i metadati dell'overlay "in pausa": cambia il contenuto (es. prossimo
        // episodio) e le info devono aggiornarsi (stagione/episodio/trama correnti).
        if (contentType != ContentType.CHANNEL) {
            lifecycleScope.launch { _pauseInfo.value = loadPauseInfo() }
        }
    }

    /**
     * Carica i metadati mostrati nell'overlay "in pausa" (stile Netflix).
     * Legge dal DB già arricchito da TMDB: nessuna chiamata di rete.
     */
    private suspend fun loadPauseInfo(): PlayerPauseInfo? = withContext(Dispatchers.IO) {
        try {
            when (contentType) {
                ContentType.MOVIE -> {
                    val m = movieDao.getMovieById(contentId) ?: return@withContext null
                    PlayerPauseInfo(
                        logoUrl = m.titleLogoUrl,
                        title = m.title,
                        year = m.year,
                        durationMinutes = m.tmdbRuntime
                            ?: m.duration?.takeIf { it > 0 }?.let { (it / 60).toInt() },
                        genres = m.genre,
                        isSeries = false,
                        plot = m.plot?.takeIf { it.isNotBlank() }
                    )
                }
                ContentType.EPISODE, ContentType.SERIES -> {
                    val ep = resolvePauseEpisode()
                    val sid = ep?.seriesId ?: seriesId ?: contentId
                    val s = seriesDao.getSeriesById(sid) ?: return@withContext null
                    val epTitle = ep?.let { item ->
                        it.wavestream.app.util.TitleCleaner.resolveEpisodeDisplayTitle(
                            providerName = item.name,
                            tmdbName = item.tmdbName,
                            episodeNumber = item.episodeNumber,
                            seriesName = s.name
                        )
                    }
                    PlayerPauseInfo(
                        logoUrl = s.titleLogoUrl,
                        title = s.title,
                        year = s.year,
                        durationMinutes = ep?.duration?.takeIf { it > 0 }?.let { (it / 60).toInt() },
                        genres = s.genre,
                        isSeries = true,
                        seasonNumber = ep?.seasonNumber ?: season,
                        episodeNumber = ep?.episodeNumber ?: episode,
                        episodeTitle = epTitle,
                        plot = ep?.tmdbOverview?.takeIf { it.isNotBlank() }
                            ?: ep?.plot?.takeIf { it.isNotBlank() }
                            ?: s.plot
                    )
                }
                else -> null
            }
        } catch (e: Exception) {
            android.util.Log.w("PlayerActivity", "loadPauseInfo failed: ${e.message}")
            null
        }
    }

    /**
     * Risolve l'episodio attualmente in riproduzione per l'overlay "in pausa":
     * - EPISODE → episodio per id (con fallback su stagione/episodio);
     * - SERIES → episodio da stagione/episodio dell'intent, dal progresso di
     *   visione o, in ultima istanza, il primo episodio della serie.
     */
    private suspend fun resolvePauseEpisode(): it.wavestream.app.data.database.entity.Episode? {
        if (contentType == ContentType.EPISODE) {
            episodeDao.getEpisodeById(contentId)?.let { return it }
        }
        val sid = seriesId ?: contentId
        val s = season
        val e = episode
        if (s != null && e != null) {
            episodeDao.getEpisode(sid, s, e)?.let { return it }
        }
        // Fallback: episodio salvato nel progresso di visione.
        runCatching {
            watchProgressDao.getProgress(profileId, contentType, contentId)
        }.getOrNull()?.let { p ->
            p.contentId.takeIf { it > 0 }?.let { pid ->
                episodeDao.getEpisodeById(pid)?.let { return it }
            }
            val ps = p.season
            val pe = p.episode
            if (ps != null && pe != null && ps > 0 && pe > 0) {
                episodeDao.getEpisode(sid, ps, pe)?.let { return it }
            }
        }
        return null
    }

    /**
     * Titolo mostrato in alto nel player.
     *
     * Per le serie è **sempre** "Nome serie • Titolo episodio", dove il titolo
     * dell'episodio usa il fallback "Episodio X" (X = numero episodio in corso).
     * Per film e canali resta il titolo del contenuto.
     *
     * Unico punto di verità: qualunque sia la provenienza (hero, dettaglio,
     * "guarda ora", "Prossimo"/"Precedente") il titolo passa da qui.
     */
    private suspend fun computePlayerTitle(): String = withContext(Dispatchers.IO) {
        if (contentType != ContentType.EPISODE && contentType != ContentType.SERIES) {
            return@withContext title
        }

        val ep = resolvePauseEpisode()
        val sid = ep?.seriesId ?: seriesId ?: contentId
        val seriesName = runCatching {
            seriesDao.getSeriesById(sid)?.name?.takeIf { it.isNotBlank() }
        }.getOrNull()

        val epNumber = ep?.episodeNumber ?: episode
        val epTitle = ep?.let {
            TitleCleaner.resolveEpisodeDisplayTitle(
                providerName = it.name,
                tmdbName = it.tmdbName,
                episodeNumber = it.episodeNumber,
                seriesName = seriesName
            )
        } ?: epNumber?.let { "Episodio $it" }

        when {
            epTitle == null -> seriesName ?: title
            seriesName == null -> epTitle
            else -> "$seriesName • $epTitle"
        }
    }

    /** Ricalcola e applica il titolo del player ("Nome serie • Titolo episodio"). */
    private fun refreshPlayerTitle() {
        lifecycleScope.launch { _playerTitle.value = computePlayerTitle() }
    }

    /**
     * Risolve `tmdbId`/`imdbId` del contenuto corrente tramite gli enrichment già presenti
     * nel DB, così i marker sopravvivono ai cambi di playlist (gli id locali cambiano).
     */
    private suspend fun resolveContentIdentity(): Pair<Int?, String?> = withContext(Dispatchers.IO) {
        try {
            when (contentType) {
                ContentType.MOVIE -> {
                    val m = movieDao.getMovieById(contentId)
                    (m?.tmdbId) to (m?.tmdbImdbId)
                }
                ContentType.EPISODE, ContentType.SERIES -> {
                    val sid = seriesId ?: contentId
                    val s = seriesDao.getSeriesById(sid)
                    (s?.tmdbId) to (s?.tmdbImdbId)
                }
                else -> null to null
            }
        } catch (e: Exception) {
            android.util.Log.w("CreditsDiag", "resolveContentIdentity failed: ${e.message}")
            null to null
        }
    }

    /**
     * Livello 0: carica il marker esatto dei titoli di coda (se esiste) per il contenuto corrente.
     */
    private fun loadCreditsMarker() {
        lifecycleScope.launch {
            try {
                val (tmdbId, imdbId) = resolveContentIdentity()
                val duration = if (::player.isInitialized) player.duration else 0L
                val seg = mediaSegmentRepository.getExact(
                    contentType = contentType,
                    contentId = contentId,
                    seriesId = seriesId,
                    season = season,
                    episode = episode,
                    tmdbId = tmdbId,
                    imdbId = imdbId,
                    type = SegmentType.CREDITS,
                    allowRemote = _introDbEnabled.value,
                    durationMs = duration
                )
                if (seg != null) {
                    creditsMarkerStartMs = seg.startMs
                    creditsMarkerEndMs = seg.endMs
                }
                creditsMarkerLoaded = true
                // Fallback: riferimento della stessa serie per stimare la coda nei prossimi
                // episodi (la stima vera e propria richiede la durata, che spesso non è
                // ancora nota qui: viene calcolata nel progress handler).
                if (seg == null && contentType == ContentType.EPISODE && seriesId != null) {
                    seriesCreditsReference = mediaSegmentRepository.getSeriesCreditsReference(seriesId!!)
                    seriesCreditsReference?.let {
                        android.util.Log.i(
                            "CreditsDiag",
                            "creditsSeriesRef id=${it.id} startMs=${it.startMs} endMs=${it.endMs} " +
                                "durationMs=${it.durationMs} source=${it.source}"
                        )
                    }
                }

                val intro = mediaSegmentRepository.getExact(
                    contentType = contentType,
                    contentId = contentId,
                    seriesId = seriesId,
                    season = season,
                    episode = episode,
                    tmdbId = tmdbId,
                    imdbId = imdbId,
                    type = SegmentType.INTRO,
                    allowRemote = _introDbEnabled.value,
                    durationMs = duration
                )
                introStartMs = intro?.startMs
                introEndMs = intro?.endMs
                // Fase 4: se esiste un fingerprint della sigla per la serie, ha la precedenza
                // sull'eventuale stima per posizione relativa.
                val fpSegment = if (seriesId != null && contentType == ContentType.EPISODE) {
                    mediaSegmentRepository.getSeriesIntroFingerprint(seriesId!!)
                } else null
                val fp = AudioFingerprintCodec.decode(fpSegment?.fingerprint)
                creditsAudioMonitor.setIntroReference(fp)
                introFingerprintActive = fp != null

                seriesIntroReference = if (intro == null && !introFingerprintActive && seriesId != null && contentType == ContentType.EPISODE) {
                    mediaSegmentRepository.getSeriesIntroReference(seriesId!!)
                } else null
                if (intro != null) {
                    android.util.Log.i(
                        "CreditsDiag",
                        "markerFound type=INTRO startMs=${intro.startMs} endMs=${intro.endMs} source=${intro.source}"
                    )
                } else if (seriesIntroReference != null) {
                    android.util.Log.i(
                        "CreditsDiag",
                        "markerFound type=INTRO_SERIES_REF startMs=${seriesIntroReference?.startMs} endMs=${seriesIntroReference?.endMs}"
                    )
                }
                if (seg != null) {
                    android.util.Log.i(
                        "CreditsDiag",
                        "markerFound type=CREDITS startMs=${seg.startMs} endMs=${seg.endMs} " +
                            "source=${seg.source} confidence=${seg.confidence} durationMs=${seg.durationMs}"
                    )
                } else {
                    android.util.Log.i(
                        "CreditsDiag",
                        "markerMissing type=CREDITS contentId=$contentId contentType=$contentType " +
                            "seriesId=$seriesId s=$season e=$episode tmdbId=$tmdbId imdbId=$imdbId"
                    )
                }
            } catch (e: Exception) {
                android.util.Log.w("CreditsDiag", "loadCreditsMarker failed: ${e.message}")
            }
        }
    }

    /**
     * Marker sigla con toggle: primo tocco = inizio, secondo tocco = fine.
     */
    private fun markIntroNow() {
        if (!::player.isInitialized) return
        val position = player.currentPosition
        val duration = player.duration
        if (duration <= 0L || position <= 0L) {
            android.widget.Toast.makeText(this, "Impossibile registrare il marker qui", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            try {
                val (tmdbId, imdbId) = resolveContentIdentity()
                val existing = mediaSegmentRepository.getExact(
                    contentType = contentType,
                    contentId = contentId,
                    seriesId = seriesId,
                    season = season,
                    episode = episode,
                    tmdbId = tmdbId,
                    imdbId = imdbId,
                    type = SegmentType.INTRO
                )
                if (existing == null || existing.endMs != null) {
                    mediaSegmentRepository.setUserMarker(
                        contentType = contentType,
                        contentId = contentId,
                        type = SegmentType.INTRO,
                        startMs = position,
                        endMs = null,
                        durationMs = duration,
                        seriesId = seriesId,
                        season = season,
                        episode = episode,
                        tmdbId = tmdbId,
                        imdbId = imdbId
                    )
                    introStartMs = position
                    introEndMs = null
                    android.widget.Toast.makeText(this@PlayerActivity, "Inizio sigla salvato", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    mediaSegmentRepository.setUserMarker(
                        contentType = contentType,
                        contentId = contentId,
                        type = SegmentType.INTRO,
                        startMs = existing.startMs,
                        endMs = position,
                        durationMs = duration,
                        seriesId = seriesId,
                        season = season,
                        episode = episode,
                        tmdbId = tmdbId,
                        imdbId = imdbId
                    )
                    introStartMs = existing.startMs
                    introEndMs = position
                    // Fase 4: cattura il fingerprint audio della sigla per riconoscerla
                    // negli episodi successivi della stessa serie.
                    if (seriesId != null) {
                        val fp = creditsAudioMonitor.buildFingerprint(existing.startMs, position)
                        if (fp != null) {
                            mediaSegmentRepository.saveIntroFingerprint(
                                contentType = contentType,
                                contentId = contentId,
                                seriesId = seriesId,
                                season = season,
                                episode = episode,
                                tmdbId = tmdbId,
                                imdbId = imdbId,
                                startMs = existing.startMs,
                                endMs = position,
                                durationMs = duration,
                                fingerprint = AudioFingerprintCodec.encode(fp)
                            )
                            creditsAudioMonitor.setIntroReference(fp)
                            introFingerprintActive = true
                            android.util.Log.i(
                                "CreditsDiag",
                                "introFingerprintSaved frames=${fp.frames} bands=${fp.bands} durMs=${fp.durationMs}"
                            )
                        } else {
                            android.util.Log.i("CreditsDiag", "introFingerprintUnavailable (history insufficient)")
                        }
                    }
                    android.widget.Toast.makeText(this@PlayerActivity, "Fine sigla salvata", android.widget.Toast.LENGTH_SHORT).show()
                }
                android.util.Log.i(
                    "CreditsDiag",
                    "markerSaved type=INTRO start=$introStartMs end=$introEndMs contentId=$contentId"
                )
            } catch (e: Exception) {
                android.util.Log.e("CreditsDiag", "markIntroNow failed: ${e.message}", e)
            }
        }
    }

    private fun skipIntro() {
        val end = introEndMs ?: return
        // Il marker in riproduzione è già stato auto-saltato: non riparte da solo.
        skipIntroAutoDoneForEnd = end
        resetAutoPlayCounter()
        if (::player.isInitialized) {
            android.util.Log.i("CreditsDiag", "skipIntro to=$end")
            player.seekTo(end)
        }
        _showSkipIntro.value = false
    }

    /**
     * La "x" accanto a "Salta sigla": chiude il pulsante senza saltare la sigla e non lo
     * fa ricomparire finché si resta dentro questo marker (se invece cerchi indietro, il
     * pulsante torna disponibile manualmente).
     */
    private fun dismissSkipIntro() {
        android.util.Log.i("CreditsDiag", "skipIntro dismissed end=$introEndMs")
        skipIntroDismissedForEnd = introEndMs
        _showSkipIntro.value = false
    }

    /**
     * Salva un segmento marcato manualmente dall'utente alla posizione corrente.
     */
    private fun markSegmentNow(type: SegmentType) {
        if (!::player.isInitialized) return
        val position = player.currentPosition
        val duration = player.duration
        if (duration <= 0L || position <= 0L) {
            android.widget.Toast.makeText(
                this,
                "Impossibile registrare il marker qui",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return
        }
        lifecycleScope.launch {
            try {
                val (tmdbId, imdbId) = resolveContentIdentity()
                mediaSegmentRepository.setUserMarker(
                    contentType = contentType,
                    contentId = contentId,
                    type = type,
                    startMs = position,
                    durationMs = duration,
                    seriesId = seriesId,
                    season = season,
                    episode = episode,
                    tmdbId = tmdbId,
                    imdbId = imdbId
                )
                if (type == SegmentType.CREDITS) {
                    creditsMarkerStartMs = position
                    creditsMarkerLoaded = true
                }
                android.util.Log.i(
                    "CreditsDiag",
                    "markerSaved type=$type pos=$position duration=$duration " +
                        "contentId=$contentId contentType=$contentType seriesId=$seriesId s=$season e=$episode"
                )
                val label = when (type) {
                    SegmentType.CREDITS -> "Inizio titoli di coda"
                    SegmentType.INTRO -> "Inizio sigla"
                    SegmentType.RECAP -> "Inizio recap"
                    SegmentType.PREVIEW -> "Inizio anteprima"
                }
                android.widget.Toast.makeText(
                    this@PlayerActivity,
                    "$label salvato",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            } catch (e: Exception) {
                android.util.Log.e("CreditsDiag", "markSegmentNow failed: ${e.message}", e)
                android.widget.Toast.makeText(
                    this@PlayerActivity,
                    "Errore nel salvataggio del marker",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun triggerNextEpisode(fromCredits: Boolean = false) {
        if (nextEpisodeTriggered || creditsDismissed || nextEpisodeUnavailable || nextEpisodeLookupInFlight) return
        nextEpisodeLookupInFlight = true
        lifecycleScope.launch {
            try {
                val next = playNextManager.getNext(
                    contentType = contentType,
                    contentId = contentId,
                    seriesId = seriesId,
                    season = season,
                    episode = episode,
                    groupId = groupId
                )
                if (next != null) {
                    nextEpisodeTriggered = true
                    android.util.Log.i(
                        "CreditsDiag",
                        "nextEpisodeOverlay fromCredits=$fromCredits title=${next.title}"
                    )
                    showNextEpisodeOverlay(
                        next = next,
                        countdownSeconds = if (fromCredits) CREDITS_NEXT_COUNTDOWN_SECONDS else DEFAULT_NEXT_COUNTDOWN_SECONDS
                    )
                } else {
                    // Nessun episodio successivo: non si marca nextEpisodeTriggered (bug:
                    // bloccava ogni retry) ma si evita di rieseguire la lookup ogni secondo.
                    nextEpisodeUnavailable = true
                    android.util.Log.i("CreditsDiag", "nextEpisodeOverlay skipped: no next content")
                }
            } finally {
                nextEpisodeLookupInFlight = false
            }
        }
    }
    
    private fun stopProgressUpdates() {
        progressHandler.removeCallbacksAndMessages(null)
    }
    
    private fun onPlaybackEnded() {
        // Il listener è agganciato allo stesso player: mentre è già in corso il cambio
        // episodio (countdown arrivato a 0) può arrivare un STATE_ENDED "in ritardo".
        // Ignorarlo evita una seconda commutazione che salterebbe un episodio.
        if (contentSwitchInFlight) {
            android.util.Log.i("CreditsDiag", "playbackEnded ignorato: cambio contenuto in corso")
            return
        }
        // L'utente ha ignorato l'overlay "Prossimo episodio": la card non ricompare e non
        // si salta prima della fine, ma il player NON si chiude. A fine episodio si passa
        // comunque al successivo; con l'autoplay disattivato si ripropone la scelta (player
        // aperto). Prima qui c'era `finish()`: "Ignora" chiudeva il player a fine puntata e
        // buttava via il resto della serie.
        if (creditsDismissed) {
            android.util.Log.i(
                "CreditsDiag",
                "playbackEnded after dismiss -> advance (autoPlay=${_autoPlayNextEnabled.value})"
            )
            lifecycleScope.launch {
                val next = playNextManager.getNext(
                    contentType = contentType,
                    contentId = contentId,
                    seriesId = seriesId,
                    season = season,
                    episode = episode,
                    groupId = groupId
                )
                if (next == null) {
                    android.util.Log.i("CreditsDiag", "playbackEnded after dismiss: no next -> finish")
                    finish()
                    return@launch
                }
                if (_autoPlayNextEnabled.value) {
                    playNextEpisode(isAutoPlay = true)
                } else {
                    // Autoplay disattivo: nessuna partenza automatica, ma il player resta
                    // aperto e la scelta "Guarda ora / Ignora" torna disponibile.
                    nextEpisodeTriggered = true
                    showNextEpisodeOverlay(next)
                }
            }
            return
        }
        if (nextEpisodeTriggered && _nextEpisode.value != null) {
            // Overlay already showing from 10s-before-end trigger
            // If autoplay is on and countdown already reached 0, play next
            if (_autoPlayNextEnabled.value && nextEpisodeCountdown <= 0) {
                playNextEpisode()
            }
            // Otherwise let the existing countdown continue
            return
        }
        
        // Fallback: if overlay wasn't triggered early (e.g., short content)
        lifecycleScope.launch {
            val next = playNextManager.getNext(
                contentType = contentType,
                contentId = contentId,
                seriesId = seriesId,
                season = season,
                episode = episode,
                groupId = groupId
            )
            
            if (next != null) {
                nextEpisodeTriggered = true
                showNextEpisodeOverlay(next)
            } else {
                finish()
            }
        }
    }
    
    private fun showNextEpisodeOverlay(
        next: PlayNextManager.NextContent,
        countdownSeconds: Int = DEFAULT_NEXT_COUNTDOWN_SECONDS
    ) {
        nextEpisodeCountdown = countdownSeconds
        nextEpisodeEndsAtMs = android.os.SystemClock.uptimeMillis() + countdownSeconds * 1000L
        _nextEpisode.value = NextEpisodeInfo(
            title = next.episodeTitle ?: next.title,
            subtitle = next.subtitle,
            imageUrl = next.imageUrl,
            countdown = nextEpisodeCountdown,
            totalCountdown = countdownSeconds,
            autoPlay = _autoPlayNextEnabled.value,
            endsAtUptimeMs = nextEpisodeEndsAtMs
        )
        
        // Tick a 200ms sulla scadenza, non decremento di 1 ogni 1000ms: un `postDelayed(1000)`
        // accumula ritardo sotto carico (R8/decoder/TV lente) e il numero restava indietro
        // rispetto allo scorrere reale del tempo. Ora il numero è sempre `ceil(rimasti/1000)`.
        nextEpisodeHandler.post(object : Runnable {
            override fun run() {
                val remainingMs = nextEpisodeEndsAtMs - android.os.SystemClock.uptimeMillis()
                nextEpisodeCountdown = kotlin.math.ceil(remainingMs.toDouble() / 1000.0)
                    .toInt().coerceAtLeast(0)
                if (remainingMs > 0L) {
                    _nextEpisode.value = NextEpisodeInfo(
                        title = next.episodeTitle ?: next.title,
                        subtitle = next.subtitle,
                        countdown = nextEpisodeCountdown,
                        imageUrl = next.imageUrl,
                        totalCountdown = countdownSeconds,
                        autoPlay = _autoPlayNextEnabled.value,
                        endsAtUptimeMs = nextEpisodeEndsAtMs
                    )
                    nextEpisodeHandler.postDelayed(this, 200)
                } else {
                    nextEpisodeCountdown = 0
                    if (_autoPlayNextEnabled.value) {
                         playNextEpisode(isAutoPlay = true)
                    }
                }
            }
        })
    }
    
    private fun hideNextEpisodeOverlay() {
        _nextEpisode.value = null
        nextEpisodeEndsAtMs = 0L
        nextEpisodeHandler.removeCallbacksAndMessages(null)
        nextEpisodeTriggered = false
        creditsDetected = false
    }
    
    // Still Watching Check
    private var consecutiveAutoPlays = 0
    private val MAX_AUTO_PLAYS = 3
    private val _showStillWatching = mutableStateOf(false)
    
    // ... existing code ...

    private fun togglePlayPause() {
        resetAutoPlayCounter() // specific interaction reset
        if (isMpvActive) {
            mpvEngine?.togglePlayPause()
        } else if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
        // Show controls on pause/play
        _controlsVisible.value = true
    }

    private fun stopSeekAccumulation() {
        // Legacy method removed
    }
    
    private fun playNextEpisode(isAutoPlay: Boolean = false) {
        if (contentSwitchInFlight) {
            android.util.Log.d("PlayerActivity", "playNextEpisode ignorato: cambio contenuto già in corso")
            return
        }
        contentSwitchInFlight = true
        // Salva il progresso del contenuto CORRENTE prima di cambiare episodio:
        // senza questo gli ultimi secondi/minuti di visione andavano persi e
        // l'episodio appena finito non risultava completato.
        saveProgress()
        lifecycleScope.launch {
            try {
                // Check Still Watching limit only for auto-plays
                if (isAutoPlay) {
                    consecutiveAutoPlays++
                    if (consecutiveAutoPlays >= MAX_AUTO_PLAYS) {
                        android.util.Log.d("PlayerActivity", "Still Watching limit reached ($consecutiveAutoPlays/$MAX_AUTO_PLAYS)")
                        player.pause()
                        _showStillWatching.value = true
                        hideNextEpisodeOverlay()
                        return@launch
                    }
                } else {
                    // Manual next resets counter
                    resetAutoPlayCounter()
                }

                val next = playNextManager.getNext(
                    contentType = contentType,
                    contentId = contentId,
                    seriesId = seriesId,
                    season = season,
                    episode = episode,
                    groupId = groupId
                )

                next?.let {
                    // Update current content
                    streamUrl = it.streamUrl
                    title = it.title
                    subtitle = it.subtitle
                    contentId = it.contentId
                    contentType = it.contentType

                    // Update season and episode from NextContent fields
                    season = it.season
                    episode = it.episode
                    android.util.Log.d("PlayerActivity", "Updated season=$season, episode=$episode")

                    onPlaybackContentChanged()
                    // Titolo nel formato unico anche per il passaggio a "Prossimo" episodio.
                    refreshPlayerTitle()

                    // Play new content
                    val mediaItem = MediaItem.fromUri(Uri.parse(it.streamUrl))
                    player.setMediaItem(mediaItem)
                    player.prepare()
                    player.play()
                }
            } finally {
                contentSwitchInFlight = false
            }
        }
    }

    private fun playPreviousEpisode() {
        if (contentSwitchInFlight) {
            android.util.Log.d("PlayerActivity", "playPreviousEpisode ignorato: cambio contenuto già in corso")
            return
        }
        contentSwitchInFlight = true
        saveProgress()
        lifecycleScope.launch {
            try {
                resetAutoPlayCounter()  // Manual navigation resets counter

                val prev = playNextManager.getPrevious(
                    contentType = contentType,
                    contentId = contentId,
                    seriesId = seriesId,
                    season = season,
                    episode = episode,
                    groupId = groupId
                )

                prev?.let {
                    // Update current content
                    streamUrl = it.streamUrl
                    title = it.title
                    subtitle = it.subtitle
                    contentId = it.contentId
                    contentType = it.contentType

                    // Update season and episode from NextContent fields
                    season = it.season
                    episode = it.episode
                    android.util.Log.d("PlayerActivity", "Updated season=$season, episode=$episode")

                    onPlaybackContentChanged()
                    // Titolo nel formato unico anche per il passaggio a "Precedente" episodio.
                    refreshPlayerTitle()

                    // Play previous content
                    val mediaItem = MediaItem.fromUri(Uri.parse(it.streamUrl))
                    player.setMediaItem(mediaItem)
                    player.prepare()
                    player.play()

                    // Re-check if there's still a previous episode
                    val stillHasPrev = playNextManager.getPrevious(
                        contentType = contentType,
                        contentId = contentId,
                        seriesId = seriesId,
                        season = season,
                        episode = episode,
                        groupId = groupId
                    )
                    _hasPreviousEpisode.value = stillHasPrev != null

                    // Also update hasNext in case we're no longer at the end
                    val hasNext = playNextManager.getNext(
                        contentType = contentType,
                        contentId = contentId,
                        seriesId = seriesId,
                        season = season,
                        episode = episode,
                        groupId = groupId
                    )
                    _hasNextEpisode.value = hasNext != null
                }
            } finally {
                contentSwitchInFlight = false
            }
        }
    }

    private fun resetAutoPlayCounter() {
        if (consecutiveAutoPlays > 0) {
            android.util.Log.d("PlayerActivity", "User presence detected - resetting auto-play counter")
            consecutiveAutoPlays = 0
        }
        _showStillWatching.value = false
    }
    
    // ... existing code ...
    
    private fun showSubtitlePicker() {
        android.util.Log.d("PlayerActivity", "Subtitle picker requested - searching OpenSubtitles...")
        android.widget.Toast.makeText(this, "Ricerca sottotitoli...", android.widget.Toast.LENGTH_SHORT).show()
        
        lifecycleScope.launch {
            try {
                if (!subtitleManager.isAuthenticated()) {
                    android.widget.Toast.makeText(
                        this@PlayerActivity,
                        "Login OpenSubtitles richiesto (vai in Impostazioni)",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                
                val imdbId = when (contentType) {
                    ContentType.MOVIE -> movieDao.getMovieById(contentId)?.imdbId
                    ContentType.SERIES, ContentType.EPISODE -> seriesDao.getSeriesById(seriesId ?: contentId)?.imdbId
                    else -> null
                }

                // La query NON puo' essere il `title` del player: per gli episodi vale
                // "Nome serie • Titolo episodio" e il carattere "•" rompe la
                // canonicalizzazione dell'API (301 -> query con %95 -> HTTP 400), che
                // l'app mascherava come "Nessun sottotitolo trovato". Si usa il titolo
                // della serie preso dal DB (fallback: tutto prima della "•").
                val searchQuery = when (contentType) {
                    ContentType.SERIES, ContentType.EPISODE ->
                        seriesDao.getSeriesById(seriesId ?: contentId)?.title
                            ?: title.substringBefore("•").trim()
                    else -> title
                }
                
                // Use user's preferred subtitle language
                val subtitleLanguage = try {
                    userPreferences.getSubtitleLanguage()
                } catch (e: Exception) {
                    "it"
                }
                
                android.util.Log.d("PlayerActivity", "Searching subtitles: title=$title, imdbId=$imdbId, lang=$subtitleLanguage, season=$season, episode=$episode")
                
                val searchResult = subtitleManager.searchRemoteSubtitles(
                    query = searchQuery,
                    imdbId = imdbId,
                    type = if (contentType == ContentType.MOVIE) "movie" else "episode",
                    season = season,
                    episode = episode,
                    languages = subtitleLanguage
                )
                
                when (searchResult) {
                    is SubtitleManager.RemoteSearchResult.Success -> {
                        if (searchResult.tracks.isEmpty()) {
                            android.widget.Toast.makeText(
                                this@PlayerActivity,
                                "Nessun sottotitolo trovato",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            showSubtitleSelectionDialog(searchResult.tracks)
                        }
                    }
                    is SubtitleManager.RemoteSearchResult.Error -> {
                        // Prima l'errore diventava una lista vuota e in UI appariva
                        // "Nessun sottotitolo trovato": qualunque problema di ricerca
                        // era invisibile. Ora il motivo reale finisce nel toast.
                        android.widget.Toast.makeText(
                            this@PlayerActivity,
                            "Ricerca sottotitoli: ${searchResult.message}",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("PlayerActivity", "Error searching subtitles: ${e.message}", e)
                android.widget.Toast.makeText(
                    this@PlayerActivity,
                    "Errore ricerca sottotitoli",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
    
    /**
     * Seleziona la traccia testuale del sottotitolo appena applicato.
     *
     * Media3 aggiunge la traccia al MediaItem ma non la attiva: la selezione automatica di
     * DefaultTrackSelector lavora sulle lingue preferite, e i file scaricati hanno lingua
     * "und" (il nome è "<titolo>_<fileId>.srt"). Con un override esplicito la selezione è
     * deterministica, indipendente dalle preferenze e dal momento in cui la traccia compare
     * (dopo replaceMediaItem arriva in modo asincrono, da qui anche la chiamata da
     * onTracksChanged).
     */
    private fun selectPendingSubtitleTrack() {
        if (!pendingSubtitleSelection) return

        val groups = player.currentTracks.groups
        val textGroup = groups.firstOrNull {
            it.type == androidx.media3.common.C.TRACK_TYPE_TEXT
        } ?: return // non ancora caricata: ci riprova onTracksChanged

        if (textGroup.isTrackSelected(0)) {
            pendingSubtitleSelection = false
            android.util.Log.d("PlayerActivity", "Traccia sottotitoli già selezionata dal player")
            return
        }

        val selector = player.trackSelector as? androidx.media3.exoplayer.trackselection.DefaultTrackSelector
        if (selector == null) {
            android.util.Log.w("PlayerActivity", "TrackSelector non è DefaultTrackSelector: selezione sottotitoli non forzata")
            return
        }

        selector.setParameters(
            selector.buildUponParameters().setOverrideForType(
                androidx.media3.common.TrackSelectionOverride(textGroup.mediaTrackGroup, 0)
            )
        )
        pendingSubtitleSelection = false
        android.util.Log.d(
            "PlayerActivity",
            "Traccia sottotitoli selezionata a mano (lang=${textGroup.getTrackFormat(0).language}, " +
                "mime=${textGroup.getTrackFormat(0).sampleMimeType})"
        )
    }

    private fun showSubtitleSelectionDialog(subtitles: List<SubtitleManager.SubtitleTrack>) {
        val items = subtitles.map { sub ->
            // solo il nome: contiene già lingua, fps, HD/CC, download, rating e release
            sub.name
        }.toTypedArray()
        
        android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Seleziona sottotitoli")
            .setItems(items) { _, which ->
                val selected = subtitles[which]
                downloadAndApplySubtitle(selected)
            }
            .setNegativeButton("Annulla", null)
            .show()
    }
    
    private fun downloadAndApplySubtitle(track: SubtitleManager.SubtitleTrack) {
        android.widget.Toast.makeText(this, "Scaricamento sottotitoli...", android.widget.Toast.LENGTH_SHORT).show()
        
        lifecycleScope.launch {
            val result = subtitleManager.downloadAndPrepare(track, title)
            
            when (result) {
                is SubtitleManager.DownloadState.Success -> {
                    val subtitlePath = result.filePath
                    val currentMediaItem = player.currentMediaItem
                    if (currentMediaItem != null) {
                        subtitleManager.applySubtitle(player, subtitlePath, currentMediaItem)
                        // La selezione della traccia va forzata: vedi selectPendingSubtitleTrack().
                        pendingSubtitleSelection = true
                        selectPendingSubtitleTrack()
                        android.widget.Toast.makeText(
                            this@PlayerActivity,
                            "Sottotitoli applicati: ${track.language}",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                is SubtitleManager.DownloadState.Error -> {
                    android.widget.Toast.makeText(
                        this@PlayerActivity,
                        "Errore download: ${result.message}",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
                is SubtitleManager.DownloadState.LimitReached -> {
                    android.widget.Toast.makeText(
                        this@PlayerActivity,
                        "Limite download raggiunto. Riprova domani.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }
    
    private fun saveProgress() {
        val totalDur = if (isMpvActive) mpvEngine?.durationMs ?: 0L else player.duration
        if (totalDur > 0) {
            val currentPos = if (isMpvActive) mpvEngine?.currentPositionMs ?: 0L else player.currentPosition
            val remainingMs = totalDur - currentPos
            // Completato se visto oltre il 95% OPPURE se mancano ≤ 6 minuti
            // (finestra titoli di coda). Il contenuto viene poi mostrato come
            // "Visto" nel dettaglio e compare in "Visti di recente".
            val isCompleted = currentPos > (totalDur * 0.95) || remainingMs <= 6 * 60 * 1000

            // Snapshot del contenuto corrente: la scrittura è asincrona e i campi
            // sono mutabili. Passando all'episodio successivo (o chiudendo il player)
            // la coroutine poteva trovare già il NUOVO contentId/season/episode e
            // salvare il progresso sull'episodio sbagliato.
            val snapshotProfileId = profileId
            val snapshotContentType = contentType
            val snapshotContentId = contentId
            val snapshotSeriesId = seriesId
            val snapshotSeason = season
            val snapshotEpisode = episode

            lifecycleScope.launch {
                // Nessun progresso irrisore: se il player è stato aperto e chiuso prima
                // che la riproduzione parta, salvare position~0 lasciava righe che
                // l'home presentava come "Riprendi" con i minuti rimasti pari alla
                // durata totale (es. "2h 24m rimasti" su un film mai visto).
                if (currentPos < WatchProgress.MIN_RESUME_MS) {
                    val existing = watchProgressDao.getProgress(snapshotProfileId, snapshotContentType, snapshotContentId)
                    if (existing != null && existing.position >= WatchProgress.MIN_RESUME_MS) {
                        // Progresso reale già registrato: non azzerarlo con un position~0
                        return@launch
                    }
                    // Righe fantasma: eliminale invece di crearle
                    watchProgressDao.deleteProgress(snapshotProfileId, snapshotContentType, snapshotContentId)
                    return@launch
                }

                val progress = WatchProgress(
                    profileId = snapshotProfileId,
                    contentType = snapshotContentType,
                    contentId = snapshotContentId,
                    seriesId = snapshotSeriesId,
                    season = snapshotSeason,
                    episode = snapshotEpisode,
                    position = currentPos,
                    duration = totalDur,
                    isCompleted = isCompleted,
                    lastWatchedAt = System.currentTimeMillis()
                )
                watchProgressDao.upsert(progress)
            }
        }
    }
    
    /**
     * Intercetta il D-pad PRIMA che le View/Compose lo ricevano.
     *
     * Con i controlli nascosti il focus Compose può "catturare" le frecce dopo la
     * prima pressione: gestendo qui il seek nascosto, sx/dx restano sempre attivi e
     * il long-press (che avanza/arretra con continuità) funziona in modo affidabile.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // L'overlay "Prossimo episodio" ha la PRIORITÀ sul seek: finché è a schermo
        // le frecce L/R devono navigare i suoi pulsanti (Guarda ora / Ignora),
        // non avviare il seek a barra nascosta.
        if (!_controlsVisible.value && !_isMiniPlayer.value &&
            _nextEpisode.value == null &&
            // Pulsante "Salta sigla" visibile: le frecce devono spostare il focus tra la
            // pill e la "x" di annullamento, non avviare il seek a barra nascosta.
            !_showSkipIntro.value &&
            (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
        ) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    // Avvia solo se il ciclo non è già in corso: i repeat nativi
                    // (repeatCount > 0) non devono riavviare il ciclo, altrimenti
                    // il long-press "stalla" e il seek resta fermo a un solo passo.
                    if (hiddenSeekRepeatRunnable == null) {
                        val step = if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                            -HIDDEN_SEEK_STEP_SECONDS
                        } else {
                            HIDDEN_SEEK_STEP_SECONDS
                        }
                        startHiddenSeekRepeat(step)
                    }
                    return true
                }
                KeyEvent.ACTION_UP -> {
                    stopHiddenSeekRepeat()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // Keep D-pad handling for better responsiveness
    // D-Pad seek is now handled by the UI components (progress bar) via Compose
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                togglePlayPause()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                player.play()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                player.pause()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                seekBy(30_000)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                seekBy(-10_000)
                return true
            }
            // D-pad center/enter: quando i controlli sono nascosti li mostra
            // senza toccare la riproduzione. Il focus va automaticamente sul
            // pulsante Play/Pausa (TvPlayerScreen), così un secondo OK decide
            // l'azione: mai mettere in pausa "di sorpresa" premendo OK.
            // Quando i controlli sono visibili, gestisce Compose (click sui bottoni).
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                // Overlay "Prossimo episodio" visibile: OK deve premere il pulsante
                // focalizzato (Guarda ora / Ignora), non mostrare i controlli.
                if (_nextEpisode.value != null) return false
                if (!_controlsVisible.value) {
                    stopHiddenSeekRepeat()
                    _controlsVisible.value = true
                    return true
                }
                // Controls visible: let Compose handle the button click
                return false
            }
            // D-pad up/down to show controls
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                // Con l'overlay "Prossimo episodio" visibile non forziamo i controlli:
                // far comparire la barra sposterebbe il focus sul Play, rubandolo
                // all'overlay. Lascia gestire la navigazione del focus a Compose.
                if (_nextEpisode.value != null) return false
                stopHiddenSeekRepeat()
                _controlsVisible.value = true
                return false  // Let Compose handle focus navigation
            }
            // Back key - ignore next-episode overlay, else hide controls, else finish
            KeyEvent.KEYCODE_BACK -> {
                if (_nextEpisode.value != null) {
                    cancelNextEpisodeOverlay()
                    return true
                }
                // BACK con il pulsante "Salta sigla" a schermo: equivale alla "x".
                if (_showSkipIntro.value) {
                    dismissSkipIntro()
                    return true
                }
                if (_isMiniPlayer.value) {
                    // Dal mini player: torna al player a schermo intero
                    toggleMiniPlayer()
                    return true
                }
                if (_controlsVisible.value) {
                    _controlsVisible.value = false
                    return true
                }
                // Let it fall through to finish()
            }
        }
        return super.onKeyDown(keyCode, event)
    }
    
    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        // Il rilascio del seek a barra nascosta è gestito in dispatchKeyEvent.
        return super.onKeyUp(keyCode, event)
    }
    
    override fun onPause() {
        super.onPause()
        stopHiddenSeekRepeat()
        player.pause()
        saveProgress()
    }
    
    override fun onStop() {
        super.onStop()
        stopHiddenSeekRepeat()
        // Double-save on stop for extra safety when app goes to background
        saveProgress()
    }
    
    /**
     * Setup Media3 MediaSession for headphone/Bluetooth button controls
     * The MediaSession automatically handles play/pause/seek from external controllers
     */
    private fun setupMediaSession() {
        mediaSession = MediaSession.Builder(this, player)
            .setId("WaveStreamPlayer")
            .build()
    }
    
    override fun onDestroy() {
        super.onDestroy()
        
        // Release MediaSession
        mediaSession?.release()
        mediaSession = null
        
        // Unregister audio noisy receiver
        try {
            unregisterReceiver(audioNoisyReceiver)
        } catch (e: Exception) {
            // Already unregistered
        }
        try {
            audioManagerForCallback?.unregisterAudioDeviceCallback(audioDeviceCallback)
        } catch (_: Exception) {
            // Already unregistered
        }
        audioManagerForCallback = null
        
        progressHandler.removeCallbacksAndMessages(null)
        nextEpisodeHandler.removeCallbacksAndMessages(null)
        bufferingHandler.removeCallbacksAndMessages(null)
        hiddenSeekHandler.removeCallbacksAndMessages(null)
        hiddenSeekRepeatHandler.removeCallbacksAndMessages(null)
        hiddenSeekRepeatRunnable = null
        creditsAudioMonitor.windowActive = false
        creditsAudioMonitor.introActive = false
        creditsAudioMonitor.setIntroReference(null)
        creditsAudioMonitor.reset()
        mpvEngine?.release()
        mpvEngine = null
        if (::player.isInitialized) player.release()
        frameRateManager.restoreDefaultMode(this)

        // L'Activity muore: il timer (se attivo) resta nel singleton per il prossimo
        // episodio, ma non deve più richiamare questa istanza.
        sleepTimerController.unbindOnExpire(sleepTimerExpireCallback)
    }

    /**
     * Timer "dormire" scaduto: pausa immediata + uscita dal player, così la
     * riproduzione non continua a vuoto se ci si addormenta.
     */
    private fun onSleepTimerExpired() {
        resetAutoPlayCounter()
        if (::player.isInitialized) player.pause()
        if (!isFinishing) finish()
    }
    
    /**
     * Cycle through available playback speeds
     */
    private fun cyclePlaybackSpeed() {
        val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        val currentIndex = speeds.indexOf(_playbackSpeed.floatValue)
        val nextIndex = (currentIndex + 1) % speeds.size
        val newSpeed = speeds[nextIndex]
        
        _playbackSpeed.floatValue = newSpeed
        if (isMpvActive) mpvEngine?.setPlaybackSpeed(newSpeed) else player.setPlaybackSpeed(newSpeed)
    }
    
    /**
     * Set specific playback speed
     */
    private fun setPlaybackSpeed(speed: Float) {
        _playbackSpeed.floatValue = speed
        player.setPlaybackSpeed(speed)
    }
    
    /**
     * Update available audio tracks from player
     */
    private fun updateAudioTracks() {
        val tracks = mutableListOf<AudioTrackInfo>()
        
        for (i in 0 until player.currentTracks.groups.size) {
            val group = player.currentTracks.groups[i]
            if (group.type == androidx.media3.common.C.TRACK_TYPE_AUDIO) {
                for (j in 0 until group.length) {
                    val format = group.getTrackFormat(j)
                    val language = format.language ?: "und"
                    val label = format.label ?: getLanguageName(language)
                    val isSelected = group.isTrackSelected(j)
                    
                    tracks.add(AudioTrackInfo(
                        index = tracks.size,
                        groupIndex = i,
                        trackIndex = j,
                        language = language,
                        label = label,
                        isSelected = isSelected,
                        codecInfo = WavePlayerEngine.formatCodecLabel(
                            format.sampleMimeType,
                            format.channelCount
                        )
                    ))
                    
                    if (isSelected) {
                        _currentAudioTrack.intValue = tracks.size - 1
                    }
                }
            }
        }
        
        _audioTracks.value = tracks
        android.util.Log.d(
            "PlayerActivity",
            "updateAudioTracks: ${tracks.size} traccia/e audio -> " +
                tracks.joinToString { "${it.label}(group=${it.groupIndex},sel=${it.isSelected})" }
        )
    }
    
    private fun onAudioConfigChanged(newConfig: WaveAudioConfig) {
        val normalized = newConfig.normalized()
        val outputModeChanged = normalized.outputMode != _audioConfig.value.outputMode
        _audioConfig.value = normalized
        if (::waveEngine.isInitialized) {
            waveEngine.updateAudioConfig(normalized)
            if (!isMpvActive && ::player.isInitialized) {
                _audioFormatSummary.value = waveEngine.formatAudioSummary(player.audioFormat)
            }
        }
        if (isMpvActive) {
            mpvEngine?.applyAudioConfig(normalized)
        }
        lifecycleScope.launch(Dispatchers.IO) {
            userPreferences.saveWaveAudioConfig(normalized)
        }
        if (outputModeChanged && !isMpvActive) {
            android.widget.Toast.makeText(
                this,
                "Cambio modalità audio in corso...",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            hotReloadPlayer(overrideAudio = normalized)
        }
    }

    private fun onVideoConfigChanged(newConfig: WaveVideoConfig) {
        val oldConfig = _videoConfig.value
        val backendChanged = newConfig.backend != oldConfig.backend
        val needsRestart = backendChanged ||
            newConfig.bufferProfile != oldConfig.bufferProfile ||
            newConfig.decoderMode != oldConfig.decoderMode
        _videoConfig.value = newConfig
        if (isMpvActive && !backendChanged) {
            mpvEngine?.applyVideoConfig(newConfig)
            val hz = frameRateManager.applyFrameRate(this, mpvEngine?.videoFps ?: 0f, newConfig.afrMode)
            if (newConfig.statsForNerdsEnabled) {
                mpvEngine?.let { _playerStats.value = it.collectStatsSnapshot(hz, newConfig.bufferProfile) }
            }
        } else if (::waveEngine.isInitialized) {
            waveEngine.updateAfrMode(newConfig.afrMode)
            val fps = if (::player.isInitialized) player.videoFormat?.frameRate ?: 0f else 0f
            val hz = frameRateManager.applyFrameRate(this, fps, newConfig.afrMode)
            if (newConfig.statsForNerdsEnabled) {
                _playerStats.value = waveEngine.collectStatsSnapshot(hz, newConfig.bufferProfile)
            }
        }
        lifecycleScope.launch(Dispatchers.IO) {
            userPreferences.saveWaveVideoConfig(newConfig)
        }
        if (needsRestart) {
            android.widget.Toast.makeText(
                this,
                if (backendChanged) "Passaggio a ${newConfig.backend.label}..." else "Aggiornamento motore video...",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            hotReloadPlayer(overrideVideo = newConfig)
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun hotReloadPlayer(
        overrideAudio: WaveAudioConfig = _audioConfig.value,
        overrideVideo: WaveVideoConfig = _videoConfig.value
    ) {
        if (isHotReloading || isFinishing || isDestroyed) return
        isHotReloading = true
        try {
            val isLive = contentType == ContentType.CHANNEL
            val resumePos = when {
                isLive -> androidx.media3.common.C.TIME_UNSET
                isMpvActive -> (mpvEngine?.currentPositionMs ?: 0L).coerceAtLeast(0L)
                ::player.isInitialized -> player.currentPosition.coerceAtLeast(0L)
                else -> androidx.media3.common.C.TIME_UNSET
            }
            val wasPlaying = if (isMpvActive) {
                mpvEngine?.isPlaying ?: true
            } else if (::player.isInitialized) {
                player.playWhenReady
            } else true
            val currentMediaItem = if (!isMpvActive && ::player.isInitialized) player.currentMediaItem else null
            val currentSpeed = _playbackSpeed.floatValue

            stopProgressUpdates()
            mediaSession?.release()
            mediaSession = null
            try {
                audioManagerForCallback?.unregisterAudioDeviceCallback(audioDeviceCallback)
            } catch (_: Exception) {}
            audioManagerForCallback = null

            mpvEngine?.release()
            mpvEngine = null
            if (::player.isInitialized) {
                player.release()
            }

            initPlayer(overrideAudio = overrideAudio, overrideVideo = overrideVideo)
            setupMediaSession()

            if (isMpvActive) {
                mpvEngine?.setPlaybackSpeed(currentSpeed)
                val targetUrl = currentVariantUrl().ifEmpty { streamUrl }
                if (targetUrl.isNotEmpty()) {
                    mpvEngine?.loadMedia(targetUrl, if (resumePos != androidx.media3.common.C.TIME_UNSET) resumePos else 0L)
                }
            } else {
                _selectedAudioDeviceId.value?.let { deviceId ->
                    waveEngine.setPreferredAudioDevice(deviceId)
                }
                player.setPlaybackSpeed(currentSpeed)

                if (currentMediaItem != null) {
                    player.setMediaItem(currentMediaItem, resumePos)
                    player.prepare()
                    player.playWhenReady = wasPlaying
                } else if (streamUrl.isNotEmpty()) {
                    startPlayback()
                    if (resumePos != androidx.media3.common.C.TIME_UNSET && resumePos > 0L) {
                        player.seekTo(resumePos)
                    }
                }
            }
        } finally {
            isHotReloading = false
        }
    }

    private fun onSubtitleConfigChanged(newConfig: WaveSubtitleConfig) {
        _subtitleConfig.value = newConfig
        if (isMpvActive) {
            mpvEngine?.applySubtitleConfig(newConfig)
        }
        lifecycleScope.launch(Dispatchers.IO) {
            userPreferences.saveWaveSubtitleConfig(newConfig)
        }
    }

    private fun updateSubtitleTracks() {
        if (!::player.isInitialized) return
        val tracks = mutableListOf<SubtitleTrackOption>()
        var anySelected = false
        for (i in 0 until player.currentTracks.groups.size) {
            val group = player.currentTracks.groups[i]
            if (group.type == androidx.media3.common.C.TRACK_TYPE_TEXT) {
                for (j in 0 until group.length) {
                    val format = group.getTrackFormat(j)
                    val language = format.language ?: "und"
                    val label = format.label ?: getLanguageName(language)
                    val isSelected = group.isTrackSelected(j)
                    if (isSelected) anySelected = true
                    tracks.add(
                        SubtitleTrackOption(
                            index = tracks.size,
                            groupIndex = i,
                            trackIndex = j,
                            label = label,
                            language = language,
                            isSelected = isSelected
                        )
                    )
                }
            }
        }
        _subtitleTracks.value = tracks
        _subtitlesDisabled.value = !anySelected && tracks.isNotEmpty()
    }

    private fun selectSubtitleTrack(option: SubtitleTrackOption?) {
        if (isMpvActive) {
            mpvEngine?.selectSubtitleTrack(option?.trackIndex)
            _subtitlesDisabled.value = option == null
            _subtitleTracks.value = _subtitleTracks.value.map { it.copy(isSelected = option != null && it.index == option.index) }
            return
        }
        val selector = player.trackSelector as? androidx.media3.exoplayer.trackselection.DefaultTrackSelector ?: return
        if (option == null) {
            selector.parameters = selector.buildUponParameters()
                .clearOverridesOfType(androidx.media3.common.C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, true)
                .build()
            _subtitlesDisabled.value = true
            _subtitleTracks.value = _subtitleTracks.value.map { it.copy(isSelected = false) }
            return
        }
        val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return
        val override = androidx.media3.common.TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex)
        selector.parameters = selector.buildUponParameters()
            .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(override)
            .build()
        _subtitlesDisabled.value = false
        _subtitleTracks.value = _subtitleTracks.value.map { it.copy(isSelected = it.index == option.index) }
    }

    private fun refreshAudioOutputDevices() {
        if (!::waveEngine.isInitialized) return
        val devices = waveEngine.listOutputDevices()
        _audioOutputDevices.value = devices
        val currentId = _selectedAudioDeviceId.value
        if (currentId != null && devices.none { it.id == currentId }) {
            // Il dispositivo selezionato è stato scollegato: torna a predefinito
            _selectedAudioDeviceId.value = null
            waveEngine.setPreferredAudioDevice(null)
        }
    }

    private fun onAudioOutputDeviceSelected(option: AudioOutputDeviceOption) {
        if (!::waveEngine.isInitialized) return
        val applied = waveEngine.setPreferredAudioDevice(option.id)
        if (applied) {
            _selectedAudioDeviceId.value = option.id
        } else {
            _selectedAudioDeviceId.value = null
            waveEngine.setPreferredAudioDevice(null)
            refreshAudioOutputDevices()
            android.widget.Toast.makeText(
                this,
                "Dispositivo audio non più disponibile: ripristinato predefinito",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    /**
     * Select audio track by index
     */
    private fun selectAudioTrack(trackInfo: AudioTrackInfo) {
        if (isMpvActive) {
            mpvEngine?.selectAudioTrack(trackInfo.trackIndex)
            _currentAudioTrack.intValue = trackInfo.index
            _audioTracks.value = _audioTracks.value.map { it.copy(isSelected = it.index == trackInfo.index) }
            return
        }
        val trackSelector = player.trackSelector as? androidx.media3.exoplayer.trackselection.DefaultTrackSelector
        trackSelector?.let { selector ->
            val override = androidx.media3.common.TrackSelectionOverride(
                player.currentTracks.groups[trackInfo.groupIndex].mediaTrackGroup,
                trackInfo.trackIndex
            )
            selector.setParameters(
                selector.buildUponParameters()
                    .setOverrideForType(override)
            )
            _currentAudioTrack.intValue = trackInfo.index
        }
    }
    
    /**
     * Get human-readable language name from ISO 639 code
     */
    private fun getLanguageName(code: String): String {
        return when (code.lowercase()) {
            "ita", "it" -> "Italiano"
            "eng", "en" -> "English"
            "deu", "de" -> "Deutsch"
            "fra", "fr" -> "Français"
            "spa", "es" -> "Español"
            "por", "pt" -> "Português"
            "rus", "ru" -> "Русский"
            "jpn", "ja" -> "日本語"
            "kor", "ko" -> "한국어"
            "chi", "zh" -> "中文"
            "und" -> "Sconosciuto"
            else -> code.uppercase()
        }
    }
}

/**
 * Audio track information
 */
@Immutable
data class AudioTrackInfo(
    val index: Int,
    val groupIndex: Int,
    val trackIndex: Int,
    val language: String,
    val label: String,
    val isSelected: Boolean,
    val codecInfo: String = ""
)

