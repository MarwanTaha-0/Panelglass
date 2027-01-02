# Test APIs this repository already uses

Every test-API name below appears in a test source file that is already in this repository: the compose-test
extensions and matchers, datastore, JUnit 4 and 5, Robolectric, the coroutine test dispatchers, and the Android test
provider. The list is extracted from the tree, not written from memory:

    find . -path ./build -prune -o -name "*.kt" -print | grep "/src/test/" > /tmp/testfiles.txt
    grep -rh "^import " $(cat /tmp/testfiles.txt) | sed 's/^import //' \
      | grep -E "^(androidx\.compose\.ui\.test|androidx\.datastore|org\.junit|org\.robolectric|kotlinx\.coroutines\.test|androidx\.test)" \
      | sed 's/ as .*//' | sort -u

A new test may use only what is on this list. A name that is not here is not available until it is checked against the
dependency the module actually resolves - `gradle/libs.versions.toml` and the module's `build.gradle.kts` - and added
to this file in the same commit. If it cannot be checked, the test is written another way rather than assuming it.

Names in this file are top-level declarations that need an import. Members of the compose rule (`onNode`, `onAllNodes`,
`setContent`, `waitForIdle`, `waitUntil`, `onNodeWithText` is an extension but `onNode` is not) are called on the rule
and are not imported - and `onRoot` is an extension, so it is imported and is on the list below.

## androidx.compose.ui.test
    androidx.compose.ui.test.SemanticsMatcher
    androidx.compose.ui.test.SemanticsNodeInteraction
    androidx.compose.ui.test.assertCountEquals
    androidx.compose.ui.test.assertHasClickAction
    androidx.compose.ui.test.assertHasNoClickAction
    androidx.compose.ui.test.assertHeightIsAtLeast
    androidx.compose.ui.test.assertIsDisplayed
    androidx.compose.ui.test.assertIsEnabled
    androidx.compose.ui.test.assertIsNotEnabled
    androidx.compose.ui.test.assertIsNotSelected
    androidx.compose.ui.test.assertIsSelected
    androidx.compose.ui.test.assertWidthIsEqualTo
    androidx.compose.ui.test.captureToImage
    androidx.compose.ui.test.click
    androidx.compose.ui.test.doubleClick
    androidx.compose.ui.test.getUnclippedBoundsInRoot
    androidx.compose.ui.test.hasAnyAncestor
    androidx.compose.ui.test.hasClickAction
    androidx.compose.ui.test.hasContentDescription
    androidx.compose.ui.test.hasScrollAction
    androidx.compose.ui.test.hasSetTextAction
    androidx.compose.ui.test.hasText
    androidx.compose.ui.test.isDialog
    androidx.compose.ui.test.isSelected
    androidx.compose.ui.test.isToggleable
    androidx.compose.ui.test.junit4.ComposeContentTestRule
    androidx.compose.ui.test.junit4.ComposeTestRule
    androidx.compose.ui.test.junit4.createAndroidComposeRule
    androidx.compose.ui.test.junit4.createComposeRule
    androidx.compose.ui.test.longClick
    androidx.compose.ui.test.onAllNodesWithContentDescription
    androidx.compose.ui.test.onAllNodesWithText
    androidx.compose.ui.test.onFirst
    androidx.compose.ui.test.onLast
    androidx.compose.ui.test.onNodeWithContentDescription
    androidx.compose.ui.test.onNodeWithTag
    androidx.compose.ui.test.onNodeWithText
    androidx.compose.ui.test.onRoot
    androidx.compose.ui.test.performClick
    androidx.compose.ui.test.performImeAction
    androidx.compose.ui.test.performScrollTo
    androidx.compose.ui.test.performScrollToNode
    androidx.compose.ui.test.performSemanticsAction
    androidx.compose.ui.test.performTextClearance
    androidx.compose.ui.test.performTextInput
    androidx.compose.ui.test.performTextReplacement
    androidx.compose.ui.test.performTouchInput
    androidx.compose.ui.test.pinch
    androidx.compose.ui.test.swipe
    androidx.compose.ui.test.swipeUp

## androidx.datastore / androidx.test
    androidx.datastore.core.DataStore
    androidx.datastore.preferences.core.PreferenceDataStoreFactory
    androidx.datastore.preferences.core.Preferences
    androidx.datastore.preferences.core.booleanPreferencesKey
    androidx.datastore.preferences.core.edit
    androidx.datastore.preferences.core.emptyPreferences
    androidx.datastore.preferences.core.intPreferencesKey
    androidx.datastore.preferences.core.mutablePreferencesOf
    androidx.datastore.preferences.core.stringPreferencesKey
    androidx.datastore.preferences.preferencesDataStoreFile
    androidx.test.core.app.ApplicationProvider

## kotlinx.coroutines.test
    kotlinx.coroutines.test.StandardTestDispatcher
    kotlinx.coroutines.test.TestCoroutineScheduler
    kotlinx.coroutines.test.UnconfinedTestDispatcher
    kotlinx.coroutines.test.advanceTimeBy
    kotlinx.coroutines.test.currentTime
    kotlinx.coroutines.test.resetMain
    kotlinx.coroutines.test.runCurrent
    kotlinx.coroutines.test.runTest
    kotlinx.coroutines.test.setMain

## org.junit / org.robolectric
    org.junit.After
    org.junit.Assert.assertArrayEquals
    org.junit.Assert.assertEquals
    org.junit.Assert.assertFalse
    org.junit.Assert.assertNotEquals
    org.junit.Assert.assertNotNull
    org.junit.Assert.assertNotSame
    org.junit.Assert.assertNull
    org.junit.Assert.assertSame
    org.junit.Assert.assertTrue
    org.junit.Assert.fail
    org.junit.Assume.assumeTrue
    org.junit.Before
    org.junit.Rule
    org.junit.Test
    org.junit.jupiter.api.AfterEach
    org.junit.jupiter.api.Assertions.assertArrayEquals
    org.junit.jupiter.api.Assertions.assertEquals
    org.junit.jupiter.api.Assertions.assertFalse
    org.junit.jupiter.api.Assertions.assertNotEquals
    org.junit.jupiter.api.Assertions.assertNotNull
    org.junit.jupiter.api.Assertions.assertNull
    org.junit.jupiter.api.Assertions.assertSame
    org.junit.jupiter.api.Assertions.assertThrows
    org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
    org.junit.jupiter.api.Assertions.assertTrue
    org.junit.jupiter.api.BeforeEach
    org.junit.jupiter.api.Test
    org.junit.jupiter.api.assertThrows
    org.junit.jupiter.api.function.Executable
    org.junit.jupiter.api.io.TempDir
    org.junit.rules.ExternalResource
    org.junit.rules.RuleChain
    org.junit.rules.TemporaryFolder
    org.junit.runner.RunWith
    org.robolectric.Robolectric
    org.robolectric.RobolectricTestRunner
    org.robolectric.RuntimeEnvironment
    org.robolectric.Shadows
    org.robolectric.Shadows.shadowOf
    org.robolectric.annotation.Config
    org.robolectric.annotation.GraphicsMode
    org.robolectric.annotation.LooperMode
    org.robolectric.shadows.ShadowAlertDialog
    org.robolectric.shadows.ShadowDialog
    org.robolectric.shadows.ShadowStatFs
