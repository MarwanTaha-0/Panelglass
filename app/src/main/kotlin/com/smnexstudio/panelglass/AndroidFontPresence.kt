package com.smnexstudio.panelglass

import com.smnexstudio.panelglass.core.data.backup.FontPresence
import com.smnexstudio.panelglass.core.render.StudioFonts
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The catalogue and the font files it ships, which the data layer cannot see: a restored pick's family is known when the
 * catalogue has it, and here when the app can letter a page with it now.
 *
 * [StudioFonts.canLetter] is the same check the lettering path makes, so a family the renderer would refuse - a picker
 * preview, a file of the wrong size, a family the catalogue dropped - is never reported as here.
 */
@Singleton
class AndroidFontPresence @Inject constructor() : FontPresence {
    override fun known(id: String): Boolean = StudioFonts.find(id)?.let { it.id == id } == true

    override fun here(id: String): Boolean = StudioFonts.find(id)?.let { StudioFonts.canLetter(it) } == true

    override fun size(id: String): Long = StudioFonts.find(id)?.downloadSize ?: 0L
}

@Module
@InstallIn(SingletonComponent::class)
abstract class FontPresenceModule {
    @Binds
    abstract fun fontPresence(impl: AndroidFontPresence): FontPresence
}
