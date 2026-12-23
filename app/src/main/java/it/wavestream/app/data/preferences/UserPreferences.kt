package it.wavestream.app.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import it.wavestream.app.player.engine.AfrMode
import it.wavestream.app.player.engine.AudioOutputMode
import it.wavestream.app.player.engine.AudioPreset
import it.wavestream.app.player.engine.BufferProfile
import it.wavestream.app.player.engine.PlayerBackend
import it.wavestream.app.player.engine.SubtitlePosition
import it.wavestream.app.player.engine.SubtitleStylePreset
import it.wavestream.app.player.engine.SubtitleTextSize
import it.wavestream.app.player.engine.VideoDecoderMode
import it.wavestream.app.player.engine.VideoResizeMode
import it.wavestream.app.player.engine.WaveAudioConfig
import it.wavestream.app.player.engine.WaveSubtitleConfig
import it.wavestream.app.player.engine.WaveVideoConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "wavestream_preferences")

// SharedPreferences key per l'accent color (caricamento sincrono all'avvio)
private const val SYNC_PREFS_NAME = "wavestream_sync_prefs"
private const val SYNC_ACCENT_COLOR_KEY = "accent_color"
// Profilo corrente in SharedPreferences sincrone: il player lo legge subito (senza
// attendere DataStore) per salvare i progressi sul profilo corretto.
private const val SYNC_CURRENT_PROFILE_ID_KEY = "current_profile_id"
private const val ENCRYPTED_PREFS_NAME = "wavestream_encrypted_prefs"
private const val ENCRYPTED_TMDB_KEY = "tmdb_api_key"
private const val ENCRYPTED_OMDB_KEY = "omdb_api_key"
private const val ENCRYPTED_GEMINI_KEY = "gemini_api_key"
private const val ENCRYPTED_OPENROUTER_KEY = "openrouter_api_key"

/**
 * User preferences manager using DataStore
 */
@Singleton
class UserPreferences @Inject constructor(
    @ApplicationContext private val context: Context
) {
    
    // SharedPreferences sincrone per dati critici all'avvio (accent color)
    private val syncPrefs = context.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)

    private val encryptedPrefs by lazy {
        try {
            EncryptedSharedPreferences.create(
                context,
                ENCRYPTED_PREFS_NAME,
                MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Throwable) {
            // Catch Throwable (not just Exception): R8/Tink failures can surface as
            // VerifyError / NoClassDefFoundError on release builds.
            android.util.Log.w("UserPreferences", "Encrypted prefs unavailable, falling back to plain storage", e)
            context.getSharedPreferences(ENCRYPTED_PREFS_NAME + "_plain", Context.MODE_PRIVATE)
        }
    }
    
    companion object {
        // TMDB
        private val TMDB_API_KEY = stringPreferencesKey("tmdb_api_key")
        
        // Profile
        private val CURRENT_PROFILE_ID = longPreferencesKey("current_profile_id")
        
        // Theme
        private val THEME_MODE = stringPreferencesKey("theme_mode") // "light", "dark", "system"
        private val ACCENT_COLOR = stringPreferencesKey("accent_color")
        
        // Player
        private val DEFAULT_AUDIO_LANGUAGE = stringPreferencesKey("default_audio_language")
        private val DEFAULT_SUBTITLE_LANGUAGE = stringPreferencesKey("default_subtitle_language")
        private val SUBTITLES_ENABLED = booleanPreferencesKey("subtitles_enabled")
        private val SKIP_INTRO_ENABLED = booleanPreferencesKey("skip_intro_enabled")
        private val AUTO_PLAY_NEXT = booleanPreferencesKey("auto_play_next")
        private val CREDITS_DETECTION_ENABLED = booleanPreferencesKey("credits_detection_enabled")
        private val CREDITS_DETECTION_DEBUG = booleanPreferencesKey("credits_detection_debug")
        private val CREDITS_AUDIO_ENABLED = booleanPreferencesKey("credits_audio_enabled")
        private val INTRODB_ENABLED = booleanPreferencesKey("introdb_enabled")
        private val YOUTUBE_PLAYER_PACKAGE = stringPreferencesKey("youtube_player_package")
        
        // Playback
        private val SEEK_FORWARD_SECONDS = intPreferencesKey("seek_forward_seconds")
        private val SEEK_BACKWARD_SECONDS = intPreferencesKey("seek_backward_seconds")
        private val RESUME_THRESHOLD_PERCENT = intPreferencesKey("resume_threshold_percent")
        private val PLAYER_VOLUME_LEVEL = intPreferencesKey("player_volume_level") // 0-200, default 100
        private val PLAYER_AUDIO_PRESET = stringPreferencesKey("player_audio_preset")
        private val PLAYER_AUDIO_OUTPUT_MODE = stringPreferencesKey("player_audio_output_mode")
        private val PLAYER_AUDIO_DELAY_MS = intPreferencesKey("player_audio_delay_ms")
        private val PLAYER_AFR_MODE = stringPreferencesKey("player_afr_mode")
        private val PLAYER_BUFFER_PROFILE = stringPreferencesKey("player_buffer_profile")
        private val PLAYER_VIDEO_DECODER_MODE = stringPreferencesKey("player_video_decoder_mode")
        private val PLAYER_RESIZE_MODE = stringPreferencesKey("player_resize_mode")
        private val PLAYER_STATS_FOR_NERDS = booleanPreferencesKey("player_stats_for_nerds")
        private val PLAYER_BACKEND = stringPreferencesKey("player_backend")
        private val PLAYER_SUBTITLE_SIZE = stringPreferencesKey("player_subtitle_size")
        private val PLAYER_SUBTITLE_STYLE = stringPreferencesKey("player_subtitle_style")
        private val PLAYER_SUBTITLE_POSITION = stringPreferencesKey("player_subtitle_position")
        
        // EPG
        private val EPG_AUTO_UPDATE = booleanPreferencesKey("epg_auto_update")
        private val EPG_UPDATE_INTERVAL_HOURS = intPreferencesKey("epg_update_interval_hours")
        
        // Playlist Sync
        private val PLAYLIST_AUTO_UPDATE = booleanPreferencesKey("playlist_auto_update")
        private val PLAYLIST_UPDATE_INTERVAL_HOURS = intPreferencesKey("playlist_update_interval_hours")
        
        // Downloads
        private val DOWNLOAD_WIFI_ONLY = booleanPreferencesKey("download_wifi_only")
        private val MAX_CONCURRENT_DOWNLOADS = intPreferencesKey("max_concurrent_downloads")

        // Banner "aggiornamento disponibile": versionCode per cui l'utente ha scelto
        // "Non ora" (0 = nessuna scelta salvata).
        private val UPDATE_BANNER_DISMISSED_VERSION = intPreferencesKey("update_banner_dismissed_version")
        
        // Profile Auto-Start
        private val AUTO_START_MODE = stringPreferencesKey("auto_start_mode") // "none", "default", "last"
        private val AUTO_START_PROFILE_ID = longPreferencesKey("auto_start_profile_id")
        
        // Setup
        private val SETUP_COMPLETE = booleanPreferencesKey("setup_complete")

        // Unificazione film (doppioni/versioni) — eseguita una sola volta
        private val MOVIES_UNIFIED_V1 = booleanPreferencesKey("movies_unified_v1")

        /**
         * Seconda passata dell'unificazione film: la V1 raggruppava per titolo
         * **non ripulito** (`cleanName` era ancora nullo nella lista in memoria),
         * quindi sulle librerie preesistenti i doppioni tipo "Matrix" /
         * "Matrix (1999)" restavano separati. La V2 riparte una volta sola con le
         * chiavi normalizzate.
         */
        private val MOVIES_UNIFIED_V2 = booleanPreferencesKey("movies_unified_v2")

        /**
         * Normalizzazione dei nomi MOSTRATI dei film già in libreria: prima erano i
         * nomi grezzi del provider ("Iron Man 2 (2010) FHD ITA"), ora il solo titolo
         * pulito (l'anno vive nel campo `year`, già mostrato sotto il titolo).
         */
        private val MOVIE_NAMES_NORMALIZED_V1 = booleanPreferencesKey("movie_names_normalized_v1")

        // Pulizia dei marcatori di doppione del provider nei titoli ("Iron Man 2 (4)")
        // — eseguita una sola volta
        private val MOVIE_TITLES_CLEANED_V1 = booleanPreferencesKey("movie_titles_cleaned_v1")
        
        // OMDb (IMDB ratings)
        private val OMDB_API_KEY = stringPreferencesKey("omdb_api_key")
        
        // Startup Screen
        private val STARTUP_SCREEN = stringPreferencesKey("startup_screen") // "movies", "series", "live"
        
        // In-app VPN (WireGuard)
        private val VPN_CONFIG = stringPreferencesKey("vpn_wireguard_config")
        private val VPN_CONFIGS = stringSetPreferencesKey("vpn_wireguard_configs_set")
        private val VPN_STRATEGY = stringPreferencesKey("vpn_strategy")
        private val VPN_AUTO_ROTATE = booleanPreferencesKey("vpn_auto_rotate")
        private val VPN_ROTATE_INTERVAL = stringPreferencesKey("vpn_rotate_interval")
        private val VPN_AUTO_START = booleanPreferencesKey("vpn_auto_start")
        private val VPN_BUILTIN_FINGERPRINT = stringPreferencesKey("vpn_builtin_fingerprint")
        
        // TMDB Cache Update
        private val TMDB_LAST_UPDATE = longPreferencesKey("tmdb_last_update")
        private val TMDB_POPULAR_LAST_UPDATE = longPreferencesKey("tmdb_popular_last_update")

        
        // Live TV Layout Mode ("grid" or "timeline")
        private val LIVE_LAYOUT_MODE = stringPreferencesKey("live_layout_mode")
        
        // EPG Update Settings
        private val EPG_UPDATE_MODE = stringPreferencesKey("epg_update_mode") // "manual" or "automatic"
        private val EPG_UPDATE_INTERVAL = stringPreferencesKey("epg_update_interval") // startup, 3h, 6h, 12h, 24h, 3d, weekly
        private val EPG_LAST_UPDATE = longPreferencesKey("epg_last_update")
        private val EPG_TIMEZONE = stringPreferencesKey("epg_timezone") // auto, UTC, Europe/Rome, etc.
        
        // One-time migrations
        private val TEAM_CHANNEL_CACHE_CLEARED = booleanPreferencesKey("team_channel_cache_cleared_v3")

        // Onboarding
        private val WELCOME_SHOWN = booleanPreferencesKey("welcome_shown")
        private val TERMS_ACCEPTED = booleanPreferencesKey("terms_accepted")

        // Assistente AI vocale
        private val ASSISTANT_TTS_ENABLED = booleanPreferencesKey("assistant_tts_enabled")
        private val ASSISTANT_TTS_VOICE = stringPreferencesKey("assistant_tts_voice")
        private val ASSISTANT_TTS_LANGUAGE = stringPreferencesKey("assistant_tts_language")
        private val ASSISTANT_TTS_RATE = floatPreferencesKey("assistant_tts_rate")
        private val ASSISTANT_TTS_PITCH = floatPreferencesKey("assistant_tts_pitch")
        private val ASSISTANT_TTS_VOLUME = floatPreferencesKey("assistant_tts_volume") // 0.1..3.0 (gain)
        private val ASSISTANT_SHERPA_VOICE = stringPreferencesKey("assistant_sherpa_voice") // id voce neurale Piper
        private val ASSISTANT_AUTO_VOLUME = booleanPreferencesKey("assistant_auto_volume") // massimizza volume durante risposta
    }
    
    private val dataStore = context.dataStore
    
    // TMDB API Key (cifrata)
    suspend fun setTmdbApiKey(apiKey: String) {
        encryptedPrefs.edit().putString(ENCRYPTED_TMDB_KEY, apiKey).apply()
    }

    suspend fun getTmdbApiKey(): String? {
        return encryptedPrefs.getString(ENCRYPTED_TMDB_KEY, null)
    }

    fun getTmdbApiKeyFlow(): Flow<String?> {
        return kotlinx.coroutines.flow.flowOf(encryptedPrefs.getString(ENCRYPTED_TMDB_KEY, null))
    }

    // Gemini API Key (cifrata, per l'assistente AI)
    // NB: EncryptedSharedPreferences è MOLTO lento alla prima creazione → sempre su Dispatchers.IO
    suspend fun setGeminiApiKey(apiKey: String) = withContext(Dispatchers.IO) {
        encryptedPrefs.edit().putString(ENCRYPTED_GEMINI_KEY, apiKey).apply()
    }

    suspend fun getGeminiApiKey(): String? = withContext(Dispatchers.IO) {
        encryptedPrefs.getString(ENCRYPTED_GEMINI_KEY, null)
    }

    // OpenRouter API Key (cifrata, per la spiegazione del finale dei film)
    suspend fun setOpenRouterApiKey(apiKey: String) = withContext(Dispatchers.IO) {
        encryptedPrefs.edit().putString(ENCRYPTED_OPENROUTER_KEY, apiKey).apply()
    }

    suspend fun getOpenRouterApiKey(): String? = withContext(Dispatchers.IO) {
        encryptedPrefs.getString(ENCRYPTED_OPENROUTER_KEY, null)
    }

    // Assistente AI — voce TTS
    suspend fun setAssistantTtsEnabled(enabled: Boolean) {
        dataStore.edit { it[ASSISTANT_TTS_ENABLED] = enabled }
    }

    fun getAssistantTtsEnabledFlow(): Flow<Boolean> {
        return dataStore.data.map { it[ASSISTANT_TTS_ENABLED] ?: true }
    }

    suspend fun setAssistantTtsVoice(voiceName: String?) {
        dataStore.edit { prefs ->
            if (voiceName != null) prefs[ASSISTANT_TTS_VOICE] = voiceName
            else prefs.remove(ASSISTANT_TTS_VOICE)
        }
    }

    fun getAssistantTtsVoiceFlow(): Flow<String?> {
        return dataStore.data.map { it[ASSISTANT_TTS_VOICE] }
    }

    suspend fun setAssistantTtsLanguage(languageTag: String) {
        dataStore.edit { it[ASSISTANT_TTS_LANGUAGE] = languageTag }
    }

    fun getAssistantTtsLanguageFlow(): Flow<String> {
        return dataStore.data.map { it[ASSISTANT_TTS_LANGUAGE] ?: "it-IT" }
    }

    suspend fun setAssistantTtsRate(rate: Float) {
        dataStore.edit { it[ASSISTANT_TTS_RATE] = rate.coerceIn(0.5f, 2f) }
    }

    fun getAssistantTtsRateFlow(): Flow<Float> {
        return dataStore.data.map { it[ASSISTANT_TTS_RATE] ?: 1f }
    }

    suspend fun setAssistantTtsPitch(pitch: Float) {
        dataStore.edit { it[ASSISTANT_TTS_PITCH] = pitch.coerceIn(0.5f, 2f) }
    }

    fun getAssistantTtsPitchFlow(): Flow<Float> {
        return dataStore.data.map { it[ASSISTANT_TTS_PITCH] ?: 1f }
    }

    // Volume/gain voce (0.1..3.0 — con Piper il gain software può superare il 100%)
    suspend fun setAssistantTtsVolume(volume: Float) {
        dataStore.edit { it[ASSISTANT_TTS_VOLUME] = volume.coerceIn(0.1f, 3f) }
    }

    /** Voce neurale (Piper/sherpa) selezionata per Nova — id dal catalogo SherpaTtsManager.AVAILABLE_VOICES */
    suspend fun setAssistantSherpaVoice(voiceId: String) {
        dataStore.edit { it[ASSISTANT_SHERPA_VOICE] = voiceId }
    }

    fun getAssistantSherpaVoiceFlow(): Flow<String> {
        return dataStore.data.map { it[ASSISTANT_SHERPA_VOICE] ?: "riccardo-x_low" }
    }

    fun getAssistantTtsVolumeFlow(): Flow<Float> {
        return dataStore.data.map { it[ASSISTANT_TTS_VOLUME] ?: 2.5f }
    }

    // Massimizza il volume media del device mentre Nova parla (ripristinato dopo)
    suspend fun setAssistantAutoVolumeBoost(enabled: Boolean) {
        dataStore.edit { it[ASSISTANT_AUTO_VOLUME] = enabled }
    }

    fun getAssistantAutoVolumeBoostFlow(): Flow<Boolean> {
        return dataStore.data.map { it[ASSISTANT_AUTO_VOLUME] ?: true }
    }
    
    // Current Profile
    suspend fun setCurrentProfileId(profileId: Long) {
        dataStore.edit { it[CURRENT_PROFILE_ID] = profileId }
        // Mirror sincrono in SharedPreferences: il player lo legge subito (senza
        // attendere DataStore) per salvare i progressi sul profilo corretto.
        syncPrefs.edit().putLong(SYNC_CURRENT_PROFILE_ID_KEY, profileId).apply()
    }

    /**
     * Profilo corrente letto in modo SINCRONO da SharedPreferences.
     * Da usare laddove non è possibile sospendere (es. PlayerActivity all'avvio).
     */
    fun getCurrentProfileIdSync(): Long? {
        val id = syncPrefs.getLong(SYNC_CURRENT_PROFILE_ID_KEY, -1L)
        return id.takeIf { it > 0L }
    }
    
    suspend fun getCurrentProfileId(): Long? {
        val start = System.currentTimeMillis()
        val id = dataStore.data.first()[CURRENT_PROFILE_ID]
        android.util.Log.d("WaveStreamDebug", "getCurrentProfileId took ${System.currentTimeMillis() - start}ms (DataStore)")
        return id
    }
    
    fun getCurrentProfileIdFlow(): Flow<Long?> {
        return dataStore.data.map { it[CURRENT_PROFILE_ID] }
    }
    
    // Theme
    suspend fun setThemeMode(mode: String) {
        dataStore.edit { it[THEME_MODE] = mode }
    }
    
    fun getThemeModeFlow(): Flow<String> {
        return dataStore.data.map { it[THEME_MODE] ?: "dark" }
    }
    
    suspend fun setAccentColor(color: String) {
        // Salva in DataStore (asincrono, per il Flow)
        dataStore.edit { it[ACCENT_COLOR] = color }
        // Salva anche in SharedPreferences (sincrono, per il caricamento immediato all'avvio)
        syncPrefs.edit().putString(SYNC_ACCENT_COLOR_KEY, color).apply()
    }
    
    /**
     * Carica l'accent color in modo SINCRONO da SharedPreferences.
     * Da usare in Application.onCreate() per applicare il colore immediatamente all'avvio.
     */
    fun getAccentColorSync(): String {
        val start = System.currentTimeMillis()
        val color = syncPrefs.getString(SYNC_ACCENT_COLOR_KEY, "violet") ?: "violet"
        android.util.Log.d("WaveStreamDebug", "getAccentColorSync took ${System.currentTimeMillis() - start}ms (SharedPreferences)")
        return color
    }
    
    suspend fun getAccentColor(): String {
        return dataStore.data.first()[ACCENT_COLOR] ?: "violet"
    }
    
    fun getAccentColorFlow(): Flow<String> {
        return dataStore.data.map { it[ACCENT_COLOR] ?: "violet" }
    }
    
    // Audio/Subtitle
    suspend fun setDefaultAudioLanguage(language: String) {
        dataStore.edit { it[DEFAULT_AUDIO_LANGUAGE] = language }
    }
    
    fun getDefaultAudioLanguageFlow(): Flow<String> {
        return dataStore.data.map { it[DEFAULT_AUDIO_LANGUAGE] ?: "ita" }
    }
    
    suspend fun setDefaultSubtitleLanguage(language: String) {
        dataStore.edit { it[DEFAULT_SUBTITLE_LANGUAGE] = language }
    }
    
    fun getDefaultSubtitleLanguageFlow(): Flow<String> {
        return dataStore.data.map { it[DEFAULT_SUBTITLE_LANGUAGE] ?: "it" }
    }
    
    suspend fun setSubtitlesEnabled(enabled: Boolean) {
        dataStore.edit { it[SUBTITLES_ENABLED] = enabled }
    }
    
    fun getSubtitlesEnabledFlow(): Flow<Boolean> {
        return dataStore.data.map { it[SUBTITLES_ENABLED] ?: false }
    }
    

    
    suspend fun setAutoPlayNext(enabled: Boolean) {
        dataStore.edit { it[AUTO_PLAY_NEXT] = enabled }
    }
    
    fun getAutoPlayNextFlow(): Flow<Boolean> {
        return dataStore.data.map { it[AUTO_PLAY_NEXT] ?: true }
    }

    /**
     * Rilevamento automatico dei titoli di coda (lettura frame, nessuna IA).
     * Se attivo, l'overlay "Prossimo episodio" compare all'inizio dei credits
     * invece che negli ultimi 10 secondi del file.
     */
    suspend fun setCreditsDetectionEnabled(enabled: Boolean) {
        dataStore.edit { it[CREDITS_DETECTION_ENABLED] = enabled }
    }

    suspend fun getCreditsDetectionEnabled(): Boolean {
        return dataStore.data.first()[CREDITS_DETECTION_ENABLED] ?: true
    }

    fun getCreditsDetectionEnabledFlow(): Flow<Boolean> {
        return dataStore.data.map { it[CREDITS_DETECTION_ENABLED] ?: true }
    }

    /** Overlay di debug con le metriche del rilevamento titoli di coda. */
    suspend fun setCreditsDebugEnabled(enabled: Boolean) {
        dataStore.edit { it[CREDITS_DETECTION_DEBUG] = enabled }
    }

    suspend fun getCreditsDebugEnabled(): Boolean {
        return dataStore.data.first()[CREDITS_DETECTION_DEBUG] ?: false
    }

    fun getCreditsDebugEnabledFlow(): Flow<Boolean> {
        return dataStore.data.map { it[CREDITS_DETECTION_DEBUG] ?: false }
    }

    /**
     * Fase 2/4: analisi audio (RMS/VAD/spettro e fingerprint delle sigle).
     * Disattivabile perché su alcuni device l'audio tap può ridurre le ottimizzazioni
     * audio di sistema: la detection video e i marker restano comunque attivi.
     */
    suspend fun setCreditsAudioEnabled(enabled: Boolean) {
        dataStore.edit { it[CREDITS_AUDIO_ENABLED] = enabled }
    }

    suspend fun getCreditsAudioEnabled(): Boolean {
        return dataStore.data.first()[CREDITS_AUDIO_ENABLED] ?: true
    }

    fun getCreditsAudioEnabledFlow(): Flow<Boolean> {
        return dataStore.data.map { it[CREDITS_AUDIO_ENABLED] ?: true }
    }

    /**
     * IntroDB (introdb.app): database comunitario di marker sigla/recap/titoli di coda.
     * Letture anonime e gratuite. Se attivo, i marker vengono cercati anche online
     * (con cache locale) prima di ricadere sulla stima per serie e sul rilevamento video.
     */
    suspend fun setIntroDbEnabled(enabled: Boolean) {
        dataStore.edit { it[INTRODB_ENABLED] = enabled }
    }

    suspend fun getIntroDbEnabled(): Boolean {
        return dataStore.data.first()[INTRODB_ENABLED] ?: true
    }

    fun getIntroDbEnabledFlow(): Flow<Boolean> {
        return dataStore.data.map { it[INTRODB_ENABLED] ?: true }
    }
    
    suspend fun setYoutubePlayerPackage(packageName: String?) {
        dataStore.edit { preferences ->
            if (packageName != null) {
                preferences[YOUTUBE_PLAYER_PACKAGE] = packageName
            } else {
                preferences.remove(YOUTUBE_PLAYER_PACKAGE)
            }
        }
    }
    
    suspend fun getYoutubePlayerPackage(): String? {
        return dataStore.data.first()[YOUTUBE_PLAYER_PACKAGE]
    }
    
    fun getYoutubePlayerPackageFlow(): Flow<String?> {
        return dataStore.data.map { it[YOUTUBE_PLAYER_PACKAGE] }
    }
    
    suspend fun setResumeThresholdPercent(percent: Int) {
        dataStore.edit { it[RESUME_THRESHOLD_PERCENT] = percent }
    }
    
    fun getResumeThresholdPercentFlow(): Flow<Int> {
        return dataStore.data.map { it[RESUME_THRESHOLD_PERCENT] ?: 5 } // 5% from start
    }
    
    // Seek amounts (in seconds)
    suspend fun setSeekForwardSeconds(seconds: Int) {
        dataStore.edit { it[SEEK_FORWARD_SECONDS] = seconds.coerceIn(5, 60) }
    }
    
    suspend fun getSeekForwardSeconds(): Int {
        return dataStore.data.first()[SEEK_FORWARD_SECONDS] ?: 10 // Default 10s
    }
    
    fun getSeekForwardSecondsFlow(): Flow<Int> {
        return dataStore.data.map { it[SEEK_FORWARD_SECONDS] ?: 10 }
    }
    
    suspend fun setSeekBackwardSeconds(seconds: Int) {
        dataStore.edit { it[SEEK_BACKWARD_SECONDS] = seconds.coerceIn(5, 60) }
    }
    
    suspend fun getSeekBackwardSeconds(): Int {
        return dataStore.data.first()[SEEK_BACKWARD_SECONDS] ?: 10 // Default 10s
    }
    
    fun getSeekBackwardSecondsFlow(): Flow<Int> {
        return dataStore.data.map { it[SEEK_BACKWARD_SECONDS] ?: 10 }
    }
    
    // Player Volume Level (0-200, default 100 = 100%; >100% attiva boost DSP soft-limited)
    suspend fun setPlayerVolumeLevel(level: Int) {
        dataStore.edit { it[PLAYER_VOLUME_LEVEL] = level.coerceIn(0, WaveAudioConfig.MAX_VOLUME_PERCENT) }
    }
    
    suspend fun getPlayerVolumeLevel(): Int {
        return (dataStore.data.first()[PLAYER_VOLUME_LEVEL] ?: 100)
            .coerceIn(0, WaveAudioConfig.MAX_VOLUME_PERCENT)
    }
    
    fun getPlayerVolumeLevelFlow(): Flow<Int> {
        return dataStore.data.map {
            (it[PLAYER_VOLUME_LEVEL] ?: 100).coerceIn(0, WaveAudioConfig.MAX_VOLUME_PERCENT)
        }
    }

    suspend fun getWaveAudioConfig(): WaveAudioConfig {
        val prefs = dataStore.data.first()
        return WaveAudioConfig(
            volumePercent = (prefs[PLAYER_VOLUME_LEVEL] ?: 100),
            preset = AudioPreset.fromName(prefs[PLAYER_AUDIO_PRESET]),
            outputMode = AudioOutputMode.fromName(prefs[PLAYER_AUDIO_OUTPUT_MODE]),
            audioDelayMs = prefs[PLAYER_AUDIO_DELAY_MS] ?: 0
        ).normalized()
    }

    suspend fun saveWaveAudioConfig(config: WaveAudioConfig) {
        val normalized = config.normalized()
        dataStore.edit { prefs ->
            prefs[PLAYER_VOLUME_LEVEL] = normalized.volumePercent
            prefs[PLAYER_AUDIO_PRESET] = normalized.preset.name
            prefs[PLAYER_AUDIO_OUTPUT_MODE] = normalized.outputMode.name
            prefs[PLAYER_AUDIO_DELAY_MS] = normalized.audioDelayMs
        }
    }

    suspend fun getWaveVideoConfig(): WaveVideoConfig {
        val prefs = dataStore.data.first()
        return WaveVideoConfig(
            backend = PlayerBackend.fromName(prefs[PLAYER_BACKEND]),
            afrMode = AfrMode.fromName(prefs[PLAYER_AFR_MODE]),
            bufferProfile = BufferProfile.fromName(prefs[PLAYER_BUFFER_PROFILE]),
            decoderMode = VideoDecoderMode.fromName(prefs[PLAYER_VIDEO_DECODER_MODE]),
            resizeMode = VideoResizeMode.fromName(prefs[PLAYER_RESIZE_MODE]),
            statsForNerdsEnabled = prefs[PLAYER_STATS_FOR_NERDS] ?: false
        )
    }

    suspend fun saveWaveVideoConfig(config: WaveVideoConfig) {
        dataStore.edit { prefs ->
            prefs[PLAYER_BACKEND] = config.backend.name
            prefs[PLAYER_AFR_MODE] = config.afrMode.name
            prefs[PLAYER_BUFFER_PROFILE] = config.bufferProfile.name
            prefs[PLAYER_VIDEO_DECODER_MODE] = config.decoderMode.name
            prefs[PLAYER_RESIZE_MODE] = config.resizeMode.name
            prefs[PLAYER_STATS_FOR_NERDS] = config.statsForNerdsEnabled
        }
    }

    suspend fun getWaveSubtitleConfig(): WaveSubtitleConfig {
        val prefs = dataStore.data.first()
        return WaveSubtitleConfig(
            textSize = SubtitleTextSize.fromName(prefs[PLAYER_SUBTITLE_SIZE]),
            stylePreset = SubtitleStylePreset.fromName(prefs[PLAYER_SUBTITLE_STYLE]),
            position = SubtitlePosition.fromName(prefs[PLAYER_SUBTITLE_POSITION])
        )
    }

    suspend fun saveWaveSubtitleConfig(config: WaveSubtitleConfig) {
        dataStore.edit { prefs ->
            prefs[PLAYER_SUBTITLE_SIZE] = config.textSize.name
            prefs[PLAYER_SUBTITLE_STYLE] = config.stylePreset.name
            prefs[PLAYER_SUBTITLE_POSITION] = config.position.name
        }
    }
    
    // EPG settings
    suspend fun setEpgAutoUpdate(enabled: Boolean) {
        dataStore.edit { it[EPG_AUTO_UPDATE] = enabled }
    }
    
    fun getEpgAutoUpdateFlow(): Flow<Boolean> {
        return dataStore.data.map { it[EPG_AUTO_UPDATE] ?: true }
    }
    
    suspend fun setEpgUpdateIntervalHours(hours: Int) {
        dataStore.edit { it[EPG_UPDATE_INTERVAL_HOURS] = hours }
    }
    
    fun getEpgUpdateIntervalHoursFlow(): Flow<Int> {
        return dataStore.data.map { it[EPG_UPDATE_INTERVAL_HOURS] ?: 12 }
    }
    
    // Download settings
    suspend fun setDownloadWifiOnly(wifiOnly: Boolean) {
        dataStore.edit { it[DOWNLOAD_WIFI_ONLY] = wifiOnly }
    }
    
    fun getDownloadWifiOnlyFlow(): Flow<Boolean> {
        return dataStore.data.map { it[DOWNLOAD_WIFI_ONLY] ?: true }
    }
    
    suspend fun setMaxConcurrentDownloads(max: Int) {
        dataStore.edit { it[MAX_CONCURRENT_DOWNLOADS] = max }
    }
    
    fun getMaxConcurrentDownloadsFlow(): Flow<Int> {
        return dataStore.data.map { it[MAX_CONCURRENT_DOWNLOADS] ?: 2 }
    }
    
    // Playlist sync settings
    suspend fun setPlaylistAutoUpdate(enabled: Boolean) {
        dataStore.edit { it[PLAYLIST_AUTO_UPDATE] = enabled }
    }
    
    fun getPlaylistAutoUpdateFlow(): Flow<Boolean> {
        return dataStore.data.map { it[PLAYLIST_AUTO_UPDATE] ?: true }
    }
    
    suspend fun getPlaylistAutoUpdate(): Boolean {
        return dataStore.data.first()[PLAYLIST_AUTO_UPDATE] ?: true
    }
    
    suspend fun setPlaylistUpdateIntervalHours(hours: Int) {
        dataStore.edit { it[PLAYLIST_UPDATE_INTERVAL_HOURS] = hours }
    }
    
    fun getPlaylistUpdateIntervalHoursFlow(): Flow<Int> {
        return dataStore.data.map { it[PLAYLIST_UPDATE_INTERVAL_HOURS] ?: 24 }  // Default: 24 hours
    }
    
    suspend fun getPlaylistUpdateIntervalHours(): Int {
        return dataStore.data.first()[PLAYLIST_UPDATE_INTERVAL_HOURS] ?: 24  // Default: 24 hours
    }
    
    suspend fun getEpgUpdateIntervalHours(): Int {
        return dataStore.data.first()[EPG_UPDATE_INTERVAL_HOURS] ?: 12
    }
    
    // Auto-start profile settings
    suspend fun setAutoStartMode(mode: String) {
        dataStore.edit { it[AUTO_START_MODE] = mode }
    }
    
    suspend fun getAutoStartMode(): String {
        return dataStore.data.first()[AUTO_START_MODE] ?: "none"
    }
    
    fun getAutoStartModeFlow(): Flow<String> {
        return dataStore.data.map { it[AUTO_START_MODE] ?: "none" }
    }
    
    suspend fun setAutoStartProfileId(profileId: Long) {
        dataStore.edit { it[AUTO_START_PROFILE_ID] = profileId }
    }
    
    suspend fun getAutoStartProfileId(): Long? {
        return dataStore.data.first()[AUTO_START_PROFILE_ID]
    }
    
    // Setup
    suspend fun setSetupComplete(complete: Boolean) {
        dataStore.edit { it[SETUP_COMPLETE] = complete }
    }
    
    suspend fun isSetupComplete(): Boolean {
        return dataStore.data.first()[SETUP_COMPLETE] ?: false
    }

    // Unificazione film (doppioni/versioni)
    suspend fun isMoviesUnifiedV1(): Boolean {
        return dataStore.data.first()[MOVIES_UNIFIED_V1] ?: false
    }

    suspend fun setMoviesUnifiedV1(done: Boolean) {
        dataStore.edit { it[MOVIES_UNIFIED_V1] = done }
    }

    suspend fun isMoviesUnifiedV2(): Boolean {
        return dataStore.data.first()[MOVIES_UNIFIED_V2] ?: false
    }

    suspend fun setMoviesUnifiedV2(done: Boolean) {
        dataStore.edit { it[MOVIES_UNIFIED_V2] = done }
    }

    suspend fun isMovieNamesNormalizedV1(): Boolean {
        return dataStore.data.first()[MOVIE_NAMES_NORMALIZED_V1] ?: false
    }

    suspend fun setMovieNamesNormalizedV1(done: Boolean) {
        dataStore.edit { it[MOVIE_NAMES_NORMALIZED_V1] = done }
    }

    // Pulizia dei marcatori di doppione nei titoli (una-tantum)
    suspend fun isMovieTitlesCleanedV1(): Boolean {
        return dataStore.data.first()[MOVIE_TITLES_CLEANED_V1] ?: false
    }

    suspend fun setMovieTitlesCleanedV1(done: Boolean) {
        dataStore.edit { it[MOVIE_TITLES_CLEANED_V1] = done }
    }
    
    // OMDb API Key (for IMDB ratings) (cifrata)
    suspend fun setOmdbApiKey(apiKey: String) {
        encryptedPrefs.edit().putString(ENCRYPTED_OMDB_KEY, apiKey).apply()
    }

    suspend fun getOmdbApiKey(): String? {
        return encryptedPrefs.getString(ENCRYPTED_OMDB_KEY, null)
    }
    
    // Clear all preferences
    suspend fun clearAll() {
        dataStore.edit { it.clear() }
    }
    
    // Additional getters for BackupRepository
    suspend fun getAutoPlayNext(): Boolean {
        return dataStore.data.first()[AUTO_PLAY_NEXT] ?: true
    }
    
    suspend fun getSubtitleLanguage(): String {
        return dataStore.data.first()[DEFAULT_SUBTITLE_LANGUAGE] ?: "it"
    }
    
    suspend fun setSubtitleLanguage(language: String) {
        dataStore.edit { it[DEFAULT_SUBTITLE_LANGUAGE] = language }
    }
    
    // Startup Screen
    suspend fun setStartupScreen(screen: String) {
        dataStore.edit { it[STARTUP_SCREEN] = screen }
    }
    
    suspend fun getStartupScreen(): String {
        return dataStore.data.first()[STARTUP_SCREEN] ?: "movies"
    }
    
    fun getStartupScreenFlow(): Flow<String> {
        return dataStore.data.map { it[STARTUP_SCREEN] ?: "movies" }
    }
    
    // TMDB Cache
    suspend fun setTmdbLastUpdate(timestamp: Long) {
        dataStore.edit { it[TMDB_LAST_UPDATE] = timestamp }
    }
    
    suspend fun getTmdbLastUpdate(): Long {
        return dataStore.data.first()[TMDB_LAST_UPDATE] ?: 0L
    }
    
    suspend fun setTmdbPopularLastUpdate(timestamp: Long) {
        dataStore.edit { it[TMDB_POPULAR_LAST_UPDATE] = timestamp }
    }

    suspend fun getTmdbPopularLastUpdate(): Long {
        return dataStore.data.first()[TMDB_POPULAR_LAST_UPDATE] ?: 0L
    }
    

    
    // Skip Intro
    suspend fun setSkipIntroEnabled(enabled: Boolean) {
        dataStore.edit { it[SKIP_INTRO_ENABLED] = enabled }
    }
    
    // Default ON: senza voce in Impostazioni l'auto-skip deve funzionare appena installato.
    suspend fun getSkipIntroEnabled(): Boolean {
        return dataStore.data.first()[SKIP_INTRO_ENABLED] ?: true
    }
    
    fun getSkipIntroEnabledFlow(): Flow<Boolean> {
        return dataStore.data.map { it[SKIP_INTRO_ENABLED] ?: true }
    }

    // ---------------------------------------------------------------------
    // Banner "aggiornamento disponibile" all'avvio
    // ---------------------------------------------------------------------

    /**
     * versionCode per cui l'utente ha scelto "Non ora" sul banner di aggiornamento.
     * 0 = nessuna scelta salvata (banner visibile). Quando esce una versione nuova il
     * versionCode cambia e il banner torna a comparire da solo.
     */
    suspend fun getUpdateBannerDismissedVersion(): Int {
        return dataStore.data.first()[UPDATE_BANNER_DISMISSED_VERSION] ?: 0
    }

    suspend fun setUpdateBannerDismissedVersion(versionCode: Int) {
        dataStore.edit { it[UPDATE_BANNER_DISMISSED_VERSION] = versionCode }
    }
    
    // Live Layout Mode (Grid or Timeline)
    suspend fun setLiveLayoutMode(mode: String) {
        dataStore.edit { it[LIVE_LAYOUT_MODE] = mode }
    }
    
    suspend fun getLiveLayoutMode(): String {
        return dataStore.data.first()[LIVE_LAYOUT_MODE] ?: "grid"
    }
    
    fun getLiveLayoutModeFlow(): Flow<String> {
        return dataStore.data.map { it[LIVE_LAYOUT_MODE] ?: "grid" }
    }
    
    // EPG Update Mode (manual or automatic)
    suspend fun setEpgUpdateMode(mode: String) {
        dataStore.edit { it[EPG_UPDATE_MODE] = mode }
    }
    
    suspend fun getEpgUpdateMode(): String {
        return dataStore.data.first()[EPG_UPDATE_MODE] ?: "manual"
    }
    
    // EPG Update Interval (startup, 3h, 6h, 12h, 24h, 3d, weekly)
    suspend fun setEpgUpdateInterval(interval: String) {
        // Save the string value
        dataStore.edit { it[EPG_UPDATE_INTERVAL] = interval }
        
        // Also save as hours for SyncWorker compatibility
        val hours = when (interval) {
            "startup" -> 0
            "3h" -> 3
            "6h" -> 6
            "12h" -> 12
            "24h" -> 24
            "3d" -> 72
            "weekly" -> 168
            else -> 24  // Default to 24 hours
        }
        dataStore.edit { it[EPG_UPDATE_INTERVAL_HOURS] = hours }
    }
    
    suspend fun getEpgUpdateInterval(): String {
        return dataStore.data.first()[EPG_UPDATE_INTERVAL] ?: "startup"
    }
    
    // EPG Last Update timestamp
    suspend fun setEpgLastUpdate(timestamp: Long) {
        dataStore.edit { it[EPG_LAST_UPDATE] = timestamp }
    }
    
    suspend fun getEpgLastUpdate(): Long {
        return dataStore.data.first()[EPG_LAST_UPDATE] ?: 0L
    }
    
    fun getEpgLastUpdateFlow(): Flow<Long> {
        return dataStore.data.map { it[EPG_LAST_UPDATE] ?: 0L }
    }
    
    // EPG Timezone
    suspend fun setEpgTimezone(timezone: String) {
        dataStore.edit { it[EPG_TIMEZONE] = timezone }
    }
    
    suspend fun getEpgTimezone(): String {
        return dataStore.data.first()[EPG_TIMEZONE] ?: "auto"
    }
    
    // Playlist Update Mode (manual or auto)
    suspend fun setPlaylistUpdateMode(mode: String) {
        dataStore.edit { 
            it[PLAYLIST_AUTO_UPDATE] = (mode == "auto")
        }
    }
    
    suspend fun getPlaylistUpdateMode(): String {
        val auto = dataStore.data.first()[PLAYLIST_AUTO_UPDATE] ?: false
        return if (auto) "auto" else "manual"
    }
    
    // Playlist Update Interval (startup, 6h, 12h, 24h, 3d, weekly)
    suspend fun setPlaylistUpdateInterval(interval: String) {
        val hours = when (interval) {
            "startup" -> 0
            "6h" -> 6
            "12h" -> 12
            "24h" -> 24
            "3d" -> 72
            "weekly" -> 168
            else -> 24
        }
        dataStore.edit { it[PLAYLIST_UPDATE_INTERVAL_HOURS] = hours }
    }
    
    suspend fun getPlaylistUpdateInterval(): String {
        val hours = dataStore.data.first()[PLAYLIST_UPDATE_INTERVAL_HOURS] ?: 24
        return when (hours) {
            0 -> "startup"
            6 -> "6h"
            12 -> "12h"
            24 -> "24h"
            72 -> "3d"
            168 -> "weekly"
            else -> "24h"
        }
    }

    // Onboarding flags
    suspend fun setWelcomeShown(shown: Boolean) {
        dataStore.edit { it[WELCOME_SHOWN] = shown }
    }

    suspend fun isWelcomeShown(): Boolean {
        return dataStore.data.first()[WELCOME_SHOWN] ?: false
    }

    suspend fun setTermsAccepted(accepted: Boolean) {
        dataStore.edit { it[TERMS_ACCEPTED] = accepted }
    }

    suspend fun isTermsAccepted(): Boolean {
        return dataStore.data.first()[TERMS_ACCEPTED] ?: false
    }

    // In-app VPN (WireGuard)
    suspend fun setVpnConfig(config: String) {
        dataStore.edit { it[VPN_CONFIG] = config }
    }

    suspend fun getVpnConfig(): String {
        return dataStore.data.first()[VPN_CONFIG] ?: ""
    }

    /** Aggiunge una config al pool (ogni config = un server). */
    suspend fun addVpnConfig(config: String) {
        dataStore.edit {
            val current = it[VPN_CONFIGS] ?: emptySet()
            it[VPN_CONFIGS] = current + config
        }
    }

    /** Rimuove una config dal pool. */
    suspend fun removeVpnConfig(config: String) {
        dataStore.edit {
            val current = it[VPN_CONFIGS] ?: emptySet()
            it[VPN_CONFIGS] = current - config
        }
    }

    /** Pool di config; migra una sola volta dalla vecchia singola config. */
    suspend fun getVpnConfigs(): List<String> {
        val set = dataStore.data.first()[VPN_CONFIGS]
        if (!set.isNullOrEmpty()) return set.toList()
        val legacy = dataStore.data.first()[VPN_CONFIG]
        if (legacy.isNullOrBlank()) return emptyList()
        // migrazione una tantum: la legacy finisce nel pool così, se poi il pool
        // viene svuotato dalle eliminazioni, non ricompare più.
        dataStore.edit { it[VPN_CONFIGS] = setOf(legacy) }
        return listOf(legacy)
    }

    suspend fun setVpnStrategy(strategy: String) {
        dataStore.edit { it[VPN_STRATEGY] = strategy }
    }

    suspend fun getVpnStrategy(): String {
        return dataStore.data.first()[VPN_STRATEGY] ?: "random"
    }

    suspend fun setVpnAutoRotate(enabled: Boolean) {
        dataStore.edit { it[VPN_AUTO_ROTATE] = enabled }
    }

    suspend fun getVpnAutoRotate(): Boolean {
        return dataStore.data.first()[VPN_AUTO_ROTATE] ?: false
    }

    suspend fun setVpnRotateInterval(minutes: String) {
        dataStore.edit { it[VPN_ROTATE_INTERVAL] = minutes }
    }

    suspend fun getVpnRotateInterval(): String {
        return dataStore.data.first()[VPN_ROTATE_INTERVAL] ?: "60"
    }

    /** Avvio automatico della VPN all'avvio dell'app (dopo la scelta del profilo). */
    suspend fun setVpnAutoStart(enabled: Boolean) {
        dataStore.edit { it[VPN_AUTO_START] = enabled }
    }

    suspend fun getVpnAutoStart(): Boolean {
        return dataStore.data.first()[VPN_AUTO_START] ?: false
    }

    /** Fingerprint delle config VPN integrate già importate nel pool. */
    suspend fun getVpnBuiltinFingerprint(): String {
        return dataStore.data.first()[VPN_BUILTIN_FINGERPRINT] ?: ""
    }

    suspend fun setVpnBuiltinFingerprint(value: String) {
        dataStore.edit { it[VPN_BUILTIN_FINGERPRINT] = value }
    }
    
} // end of UserPreferences

