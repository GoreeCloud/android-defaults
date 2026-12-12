package com.goreecloud.apkinstaller

import org.junit.Assert.*
import org.junit.Test

class FocusDiagnosticsTest {
    @Test fun recognizesOnlyKnownTitles() {
        assertEquals("notification-shade", FocusDiagnostics.dump("  mCurrentFocus=Window{ab12 u0 NotificationShade}"))
        assertEquals("anr", FocusDiagnostics.title("Application Not Responding"))
        assertEquals("installer", FocusDiagnostics.title("com.goreecloud.apkinstaller/.MainActivity"))
    }
    @Test fun rejectsConflictingOrMalformedFocus() {
        assertEquals("ambiguous", FocusDiagnostics.dump("mCurrentFocus=Window{ab u0 NotificationShade}\nmCurrentFocus=null"))
        assertEquals("none", FocusDiagnostics.dump("mCurrentFocus=null"))
        assertEquals("unavailable", FocusDiagnostics.dump("mCurrentFocus=Window{invalid}"))
        assertEquals("unavailable", FocusDiagnostics.dump(null))
        for (invalid in listOf(
            "mCurrentFocus=Window{zz u0 NotificationShade}",
            "mCurrentFocus=Window{ab ux NotificationShade}",
            "mCurrentFocus=Window{ab u NotificationShade}",
            "mCurrentFocus=Window{ab u0 NotificationShade}}",
            "mCurrentFocus=Window{ab u0 }",
            "mCurrentFocus=Window{ab u0 NotificationShade} trailing"
        )) assertEquals("unavailable", FocusDiagnostics.dump(invalid))
        assertEquals("installer", FocusDiagnostics.dump(
            "  mCurrentFocus=Window{AB12 u10 com.goreecloud.apkinstaller/.MainActivity}  "))

    }
    @Test fun neverReturnsUnknownPrivateText() {
        assertEquals("unknown", FocusDiagnostics.title("personal dialog content"))
        assertEquals("unknown", FocusDiagnostics.dump("mCurrentFocus=Window{aa u0 Private name}"))
        assertNull(FocusDiagnostics.label("unrecognized content"))
        assertEquals("redacted", FocusDiagnostics.title("x".repeat(161)))
        assertEquals("unavailable", FocusDiagnostics.dump("x".repeat(524289)))
    }
    @Test fun fixedDiagnosticLabelsOnly() {
        assertEquals("system-ui-anr", FocusDiagnostics.label("System UI isn't responding"))
        assertEquals("wait", FocusDiagnostics.label("Wait"))
        assertEquals("close-app", FocusDiagnostics.label("Close app"))
        assertNull(FocusDiagnostics.label("Wait for my private app"))
    }
}
