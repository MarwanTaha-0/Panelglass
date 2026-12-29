package com.smnexstudio.panelglass

import com.smnexstudio.panelglass.core.data.backup.KeyBinding
import com.smnexstudio.panelglass.core.data.secure.SecureKeyStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The stored Custom AI keys, which the backup layer cannot reach.
 *
 * A key is a secret typed for one server and filed under an entry's id, and a backup carries the entries but never the
 * secrets. A restore that names an entry at another address therefore has to forget that entry's key: left in place, the
 * next translation would send it to a server that never had it, on the word of a file.
 */
@Singleton
class AndroidKeyBinding @Inject constructor(private val keys: SecureKeyStore) : KeyBinding {
    override suspend fun forget(ids: Collection<String>) {
        for (id in ids) keys.deleteCustom(id)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class KeyBindingModule {
    @Binds
    abstract fun keyBinding(impl: AndroidKeyBinding): KeyBinding
}
