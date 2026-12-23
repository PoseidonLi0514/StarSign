/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsCommandParserTest {
    @Test
    fun parsesValidAlwaysForceSignCommands() {
        assertEquals(
            SettingsDebugCommand.SetAlwaysForceSign(true),
            parseSettingsDebugCommand("alwaysForceSign true")
        )
        assertEquals(
            SettingsDebugCommand.SetAlwaysForceSign(false),
            parseSettingsDebugCommand("alwaysForceSign false")
        )
    }

    @Test
    fun rejectsInvalidOrUnknownCommands() {
        assertNull(parseSettingsDebugCommand(""))
        assertNull(parseSettingsDebugCommand("alwaysForceSign"))
        assertNull(parseSettingsDebugCommand("alwaysForceSign TRUE"))
        assertNull(parseSettingsDebugCommand("alwaysForceSign 1"))
        assertNull(parseSettingsDebugCommand("unknown true"))
    }
}
