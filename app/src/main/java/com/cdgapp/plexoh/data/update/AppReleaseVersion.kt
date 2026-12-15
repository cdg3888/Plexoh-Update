package com.cdgapp.plexoh.data.update

object AppReleaseVersion {
    private val versionPattern = Regex("""^[vV]?(\d+)\.(\d+)\.(\d+)$""")

    fun compare(candidate: String, current: String): Int? {
        val candidateParts = parse(candidate) ?: return null
        val currentParts = parse(current) ?: return null
        for (index in candidateParts.indices) {
            val comparison = candidateParts[index].compareTo(currentParts[index])
            if (comparison != 0) return comparison
        }
        return 0
    }

    fun parse(value: String): List<Int>? {
        val match = versionPattern.matchEntire(value.trim()) ?: return null
        return match.groupValues.drop(1).map { it.toIntOrNull() ?: return null }
    }
}
