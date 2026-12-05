package com.goreecloud.apkinstaller

import org.junit.Assert.*
import org.junit.Test

class DeviceMatchTest {
    @Test fun noStandardLibrariesIsNotProofOfUniversalCompatibility() {
        val inventory = NativeAbiInventory()
        inventory.observe("assets/custom.so", 42)
        assertEquals(emptyList<String>(), inventory.snapshot())
        assertEquals(AbiMatch.NO_STANDARD_LIBRARIES, compareDeviceAbis(inventory.snapshot(), listOf("arm64-v8a")))
    }
    @Test fun recognizedPathsDeduplicateAndSort() {
        val i = NativeAbiInventory()
        i.observe("lib/x86_64/liba.so", 1)
        i.observe("lib/arm64-v8a/libb.so", 4)
        i.observe("lib/arm64-v8a/libc.so", 4)
        assertEquals(listOf("arm64-v8a", "x86_64"), i.snapshot())
    }
    @Test fun unrecognizedOrMalformedNativePathsMakeSnapshotUnavailable() {
        for (name in listOf("lib/future/liba.so", "lib/arm64-v8a/nested/liba.so", "lib/arm64-v8a/not-native.txt", "lib/arm64-v8a/lib" + "a".repeat(256) + ".so")) {
            val i = NativeAbiInventory()
            i.observe("lib/x86/liba.so", 10)
            i.observe(name, 10)
            assertNull(i.snapshot())
        }
    }
    @Test fun emptyNativeEntryIsUnavailable() {
        val i = NativeAbiInventory()
        i.observe("lib/arm64-v8a/liba.so", 0)
        assertNull(i.snapshot())
    }
    @Test fun comparesOnlyExactAbiNames() {
        assertEquals(AbiMatch.OVERLAP, compareDeviceAbis(listOf("arm64-v8a"), listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals(AbiMatch.NO_OVERLAP, compareDeviceAbis(listOf("arm64-v8a"), listOf("armeabi-v7a")))
        assertEquals(AbiMatch.NO_OVERLAP, compareDeviceAbis(listOf("x86"), listOf("x86_64")))
    }
    @Test fun unknownEvidenceIsNotMismatch() {
        assertEquals(AbiMatch.UNAVAILABLE, compareDeviceAbis(null, listOf("arm64-v8a")))
        assertEquals(AbiMatch.UNAVAILABLE, compareDeviceAbis(listOf("x86"), emptyList()))
        assertEquals(AbiMatch.UNAVAILABLE, compareDeviceAbis(listOf("x86"), listOf("future")))
    }
}
