package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.data.browser.BrowsingData
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Lets Settings clear the reader's browsing data without depending on the reader's module. */
@Module
@InstallIn(SingletonComponent::class)
abstract class BrowsingDataModule {
    @Binds
    abstract fun browsingData(data: WebBrowsingData): BrowsingData

    companion object {
        /**
         * The private window's profile delete, as a binding.
         *
         * [WebBrowsingData] takes it as a constructor parameter so a JVM test can watch the delete happen, and a Kotlin
         * default value is not something Dagger can supply: the parameter is part of the `@Inject` constructor whether
         * or not it has a default, so the graph needs a binding for it. This is the same default the parameter carries.
         */
        @Provides
        fun deletePrivateProfile(): () -> Boolean = { PrivateBrowserStores.deletePrivateProfile() }
    }
}
