package dev.n2k02.chargewatt

import org.junit.Assert.*
import org.junit.Test

class WidgetAppearancePolicyTest {
    @Test fun defaultIsSystemButExplicitSelectionsStayUnchanged() {
        assertEquals("system",WidgetAppearancePolicy.selected(null))
        assertNull(WidgetAppearancePolicy.stored("system"))
        for (style in listOf("dark","transparent","compact")) {
            assertEquals(style,WidgetAppearancePolicy.selected(style))
            assertEquals(style,WidgetAppearancePolicy.stored(style))
        }
        assertEquals("dark",WidgetAppearancePolicy.selected("unknown"))
    }
    @Test fun darkSemanticColorsRemainAndLightUsesReadableTone() {
        assertEquals(0xFFFFB443.toInt(),WidgetAppearancePolicy.flowColor(true,true))
        assertEquals(0xFF5BF19C.toInt(),WidgetAppearancePolicy.flowColor(true,false))
        assertNotEquals(WidgetAppearancePolicy.flowColor(false,true),WidgetAppearancePolicy.flowColor(true,true))
        assertNotEquals(WidgetAppearancePolicy.flowColor(false,true),WidgetAppearancePolicy.flowColor(false,false))
    }
}
