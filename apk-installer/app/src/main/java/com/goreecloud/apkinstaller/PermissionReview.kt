package com.goreecloud.apkinstaller

/** Bounded, exact requested-permission names; null means evidence unavailable. */
internal fun permissionNames(raw: Array<out String?>?): List<String>? {
    // PackageInfo with GET_PERMISSIONS returns null when no permissions are requested.
    if (raw == null) return emptyList()
    if (raw.size > 512) return null
    val valid = Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*")
    val names = sortedSetOf<String>()
    for (name in raw) {
        // Do not normalize, silently drop, truncate or compare malformed identities.
        if (name == null || name.length !in 1..255 || !valid.matches(name)) return null
        names.add(name)
    }
    return names.toList()
}

internal data class PermissionChanges(val added: List<String>, val removed: List<String>)

/** Comparison of Android-reported requests only, not actual grants or behavior. */
internal fun comparePermissionRequests(incoming: List<String>?, installed: List<String>?): PermissionChanges? {
    if (incoming == null || installed == null) return null
    val before = installed.toSet()
    val after = incoming.toSet()
    return PermissionChanges((after - before).sorted(), (before - after).sorted())
}
