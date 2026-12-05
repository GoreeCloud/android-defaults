package com.goreecloud.apkinstaller

import org.junit.Assert.*
import org.junit.Test

class SplitIdentityGraphTest {
    private val base = SplitDescriptor("com.example.fixture", 42L, null, SplitRole.BASE)
    private fun feature(name: String, vararg requires: String) =
        base.copy(splitName = name, role = SplitRole.FEATURE, requiredFeatures = requires.toList())
    private fun config(name: String, target: String? = null) =
        base.copy(splitName = name, role = SplitRole.CONFIGURATION, configForSplit = target)
    private fun invalid(vararg candidates: SplitDescriptor) {
        assertThrows(IllegalArgumentException::class.java) { validateSplitIdentityGraph(candidates.toList()) }
    }

    @Test fun baseOnlyIsStructuralEvidence() {
        val result = validateSplitIdentityGraph(listOf(base))
        assertEquals(base.packageName, result.packageName)
        assertEquals(42L, result.versionCode)
        assertTrue(result.featuresInDependencyOrder.isEmpty())
        assertTrue(result.configurationsByTarget.isEmpty())
    }
    @Test fun orderingAndTargetsAreDeterministic() {
        val candidates = listOf(config("config.locale", "editor"), feature("editor", "core"),
            config("config.abi"), base, feature("core"), feature("analytics"))
        val result = validateSplitIdentityGraph(candidates)
        assertEquals(listOf("analytics", "core", "editor"), result.featuresInDependencyOrder)
        assertEquals(listOf("config.abi"), result.configurationsByTarget[null])
        assertEquals(listOf("config.locale"), result.configurationsByTarget["editor"])
        assertEquals(result, validateSplitIdentityGraph(candidates.reversed()))
    }
    @Test fun rejectsMissingOrMultipleBases() {
        invalid(feature("core"))
        invalid(base, base)
        invalid(base.copy(splitName = "base"))
    }
    @Test fun rejectsMismatchedPackageOrVersion() {
        invalid(base, feature("core").copy(packageName = "com.example.other"))
        invalid(base, config("config.abi").copy(versionCode = 43L))
    }
    @Test fun rejectsMissingDuplicateOrUnsafeNames() {
        invalid(base, feature("core").copy(splitName = null))
        invalid(base, feature("core"), config("core"))
        invalid(base, feature("../core"))
        invalid(base, feature("x".repeat(161)))
    }
    @Test fun rejectsMissingFeatureOrConfigurationDependency() {
        invalid(base, feature("editor", "core"))
        invalid(base, config("config.locale", "editor"))
        invalid(base, feature("editor", "config.abi"), config("config.abi"))
        invalid(base, config("config.a", "config.b"), config("config.b"))
    }
    @Test fun rejectsCyclesAndSelfDependency() {
        invalid(base, feature("core", "core"))
        invalid(base, feature("a", "b"), feature("b", "c"), feature("c", "a"))
    }
    @Test fun rejectsUnsupportedRelationships() {
        invalid(base, feature("editor").copy(configForSplit = "core"))
        invalid(base, config("config.abi").copy(requiredFeatures = listOf("core")), feature("core"))
        invalid(base.copy(requiredFeatures = listOf("core")), feature("core"))
        invalid(base, feature("editor", "core", "core"), feature("core"))
    }
    @Test fun boundsCountAndDependencies() {
        val tooMany = listOf(base) + (1..256).map { feature("f" + it) }
        assertThrows(IllegalArgumentException::class.java) { validateSplitIdentityGraph(tooMany) }
        invalid(base, feature("editor").copy(requiredFeatures = (1..33).map { "f" + it }))
    }
    @Test fun rejectsInvalidBaseIdentity() {
        invalid(base.copy(packageName = "bad/package"))
        invalid(base.copy(versionCode = -1L))
    }
}
