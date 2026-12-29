package com.smnexstudio.panelglass

import android.content.Context
import com.smnexstudio.panelglass.core.data.backup.ExtraSettings
import com.smnexstudio.panelglass.core.data.prefs.NavigationAllowList
import com.smnexstudio.panelglass.core.ui.AppLocale
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The two settings a backup carries that the data layer cannot reach, wired where both layers are visible: the UI
 * language, which lives in its own preference file beside the resources it switches, and the hosts the reader may move
 * to by itself.
 *
 * Both are written back with the same rule the rest of the file follows: a value this version does not recognise is
 * ignored, so a file from a newer version restores what this one understands and nothing else.
 */
@Singleton
class AndroidExtraSettings @Inject constructor(@ApplicationContext private val context: Context) : ExtraSettings {

    override fun read(): Map<String, String> = buildMap {
        // The language travels; the hosts the reader may move to by itself do not. That list is a permission this phone
        // granted, like the folder grants a file only names - see [ExtraSettings.ALLOWED_HOSTS].
        put(ExtraSettings.APP_LANGUAGE, AppLocale.current(context))
    }

    override suspend fun write(values: Map<String, String>) {
        values[ExtraSettings.APP_LANGUAGE]?.let { AppLocale.remember(context, it) }
        values[ExtraSettings.ALLOWED_HOSTS]?.let { raw ->
            NavigationAllowList.onDisk(context).replace(raw.split('\n').filter { it.isNotBlank() }.toSet())
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ExtraSettingsModule {
    @Binds
    abstract fun extraSettings(impl: AndroidExtraSettings): ExtraSettings
}
