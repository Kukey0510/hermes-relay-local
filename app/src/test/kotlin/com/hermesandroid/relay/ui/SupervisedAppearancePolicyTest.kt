package com.hermesandroid.relay.ui

import androidx.compose.ui.graphics.luminance
import com.hermesandroid.relay.ui.theme.AppThemes
import com.hermesandroid.relay.data.SupervisedAppearance
import com.hermesandroid.relay.data.SupervisedModePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupervisedAppearancePolicyTest {
    private val policy = SupervisedModePolicy(
        enabled = true,
        pinnedProfileName = "willow",
        appearance = SupervisedAppearance(
            appThemeId = "rose",
            themePreference = "dark",
            showPet = false,
        ),
    )

    @Test fun `locked supervised root uses only its own theme`() {
        val resolved = resolveSupervisedTheme(policy, false, "midnight")

        assertEquals("rose", resolved.appThemeId)
        assertEquals("light", policy.appearance.normalized().themePreference)
        assertFalse(resolved.useGlobalCustomTheme)
    }

    @Test fun `parent access restores ordinary app theme`() {
        val resolved = resolveSupervisedTheme(policy, true, "midnight")

        assertEquals("midnight", resolved.appThemeId)
        assertTrue(AppThemes.byId(resolved.appThemeId).palette.background.luminance() > 0.5f)
        assertTrue(resolved.useGlobalCustomTheme)
    }

    @Test fun `pet visibility follows supervised policy only while locked`() {
        assertFalse(shouldShowPetInSupervisedMode(policy, false))
        assertTrue(shouldShowPetInSupervisedMode(policy, true))
        assertTrue(
            shouldShowPetInSupervisedMode(
                policy.copy(appearance = policy.appearance.copy(showPet = true)),
                false,
            ),
        )
    }

    @Test fun `enabled recovery policy stays on restricted appearance defaults`() {
        val recovery = SupervisedModePolicy(enabled = true)
        val resolved = resolveSupervisedTheme(recovery, false, "rose")

        assertEquals("hermes-relay", resolved.appThemeId)
        assertEquals("light", recovery.appearance.themePreference)
        assertFalse(resolved.useGlobalCustomTheme)
        assertFalse(shouldShowPetInSupervisedMode(recovery, false))
    }
}
