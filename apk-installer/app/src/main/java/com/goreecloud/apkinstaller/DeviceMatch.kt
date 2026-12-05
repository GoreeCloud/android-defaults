package com.goreecloud.apkinstaller

// Standard Android native-library paths are structural hints, not ELF verification.
private val knownAbis = setOf("arm64-v8a", "armeabi-v7a", "armeabi", "x86", "x86_64", "mips", "mips64")
private val nativeName = Regex("lib[A-Za-z0-9_.+ -]+\\.so")

internal class NativeAbiInventory {
    private val observed = sortedSetOf<String>()
    private var incomplete = false

    fun observe(name: String, size: Long) {
        if (!name.startsWith("lib/")) return
        val parts = name.split('/')
        if (parts.size != 3 || parts[1] !in knownAbis || parts[2].length > 255 ||
            !nativeName.matches(parts[2]) || size <= 0L) {
            incomplete = true
            return
        }
        observed.add(parts[1])
    }

    fun snapshot(): List<String>? = if (incomplete) null else observed.toList()
}

internal enum class AbiMatch { NO_STANDARD_LIBRARIES, OVERLAP, NO_OVERLAP, UNAVAILABLE }

internal fun compareDeviceAbis(packageAbis: List<String>?, deviceAbis: List<String>): AbiMatch {
    if (packageAbis == null) return AbiMatch.UNAVAILABLE
    if (packageAbis.isEmpty()) return AbiMatch.NO_STANDARD_LIBRARIES
    if (deviceAbis.isEmpty() || deviceAbis.any { it !in knownAbis }) return AbiMatch.UNAVAILABLE
    return if (packageAbis.any { it in deviceAbis }) AbiMatch.OVERLAP else AbiMatch.NO_OVERLAP
}
