package com.goreecloud.apkinstaller

import org.junit.Assert.*
import org.junit.Test

class PermissionReviewTest {
    @Test fun noRequestsFromSuccessfulQuery() {
        assertEquals(emptyList<String>(), permissionNames(null))
        assertEquals(emptyList<String>(), permissionNames(emptyArray()))
    }

    @Test fun exactSortedDeduplicatedNames() {
        assertEquals(listOf("android.permission.CAMERA", "com.example.Custom_1"),
            permissionNames(arrayOf("com.example.Custom_1", "android.permission.CAMERA", "com.example.Custom_1")))
    }

    @Test fun rejectsMalformedNamesInsteadOfDroppingThem() {
        for (bad in listOf(null, "", "bad name", "bad..name", "a.\u202Eb", "a\n", "a".repeat(256))) {
            assertNull(permissionNames(arrayOf("android.permission.CAMERA", bad)))
        }
    }

    @Test fun boundedEntryCount() {
        assertNotNull(permissionNames(Array(512) { "p.$it" }))
        assertNull(permissionNames(Array(513) { "p.$it" }))
    }

    @Test fun changesUseExactCaseSensitiveIdentity() {
        val changes = comparePermissionRequests(listOf("a.b", "a.C"), listOf("a.b", "a.c"))!!
        assertEquals(listOf("a.C"), changes.added)
        assertEquals(listOf("a.c"), changes.removed)
    }

    @Test fun hiddenOrIncompleteSnapshotDoesNotInventChanges() {
        assertNull(comparePermissionRequests(listOf("a.b"), null))
        assertNull(comparePermissionRequests(null, listOf("a.b")))
    }

    @Test fun emptySnapshotIsNotAnUnavailableSnapshot() {
        assertEquals(PermissionChanges(listOf("a.b"), emptyList()),
            comparePermissionRequests(listOf("a.b"), emptyList()))
        assertEquals(PermissionChanges(emptyList(), listOf("a.b")),
            comparePermissionRequests(emptyList(), listOf("a.b")))
        assertEquals(PermissionChanges(emptyList(), emptyList()),
            comparePermissionRequests(emptyList(), emptyList()))
    }
}
