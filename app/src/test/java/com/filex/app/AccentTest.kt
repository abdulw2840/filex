package com.filex.app

import com.filex.app.ui.theme.ACCENTS
import com.filex.app.ui.theme.MONO
import com.filex.app.ui.theme.accentColor
import com.filex.app.ui.theme.accentId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AccentTest {
    @Test fun colourAndIdFitTogether() {
        assertEquals("#0A0B0C", accentId(0xFF0A0B0C.toInt()))
        assertEquals(0xFF0A0B0C.toInt(), (accentColor("#0A0B0C")!!.value shr 32).toInt())
    }

    @Test fun damagedSettingIsNoColour() {
        listOf("", MONO, "#12345", "#GGGGGG", "red", "#12345678").forEach { assertNull(accentColor(it)) }
    }

    @Test fun everyPresetCanBeUsed() {
        assertEquals(ACCENTS.size, ACCENTS.map { it.id }.toSet().size)
        ACCENTS.filter { it.id.isNotEmpty() && it.id != MONO }.forEach { assertNotNull(it.name, accentColor(it.id)) }
    }
}
