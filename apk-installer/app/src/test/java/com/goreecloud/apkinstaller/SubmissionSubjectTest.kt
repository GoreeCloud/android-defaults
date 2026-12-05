package com.goreecloud.apkinstaller

import org.junit.Assert.*
import org.junit.Test

class SubmissionSubjectTest {
    @Test fun retainsRequestedIdentityAndFullVersionCode() {
        val subject = SubmissionSubject.from("com.example.app", "Example", "1.0", 4294967296L)!!
        assertEquals("com.example.app", subject.packageName)
        assertEquals("Example", subject.label)
        assertEquals("1.0", subject.version)
        assertEquals(4294967296L, subject.versionCode)
    }
    @Test fun sanitizesUntrustedPresentationFields() {
        val subject = SubmissionSubject.from("com.example.app", "Ex\u202Eample", "\n1.0\u0000", 1L)!!
        assertEquals("Example", subject.label)
        assertEquals("1.0", subject.version)
    }
    @Test fun fallbackForMissingMetadataDoesNotInventVersion() {
        val subject = SubmissionSubject.from("com.example.app", null, null, -1L)!!
        assertEquals("com.example.app", subject.label)
        assertEquals("Unknown", subject.version)
        assertNull(subject.versionCode)
    }
    @Test fun invalidIdentityProducesNoSubjectRatherThanGuessing() {
        for (id in listOf(null, "", "com..app", "com.example/evil", "com.example.\u202Eapp", "a".repeat(256))) {
            assertNull(SubmissionSubject.from(id, "Example", "1", 1L))
        }
    }
}
