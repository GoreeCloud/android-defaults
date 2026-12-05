package com.goreecloud.apkinstaller

import org.junit.Assert.*
import org.junit.Test

class PackageLabelTest {
    @Test fun missingAndBlankLabelsFallBackToPackageId() {
        assertEquals("com.example.app", safePackageLabel(null, "com.example.app"))
        assertEquals("com.example.app", safePackageLabel(" \u202E\u0000 ", "com.example.app"))
    }
    @Test fun stripsDirectionalControlsAndCollapsesWhitespace() {
        assertEquals("Example App", safePackageLabel("  Example\u202E\n\tApp\u2069  ", "fallback"))
    }
    @Test fun boundsLengthAndPreservesCodePoints() {
        val value = safePackageLabel("🚀".repeat(500), "fallback")
        assertEquals(120, value.codePointCount(0, value.length))
        assertEquals("🚀".repeat(120), value)
    }
    @Test fun boundsScanAndHandlesMalformedSurrogates() {
        assertEquals("fallback", safePackageLabel("\u200B".repeat(512) + "Late", "fallback"))
        assertEquals("Safe", safePackageLabel("S\uD800afe", "fallback"))
    }
}
