package com.goreecloud.apkinstaller

/** Snapshot of numeric version metadata only. Never an installation admission decision. */
internal enum class VersionRelationship {
    NEWER, SAME, OLDER, UNAVAILABLE
}

internal fun comparePackageVersions(incoming: Long?, installed: Long?): VersionRelationship {
    if (incoming == null || installed == null || incoming < 0L || installed < 0L) {
        return VersionRelationship.UNAVAILABLE
    }
    return when {
        incoming > installed -> VersionRelationship.NEWER
        incoming < installed -> VersionRelationship.OLDER
        else -> VersionRelationship.SAME
    }
}
