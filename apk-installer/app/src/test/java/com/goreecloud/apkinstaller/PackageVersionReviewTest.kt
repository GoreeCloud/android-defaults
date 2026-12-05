package com.goreecloud.apkinstaller

import org.junit.Assert.assertEquals
import org.junit.Test

class PackageVersionReviewTest {
    @Test fun newer() = assertEquals(VersionRelationship.NEWER, comparePackageVersions(2L, 1L))
    @Test fun same() = assertEquals(VersionRelationship.SAME, comparePackageVersions(2L, 2L))
    @Test fun older() = assertEquals(VersionRelationship.OLDER, comparePackageVersions(1L, 2L))
    @Test fun hiddenOrUnknown() {
        assertEquals(VersionRelationship.UNAVAILABLE, comparePackageVersions(1L, null))
        assertEquals(VersionRelationship.UNAVAILABLE, comparePackageVersions(null, 1L))
    }
    @Test fun rejectsInvalidValues() {
        assertEquals(VersionRelationship.UNAVAILABLE, comparePackageVersions(-1L, 1L))
        assertEquals(VersionRelationship.UNAVAILABLE, comparePackageVersions(1L, -1L))
    }
    @Test fun usesFullWidthCodesWithoutSubtractionOverflow() {
        assertEquals(VersionRelationship.NEWER, comparePackageVersions(4294967296L, 4294967295L))
        assertEquals(VersionRelationship.OLDER, comparePackageVersions(0L, Long.MAX_VALUE))
        assertEquals(VersionRelationship.SAME, comparePackageVersions(Long.MAX_VALUE, Long.MAX_VALUE))
    }
}
