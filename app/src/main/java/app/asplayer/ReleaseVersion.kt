package app.asplayer

/** Stable builds sort after the beta builds for the same version. */
data class ReleaseVersion(val major: Int, val minor: Int, val patch: Int, val beta: Int?) : Comparable<ReleaseVersion> {
    override fun compareTo(other: ReleaseVersion): Int =
        compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch }, { it.beta ?: Int.MAX_VALUE })

    companion object {
        private val pattern = Regex("""v?(\d+)\.(\d+)\.(\d+)(?:-beta\.(\d+))?""")
        fun parse(value: String): ReleaseVersion? {
            val match = pattern.matchEntire(value) ?: return null
            val (a,b,c,d) = match.destructured
            return ReleaseVersion(a.toIntOrNull() ?: return null, b.toIntOrNull() ?: return null,
                c.toIntOrNull() ?: return null, if (d.isEmpty()) null else d.toIntOrNull() ?: return null)
        }
    }
}
