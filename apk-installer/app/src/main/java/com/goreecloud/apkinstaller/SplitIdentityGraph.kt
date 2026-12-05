package com.goreecloud.apkinstaller

import java.util.PriorityQueue

/** A normalized candidate supplied by a future manifest reader, never by filename inference. */
internal enum class SplitRole { BASE, FEATURE, CONFIGURATION }

internal data class SplitDescriptor(
    val packageName: String,
    val versionCode: Long,
    val splitName: String?,
    val role: SplitRole,
    val requiredFeatures: List<String> = emptyList(),
    val configForSplit: String? = null
)

/** Structural identity evidence only; not an install plan, signer proof or targeting decision. */
internal data class SplitIdentityGraph(
    val packageName: String,
    val versionCode: Long,
    val featuresInDependencyOrder: List<String>,
    val configurationsByTarget: Map<String?, List<String>>
)

private const val MAX_SPLITS = 256
private const val MAX_DEPENDENCIES = 32
private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
private val splitPattern = Regex("[A-Za-z0-9_][A-Za-z0-9_.]*")

private fun validSplitName(name: String): Boolean = name.length in 1..160 &&
    splitPattern.matches(name) && !name.endsWith(".") && !name.contains("..")

/**
 * Validate one already selected candidate set. This intentionally cannot select a
 * device variant, open files, install, or establish signer trust. Unknown manifest
 * semantics must be refused by the future adapter, not guessed into this model.
 */
internal fun validateSplitIdentityGraph(candidates: List<SplitDescriptor>): SplitIdentityGraph {
    require(candidates.size in 1..MAX_SPLITS) { "Invalid split candidate count." }
    val bases = candidates.filter { it.role == SplitRole.BASE }
    require(bases.size == 1) { "Exactly one base required." }
    val base = bases.single()
    require(base.packageName.length in 1..255 && packagePattern.matches(base.packageName) &&
        base.versionCode >= 0L) { "Invalid package identity." }
    require(base.splitName == null && base.configForSplit == null && base.requiredFeatures.isEmpty()) {
        "Unsupported base relationships."
    }
    val splits = linkedMapOf<String, SplitDescriptor>()
    for (candidate in candidates) {
        require(candidate.packageName == base.packageName && candidate.versionCode == base.versionCode) {
            "Package or version mismatch."
        }
        if (candidate.role == SplitRole.BASE) continue
        val name = requireNotNull(candidate.splitName) { "Missing split identity." }
        require(validSplitName(name) && name !in splits) { "Invalid or duplicate split identity." }
        require(candidate.requiredFeatures.size <= MAX_DEPENDENCIES &&
            candidate.requiredFeatures.all(::validSplitName) &&
            candidate.requiredFeatures.distinct().size == candidate.requiredFeatures.size) {
            "Invalid or excessive feature dependencies."
        }
        when (candidate.role) {
            SplitRole.FEATURE -> require(candidate.configForSplit == null) { "Feature has a configuration target." }
            SplitRole.CONFIGURATION -> require(candidate.requiredFeatures.isEmpty() &&
                (candidate.configForSplit == null || validSplitName(candidate.configForSplit))) {
                "Unsupported configuration relationships."
            }
            SplitRole.BASE -> error("Unreachable role.")
        }
        splits[name] = candidate
    }
    val features = splits.filterValues { it.role == SplitRole.FEATURE }
    val dependents = features.keys.associateWith { mutableListOf<String>() }
    val pending = features.mapValues { (_, value) -> value.requiredFeatures.size }.toMutableMap()
    for ((name, feature) in features) {
        for (dependency in feature.requiredFeatures) {
            require(dependency != name && dependency in features) { "Missing or invalid feature dependency." }
            dependents.getValue(dependency).add(name)
        }
    }
    val ready = PriorityQueue<String>()
    pending.filterValues { it == 0 }.keys.forEach { ready.add(it) }
    val ordered = mutableListOf<String>()
    while (ready.isNotEmpty()) {
        val name = ready.remove()
        ordered.add(name)
        for (dependent in dependents.getValue(name)) {
            val count = pending.getValue(dependent) - 1
            pending[dependent] = count
            if (count == 0) ready.add(dependent)
        }
    }
    require(ordered.size == features.size) { "Cyclic feature dependencies." }
    val configs = linkedMapOf<String?, MutableList<String>>()
    for ((name, split) in splits.toSortedMap()) {
        if (split.role != SplitRole.CONFIGURATION) continue
        val target = split.configForSplit
        require(target == null || target in features) { "Missing or invalid configuration target." }
        configs.getOrPut(target) { mutableListOf() }.add(name)
    }
    return SplitIdentityGraph(base.packageName, base.versionCode, ordered.toList(),
        configs.mapValues { (_, names) -> names.toList() })
}
