package com.goreecloud.apkinstaller

import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Evidence from a future independently qualified verifier, not a signature
 * verifier itself. Caller must bind this receipt to the exact bytes verified.
 * No trust, lineage, targeting, or installation authority is conveyed.
 */
internal data class SplitSignerEvidence(
    val member: String,
    val receipt: CopyReceipt,
    val checkedApi: Int,
    val currentCertificates: List<String>
)

internal data class SplitIdentityEvidence(
    val member: String,
    val receipt: CopyReceipt,
    val descriptor: SplitDescriptor
)

internal data class SplitSignerConsistency(
    val graph: SplitIdentityGraph,
    val checkedApi: Int,
    val currentCertificate: String
)

/**
 * Read identity from privately owned, immutable staged files. Rechecking bytes
 * detects ordinary changes, not a concurrent adversary swapping files mid-read.
 * No signature verification occurs here.
 */
internal fun inspectStagedSplitIdentities(staged: StagedSplitSet): List<SplitIdentityEvidence> {
    require(staged.candidates.size in 2..256)
    var total = 0L
    val sink = object : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }
    return staged.candidates.map { item ->
        require(item.receipt.size in 1..(MAX_APK_BYTES - total))
        total += item.receipt.size
        fun verifyBytes() {
            require(Files.isRegularFile(item.file.toPath(), LinkOption.NOFOLLOW_LINKS) &&
                item.file.length() == item.receipt.size) { "Staged file changed." }
            val observed = item.file.inputStream().use { copyBounded(it, sink, item.receipt.size) }
            require(observed == item.receipt) { "Staged content changed." }
        }
        verifyBytes()
        val descriptor = readSplitManifest(item.file)
        verifyBytes()
        SplitIdentityEvidence(item.member, item.receipt, descriptor)
    }
}

/** Pure comparison policy. Only a selected set and one exact current signer supported. */
internal fun compareSplitSignerEvidence(
    selected: List<SplitIdentityEvidence>,
    signerEvidence: List<SplitSignerEvidence>,
    checkedApi: Int
): SplitSignerConsistency {
    require(checkedApi in 26..37) { "Outside analysis API range." }
    require(selected.size in 2..256 && signerEvidence.size == selected.size) {
        "Missing or excessive signer evidence."
    }
    fun validHash(value: String): Boolean =
        value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }
    val byMember = signerEvidence.associateBy { it.member }
    require(byMember.size == signerEvidence.size) { "Duplicate signer evidence." }
    require(selected.map { it.member }.distinct().size == selected.size) {
        "Duplicate selected member."
    }
    require(selected.map { it.receipt.sha256 }.distinct().size == selected.size) {
        "Duplicate selected content."
    }
    var total = 0L
    var certificate: String? = null
    for (item in selected) {
        require(item.member.isNotBlank() && item.member.length <= 1024 &&
            item.receipt.size in 1..(MAX_APK_BYTES - total) && validHash(item.receipt.sha256)) {
            "Invalid selected content receipt."
        }
        total += item.receipt.size
        val evidence = requireNotNull(byMember[item.member]) { "Missing member evidence." }
        require(evidence.receipt == item.receipt && evidence.checkedApi == checkedApi) {
            "Signer evidence does not match selected bytes and platform."
        }
        require(evidence.currentCertificates.size == 1) { "Unsupported signer cardinality." }
        val signer = evidence.currentCertificates.single()
        require(validHash(signer)) { "Invalid certificate fingerprint." }
        require(certificate == null || certificate == signer) { "Inconsistent current signer." }
        certificate = signer
    }
    val graph = validateSplitIdentityGraph(selected.map { it.descriptor })
    return SplitSignerConsistency(graph, checkedApi, requireNotNull(certificate))
}
