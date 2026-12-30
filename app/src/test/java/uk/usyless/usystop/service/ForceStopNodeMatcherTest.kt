package uk.usyless.usystop.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForceStopNodeMatcherTest {

    @Test
    fun forceStopLabelsMatchCaseInsensitively() {
        assertTrue(ForceStopNodeMatcher.isForceStopLabel("Force stop"))
        assertTrue(ForceStopNodeMatcher.isForceStopLabel("  FORCE STOP  "))
        assertTrue(ForceStopNodeMatcher.isForceStopLabel("Stop"))
        assertFalse(ForceStopNodeMatcher.isForceStopLabel("Archive"))
        assertFalse(ForceStopNodeMatcher.isForceStopLabel("Uninstall"))
        assertFalse(ForceStopNodeMatcher.isForceStopLabel("Disable"))
        assertFalse(ForceStopNodeMatcher.isForceStopLabel(null))
    }

    @Test
    fun confirmAndCancelLabelsMatchExpectedButtons() {
        assertTrue(ForceStopNodeMatcher.isConfirmLabel("Force stop"))
        assertTrue(ForceStopNodeMatcher.isConfirmLabel("OK"))
        assertFalse(ForceStopNodeMatcher.isConfirmLabel("Cancel"))
        assertTrue(ForceStopNodeMatcher.isCancelLabel("Cancel"))
        assertTrue(ForceStopNodeMatcher.isCancelLabel(" cancel "))
        assertFalse(ForceStopNodeMatcher.isCancelLabel("Force stop"))
    }

    @Test
    fun explicitForceStopIdsRecognized() {
        assertTrue(ForceStopNodeMatcher.isExplicitForceStopId("com.android.settings:id/bt_force_stop"))
        assertTrue(ForceStopNodeMatcher.isExplicitForceStopId("com.android.settings:id/force_stop"))
        assertFalse(ForceStopNodeMatcher.isExplicitForceStopId("com.android.settings:id/middle_button"))
    }

    @Test
    fun targetAppDisplayedRejectsStalePreviousAppAndAcceptsNewApp() {
        assertTrue(
            ForceStopNodeMatcher.isTargetAppDisplayed(
                displayedAppName = "Greggs",
                expectedLabel = "Greggs",
                previousDisplayedName = "Calculator",
                isFirstApp = false,
            ),
        )
        assertFalse(
            ForceStopNodeMatcher.isTargetAppDisplayed(
                displayedAppName = "Calculator",
                expectedLabel = "Greggs",
                previousDisplayedName = "Calculator",
                isFirstApp = false,
            ),
        )
        assertTrue(
            ForceStopNodeMatcher.isTargetAppDisplayed(
                displayedAppName = "Greggs UK",
                expectedLabel = "Greggs",
                previousDisplayedName = "Calculator",
                isFirstApp = false,
            ),
        )
        assertFalse(
            ForceStopNodeMatcher.isTargetAppDisplayed(
                displayedAppName = null,
                expectedLabel = "Greggs",
                previousDisplayedName = null,
                isFirstApp = true,
            ),
        )
    }

    @Test
    fun targetAppDisplayedRejectsLateRenderedTimedOutApp() {
        assertFalse(
            ForceStopNodeMatcher.isTargetAppDisplayed(
                displayedAppName = "Spotify",
                expectedLabel = "Discord",
                previousDisplayedName = "Greggs",
                isFirstApp = false,
                excludedNames = setOf("Spotify"),
            ),
        )
        // Exact match for the actual target still succeeds even if previously excluded.
        assertTrue(
            ForceStopNodeMatcher.isTargetAppDisplayed(
                displayedAppName = "Discord",
                expectedLabel = "Discord",
                previousDisplayedName = "Greggs",
                isFirstApp = false,
                excludedNames = setOf("Spotify", "Discord"),
            ),
        )
    }

    @Test
    fun firstAppFallbackRejectsAlreadyOpenSettingsApp() {
        assertFalse(
            ForceStopNodeMatcher.isFirstAppFallbackAcceptable(
                displayedAppName = "Chrome",
                initialDisplayedName = "Chrome",
            ),
        )
        assertFalse(
            ForceStopNodeMatcher.isFirstAppFallbackAcceptable(
                displayedAppName = "  chrome  ",
                initialDisplayedName = "Chrome",
            ),
        )
        assertTrue(
            ForceStopNodeMatcher.isFirstAppFallbackAcceptable(
                displayedAppName = "Spotify",
                initialDisplayedName = "Chrome",
            ),
        )
        assertTrue(
            ForceStopNodeMatcher.isFirstAppFallbackAcceptable(
                displayedAppName = "Spotify",
                initialDisplayedName = null,
            ),
        )
        assertFalse(
            ForceStopNodeMatcher.isFirstAppFallbackAcceptable(
                displayedAppName = "   ",
                initialDisplayedName = null,
            ),
        )
    }
}
