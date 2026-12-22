package com.techgorb.iptv.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AppInfoTest {
    @Test fun showsThePackagedVersion() = assertEquals("Version 0.1.0", AppInfo.versionLabel("0.1.0"))

    @Test fun namesABuildWithoutAVersion() {
        assertEquals("Development build", AppInfo.versionLabel(null))
        assertEquals("Development build", AppInfo.versionLabel(" "))
    }
}
