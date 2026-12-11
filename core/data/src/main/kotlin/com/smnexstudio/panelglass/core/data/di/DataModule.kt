package com.smnexstudio.panelglass.core.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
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
     * The library, and the one rule about it: an old file is only rebuilt when the app has no way to read it.
     *
     * `fallbackToDestructiveMigration(true)` rebuilt the whole database - every series, chapter, page and its lettering -
     * for any version without a migration at all, so a forgotten migration for the version just written silently emptied
     * the library on the first launch after an update. The two cases the fallback is really for are named instead:
     * versions 1 and 2 predate the Studio tables and nothing can migrate them, and a newer file from a later build
     * cannot be read by an older one. Every version from 3 up has a migration in [PanelglassDb.MIGRATIONS], and a gap
     * there now fails the open instead of deleting what the user made.
     */
    @Provides @Singleton
    fun db(@ApplicationContext ctx: Context): PanelglassDb =
        Room.databaseBuilder(ctx, PanelglassDb::class.java, "panelglass.db")
            .addMigrations(*PanelglassDb.MIGRATIONS)
            .fallbackToDestructiveMigrationFrom(true, 1, 2)
            .fallbackToDestructiveMigrationOnDowngrade(true)
            .build()

    @Provides @Singleton
    fun dataStore(@ApplicationContext ctx: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { ctx.preferencesDataStoreFile("settings") }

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

    @Provides @Singleton
    fun patchCache(@ApplicationContext ctx: Context): com.smnexstudio.panelglass.core.data.cache.PatchCache =
        com.smnexstudio.panelglass.core.data.cache.PatchCache(java.io.File(ctx.cacheDir, "patches"))

    /**
     * The private window's own patch store, in its own directory: closing the window deletes this directory whole, and
     * the app empties it again at every start, because a kill never runs the close.
     */
    @Provides @Singleton
    @com.smnexstudio.panelglass.core.data.cache.PrivatePatches
    fun privatePatchCache(@ApplicationContext ctx: Context): com.smnexstudio.panelglass.core.data.cache.PatchCache =
        com.smnexstudio.panelglass.core.data.cache.PatchCache(java.io.File(ctx.cacheDir, "patches-private"))
}
