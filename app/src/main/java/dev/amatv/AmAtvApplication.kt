package dev.amatv

import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.LocaleList
import android.os.SystemClock
import android.util.Log
import androidx.core.app.LocaleManagerCompat
import dev.amatv.core.AccountStore
import dev.amatv.core.ContentStore
import dev.amatv.core.LibraryActions
import dev.amatv.core.LyricsStore
import dev.amatv.core.PlayHistoryStore
import dev.amatv.core.PlaybackStore
import dev.amatv.core.SettingsStore
import dev.amatv.core.SharedPreferencesPlayHistoryStorage
import dev.amatv.core.SharedPreferencesSettingsStorage
import dev.amatv.core.SharedPreferencesWelcomePreferences
import dev.amatv.core.WelcomePreferences
import dev.amatv.core.detectLowPerformanceHardware
import dev.amatv.core.lyricsLocalization
import dev.amatv.flyme.FolioFonts
import dev.amatv.i18n.AppText
import dev.amatv.integration.ContentCache
import dev.amatv.integration.LogRecorder
import dev.amatv.integration.MusicServices
import dev.amatv.integration.PlaybackPreferences
import dev.amatv.integration.FlymeVoiceDestination
import dev.amatv.integration.FlymeVoicePicker
import dev.amatv.integration.startFlymeVoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AmAtvApplication : Application() {
    lateinit var settingsStore: SettingsStore
    lateinit var welcomePreferences: WelcomePreferences
    lateinit var libraryActions: LibraryActions
    lateinit var lyricsStore: LyricsStore
    lateinit var accountStore: AccountStore
    lateinit var contentStore: ContentStore
    lateinit var playHistoryStore: PlayHistoryStore
    val musicServices by lazy { MusicServices(this) }
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val voiceDestination = MutableStateFlow<FlymeVoiceDestination?>(null)
    internal val voicePicker: FlymeVoicePicker by lazy { FlymeVoicePicker(applicationScope, play = { playbackStore.playTrack(it) }) }

    private fun openVoiceDestination(destination: FlymeVoiceDestination) {
        voiceDestination.value = destination
        startActivity(Intent(this, WindowHosts.currentActivityClass())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    /**
     * The player, for as long as the process lives. Created by the first window that opens (never in Gecko's
     * process); later windows, including a switch between full screen and the small window, use the same one.
     */
    val playbackStore by lazy {
        PlaybackStore(
            player = musicServices,
            sessions = PlaybackPreferences(this),
            accountStore = accountStore,
            settingsStore = settingsStore,
            lyricsStore = lyricsStore,
            libraryActions = libraryActions,
            coroutineScope = applicationScope,
            clock = SystemClock::elapsedRealtime,
            diagnostics = musicServices.playbackDiagnostics,
            playHistoryStore = playHistoryStore,
        ).also { store ->
            store.attach()
            if (BuildConfig.FLYME_NATIVE_MEDIA) {
                applicationScope.launch {
                    combine(
                        store.state.map { if (it.hasCurrentTrack) it.track else null }
                            .distinctUntilChangedBy { it?.lyricsIdentity() },
                        accountStore.state.map { it.isSignedIn }.distinctUntilChanged(),
                        settingsStore.state.map {
                            lyricsLocalization(it, resources.configuration.locales[0].toLanguageTag())
                        }.distinctUntilChanged(),
                    ) { track, signedIn, _ -> track to signedIn }
                        .collect { (track, signedIn) -> lyricsStore.setCurrentTrack(track, signedIn) }
                }
            }
            musicServices.startFlymeVoice(
                applicationScope,
                store, playHistoryStore, contentStore,
                settingsStore.state,
                navigate = ::openVoiceDestination,
                // Voice only ever adds; an already-liked song must not raise the "can't remove" notice.
                favorite = { if (libraryActions.state.value.current.isFavorite != true) libraryActions.toggleFavorite() },
                picker = voicePicker,
            )
        }
    }

    /** Creating the player registers the app with the car; play is asked for only if a song was playing at power-off. */
    internal fun startAfterBoot(done: () -> Unit) {
        applicationScope.launch {
            val wasPlaying = withContext(Dispatchers.IO) {
                PlaybackPreferences(this@AmAtvApplication).restoreCheckpointSession()?.wasPlaying == true
            }
            Log.i("AMATV-Boot", "started wasPlaying=$wasPlaying")
            val store = playbackStore
            if (wasPlaying) store.requestPlayback()
            done()
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppText.initialize(this)
        val contentCache = ContentCache.get(this)
        val isMainProcess = getProcessName() == packageName
        if (isMainProcess && BuildConfig.FLYME_AUTO) {
            applicationScope.launch(Dispatchers.Default) { FolioFonts.prewarm(resources) }
        }
        settingsStore = SettingsStore(
            storage = SharedPreferencesSettingsStorage(this),
            onCacheDiskChanged = { contentCache.setEnabled(it) },
            onCachePrefetchChanged = { contentCache.setPrefetch(it) },
            lowPerformanceHardware = isMainProcess && detectLowPerformanceHardware(this),
        )
        welcomePreferences = SharedPreferencesWelcomePreferences(this)
        playHistoryStore = PlayHistoryStore(
            storage = SharedPreferencesPlayHistoryStorage(this),
            coroutineScope = applicationScope,
        )
        libraryActions = LibraryActions(
            api = musicServices.api,
            coroutineScope = applicationScope,
        )
        lyricsStore = LyricsStore(
            source = musicServices,
            settingsStore = settingsStore,
            coroutineScope = applicationScope,
            appLanguageTagProvider = { resources.configuration.locales[0].toLanguageTag() },
        )
        accountStore = AccountStore(operations = musicServices)
        contentStore = ContentStore(
            operations = musicServices,
            coroutineScope = applicationScope,
        )
        if (isMainProcess) {
            if (BuildConfig.FLYME_AUTO) LogRecorder.start(this)
            val account = accountStore.state.value
            if (account.isSignedIn) {
                contentStore.startSignedInContent(account.connectionState, startupContentLanguageTag())
            }
        }
    }

    private fun startupContentLanguageTag(): String {
        val configuredLocales = resources.configuration.locales
        if (Build.VERSION.SDK_INT >= 33) return configuredLocales.toLanguageTags()

        // AppCompat applies the stored app locales ahead of the system locales in each activity.
        val appLocales = LocaleManagerCompat.getApplicationLocales(this)
        val locales = (List(appLocales.size()) { appLocales[it] } +
            List(configuredLocales.size()) { configuredLocales[it] }).distinct()
        return LocaleList(*locales.toTypedArray()).toLanguageTags()
    }
}
