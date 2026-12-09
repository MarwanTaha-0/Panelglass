package com.smnexstudio.panelglass.feature.studio.source

import com.smnexstudio.panelglass.core.model.SaveFormat
import com.smnexstudio.panelglass.feature.studio.export.DirTargets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Where a batch's save comes from: no folder picked, a folder it may still write to, and a folder whose grant is gone.
 * The last one is the case that matters, because a grant can be revoked while a batch is running.
 */
class SaveDestinationTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun rig(): Pair<SaveDestination, DirTargets> {
        val targets = DirTargets().apply { dirs["content://mihon"] = tmp.newFolder("Mihon") }
        return SaveDestination(targets) to targets
    }

    @Test
    fun nothingIsPickedUntilAFolderIsChosen() {
        val (destination, _) = rig()
        assertEquals(SaveDestination.Ready.NotChosen, destination.ready(null, SaveFormat.FOLDER))
        assertEquals(SaveDestination.Ready.NotChosen, destination.ready("  ", SaveFormat.CBZ))
    }

    @Test
    fun aPickedFolderWithItsGrantStillGivesASave() {
        val (destination, targets) = rig()
        val ready = destination.ready("content://mihon", SaveFormat.CBZ)
        assertTrue(ready is SaveDestination.Ready.Ok)
        assertEquals(SaveFormat.CBZ, (ready as SaveDestination.Ready.Ok).format)
        assertEquals(targets.dirs["content://mihon"]!!.path, ready.save.local().removeSuffix("/local"))
    }

    @Test
    fun aFolderWhoseGrantIsGoneIsRefusedRatherThanWrittenTo() {
        val (destination, targets) = rig()
        targets.dirs.remove("content://mihon")
        assertEquals(SaveDestination.Ready.PermissionLost, destination.ready("content://mihon", SaveFormat.FOLDER))
    }

    @Test
    fun choosingAFolderKeepsTheGrantOnlyWhenTheSystemDoes() {
        val (destination, targets) = rig()
        assertTrue(destination.choose("content://mihon"))
        assertFalse(destination.choose("content://somewhere-else"))
        assertTrue(targets.dirs.containsKey("content://mihon"))
    }
}
