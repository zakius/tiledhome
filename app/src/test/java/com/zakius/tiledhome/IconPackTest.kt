package com.zakius.tiledhome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IconPackTest {
    @Test fun readsComponents() {
        assertEquals("com.app/com.app.Main", IconPack.activityName("ComponentInfo{com.app/com.app.Main}"))
        assertEquals("com.app/com.app.Main", IconPack.activityName("ComponentInfo{com.app/.Main}"))
        assertNull(IconPack.activityName(":BROWSER"))
        assertNull(IconPack.activityName("ComponentInfo{com.app}"))
    }
}
