package com.goreecloud.apkinstaller

/** Requested package metadata, not a fresh installed-package observation or trust verdict. */
@ConsistentCopyVisibility
internal data class SubmissionSubject private constructor(
    val packageName: String, val label: String, val version: String, val versionCode: Long?
) {
    companion object {
        private val packageId = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*")

        fun from(packageName: String?, label: String?, version: String?, versionCode: Long?): SubmissionSubject? {
            if (packageName == null || packageName.length !in 1..255 || !packageId.matches(packageName)) return null
            return SubmissionSubject(packageName, safePackageLabel(label, packageName),
                safePackageLabel(version, "Unknown"), versionCode?.takeIf { it >= 0L })
        }
    }
}
