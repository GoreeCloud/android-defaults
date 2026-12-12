package com.goreecloud.apkinstaller

import org.junit.Assert.*
import org.junit.Test

class SplitSignerEvidenceTest {
    private val base = SplitIdentityEvidence("arbitrary.apk", CopyReceipt(100, "a".repeat(64)),
        SplitDescriptor("com.example.fixture", 42, null, SplitRole.BASE))
    private val feature = SplitIdentityEvidence("nested/other.apk", CopyReceipt(150, "b".repeat(64)),
        SplitDescriptor("com.example.fixture", 42, "feature", SplitRole.FEATURE))
    private val items = listOf(base, feature)
    private val cert = "c".repeat(64)
    private val proofs = items.map { SplitSignerEvidence(it.member, it.receipt, 35, listOf(cert)) }

    @Test fun exactEvidenceMatchesIndependentOfOrder() {
        val result = compareSplitSignerEvidence(items, proofs.reversed(), 35)
        assertEquals("com.example.fixture", result.graph.packageName)
        assertEquals(listOf("feature"), result.graph.featuresInDependencyOrder)
        assertEquals(cert, result.currentCertificate)
        assertEquals(35, result.checkedApi)
    }
    @Test fun refusesMissingExtraDuplicateAndForeignMemberEvidence() {
        for (invalid in listOf(proofs.take(1), proofs + proofs[0], listOf(proofs[0], proofs[0]),
            listOf(proofs[0], proofs[1].copy(member = "different.apk")))) {
            assertThrows(IllegalArgumentException::class.java) {
                compareSplitSignerEvidence(items, invalid, 35)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            compareSplitSignerEvidence(listOf(base, feature.copy(member = base.member)), proofs, 35)
        }
    }
    @Test fun refusesDifferentBytesSizeOrApi() {
        for (invalid in listOf(proofs[1].copy(receipt = feature.receipt.copy(sha256 = "d".repeat(64))),
            proofs[1].copy(receipt = feature.receipt.copy(size = 151)),
            proofs[1].copy(checkedApi = 28))) {
            assertThrows(IllegalArgumentException::class.java) {
                compareSplitSignerEvidence(items, listOf(proofs[0], invalid), 35)
            }
        }
    }
    @Test fun refusesMixedMalformedMissingAndMultipleSigners() {
        for (certs in listOf(listOf("d".repeat(64)), emptyList(), listOf(cert, cert),
            listOf("C".repeat(64)), listOf("bad"))) {
            assertThrows(IllegalArgumentException::class.java) {
                compareSplitSignerEvidence(items, listOf(proofs[0], proofs[1].copy(currentCertificates = certs)), 35)
            }
        }
    }
    @Test fun signerEqualityCannotOverrideIdentityMismatch() {
        assertThrows(IllegalArgumentException::class.java) {
            compareSplitSignerEvidence(listOf(base, feature.copy(descriptor = feature.descriptor.copy(versionCode = 43))), proofs, 35)
        }
    }
    @Test fun refusesDuplicateContentUnderDifferentIdentities() {
        val duplicate = feature.copy(receipt = base.receipt)
        assertThrows(IllegalArgumentException::class.java) {
            compareSplitSignerEvidence(listOf(base, duplicate),
                listOf(proofs[0], proofs[1].copy(receipt = base.receipt)), 35)
        }
    }
    @Test fun refusesExcessiveBytesAndInvalidApi() {
        val large = base.copy(receipt = base.receipt.copy(size = MAX_APK_BYTES))
        assertThrows(IllegalArgumentException::class.java) {
            compareSplitSignerEvidence(listOf(large, feature), listOf(proofs[0].copy(receipt = large.receipt), proofs[1]), 35)
        }
        for (api in listOf(25, 38)) assertThrows(IllegalArgumentException::class.java) {
            compareSplitSignerEvidence(items, proofs.map { it.copy(checkedApi = api) }, api)
        }
    }
}
