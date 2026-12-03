package io.github.zahakj.tandem.ui

import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.*
import org.junit.Test

class SettingHelpTest {
    @Test fun emphasisPreservesTheExactTextAndBoldsOnlyTheRequestedParagraph() {
        val warning = "By default, HTTP connections are disabled."
        val text = "Enter the IP / Web address.\n\n$warning"
        val styled = settingHelpText(text, warning)
        assertEquals(text, styled.text)
        val span = styled.spanStyles.single()
        assertEquals(text.indexOf(warning), span.start)
        assertEquals(text.length, span.end)
        assertEquals(FontWeight.Bold, span.item.fontWeight)
        assertTrue(settingHelpText(text, null).spanStyles.isEmpty())
    }
}
