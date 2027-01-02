package com.filex.app

import com.filex.app.data.DockAction
import com.filex.app.data.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DockActionTest {
    @Test fun whatIsSavedComesBackInTheSameOrder() {
        val mine = listOf(DockAction.VAULT, DockAction.SHARE, DockAction.CHECKSUM)
        assertEquals(mine, DockAction.read(DockAction.write(mine)))
    }

    @Test fun nothingSavedIsTheStandardDock() = assertEquals(DockAction.STANDARD, DockAction.read(null))

    /** Emptied on purpose: that's a choice, the standard one must not come back by itself. */
    @Test fun anEmptyDockStaysEmpty() = assertTrue(DockAction.read(DockAction.write(emptyList())).isEmpty())

    @Test fun unknownAndRepeatedNamesAreLeftOut() =
        assertEquals(listOf(DockAction.SHARE, DockAction.TOOLS), DockAction.read("SHARE, TELEPORT,SHARE,,TOOLS"))

    @Test fun theDockIsInTheBackup() =
        assertEquals(mapOf("dock" to 'b', "dock_names" to 'b', "dock_actions" to 's'), SettingsRepository.BACKUP_TYPES.filterKeys { it.startsWith("dock") })
}
