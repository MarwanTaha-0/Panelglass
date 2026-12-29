package com.smnexstudio.panelglass.core.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.smnexstudio.panelglass.core.data.db.DatabaseGate
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.data.secure.BlobCrypto
import com.smnexstudio.panelglass.core.data.secure.KeyStoreBlobCrypto
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {

    /**
     * The library, and the one rule about it: no path in this app rebuilds it empty.
     *
     * There used to be a destructive fallback here, and then a narrowed one (versions 1 and 2 on the way in, any
     * downgrade on the way out). Both were the same mistake at different sizes: they answered "a file this build cannot
     * read" by deleting the library - every series, chapter, page and its lettering - and carrying on with an empty one.
     * A forgotten migration, an older APK installed over a newer build, or a version-2 file from years ago then cost the
     * user everything he had made, silently, on the first launch. And it was never only the rows: the page art is on
     * disk beside them, so `sweepOrphanFiles` deleted the pictures too once the rows were gone.
     *
     * The reasons it was there are real: a version number cannot promise a migration's SQL will run, and the paths this
     * build knows (the schemas committed under `core/data/schemas` and the tests that replay each one) say nothing about
     * a file from a newer build, or from version 1 or 2, which has no migration at all. So the case is handled where
     * it belongs instead: [DatabaseGate] asks SQLite what version the file is on before Room touches it, and
     * [com.smnexstudio.panelglass.core.data.db.DatabaseHealth] opens it
     * once and records the outcome. Until that answer is OK the app gets an in-memory database - every query answered
     * by an empty one that dies with the process - and the screens say what is wrong. The file on the phone is never
     * opened, written or rebuilt in that state, which is the whole point: it is the only copy of the library.
     */
    @Provides @Singleton
    fun db(@ApplicationContext ctx: Context): PanelglassDb {
        val file = DatabaseGate.fileIn(ctx)
        if (!DatabaseGate.mayOpen(DatabaseGate.stateOf(file))) {
            // Nothing of the user's is read or written while the real file cannot be read: an in-memory schema answers
            // every query so the app can start far enough to explain itself, and it is gone when the process is.
            return Room.inMemoryDatabaseBuilder(ctx, PanelglassDb::class.java).build()
        }
        return Room.databaseBuilder(ctx, PanelglassDb::class.java, DatabaseGate.NAME)
            .addMigrations(*PanelglassDb.MIGRATIONS)
            .build()
    }

    /**
     * The hosts the reader may navigate to by itself. One instance for the app is enough because the list is read and
     * written as it stands: the reader, the Sites list and Settings all act on the same answer, with no copy to go
     * stale in between.
     */
    @Provides @Singleton
    fun allowedHosts(@ApplicationContext ctx: Context): NavigationAllowList = NavigationAllowList.onDisk(ctx)

    @Provides @Singleton
    fun dataStore(@ApplicationContext ctx: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            // A settings file the platform cannot parse - a write cut short by a full disk is how that happens - used to
            // make every read throw: the flow behind Settings and every current() call, so the app opened on a crash no
            // screen could get out of, on every launch, until its data was cleared. The store's own handler answers it:
            // the unreadable file is replaced with an empty one and the app runs on the defaults, which is exactly what
            // a phone with no settings file has, and the next write lands.
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        ) { ctx.preferencesDataStoreFile("settings") }

    /** Hardware-backed AES/GCM for API keys; the interface exists so tests can substitute a plain cipher. */
    @Provides @Singleton
    fun blobCrypto(): BlobCrypto = KeyStoreBlobCrypto()

    @Provides @Singleton
    fun json(): Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
        explicitNulls = false
    }

    /** Single shared client for block list fetching and web requests. */
    @Provides @Singleton
    fun okHttp(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    @Provides @Singleton
    fun studioFiles(@ApplicationContext ctx: Context): com.smnexstudio.panelglass.core.data.studio.StudioFiles =
        com.smnexstudio.panelglass.core.data.studio.StudioFiles(java.io.File(ctx.filesDir, "studio"))
}
