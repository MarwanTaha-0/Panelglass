package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.data.browser.BrowsingData
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Lets Settings clear the reader's browsing data without depending on the reader's module. */
@Module
@InstallIn(SingletonComponent::class)
abstract class BrowsingDataModule {
    @Binds
    abstract fun browsingData(data: WebBrowsingData): BrowsingData
}
