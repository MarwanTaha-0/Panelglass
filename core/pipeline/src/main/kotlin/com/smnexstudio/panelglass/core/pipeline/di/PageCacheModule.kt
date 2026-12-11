package com.smnexstudio.panelglass.core.pipeline.di

import android.content.Context
import com.smnexstudio.panelglass.core.data.cache.PatchCache
import com.smnexstudio.panelglass.core.data.cache.PrivatePatches
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Where the two page caches live.
 *
 * They are provided here rather than beside the rest of the app's stores because their folder's name is the pipeline's
 * version ([TranslationPipeline.PIPELINE_VERSION]). A cached page is keyed by that version, so a bump makes every page
 * written before it unreachable - and, in a folder that does not say which version wrote it, unremovable: the file name
 * is a hash of the key. [PatchCache.folder] puts the version in the name, and [PatchCache.sweepOldVersions] deletes what
 * a bump leaves behind at the next start.
 */
@Module
@InstallIn(SingletonComponent::class)
object PageCacheModule {

    @Provides @Singleton
    fun patchCache(@ApplicationContext ctx: Context): PatchCache =
        PatchCache(PatchCache.folder(ctx.cacheDir, PatchCache.SHARED_PREFIX, TranslationPipeline.PIPELINE_VERSION))

    /**
     * The private window's own patch store, in its own folder: closing the window deletes this folder whole, and the
     * app empties it again at every start, because a kill never runs the close. It carries the same version, so a bump
     * abandons it the same way.
     */
    @Provides @Singleton
    @PrivatePatches
    fun privatePatchCache(@ApplicationContext ctx: Context): PatchCache =
        PatchCache(PatchCache.folder(ctx.cacheDir, PatchCache.PRIVATE_PREFIX, TranslationPipeline.PIPELINE_VERSION))
}
