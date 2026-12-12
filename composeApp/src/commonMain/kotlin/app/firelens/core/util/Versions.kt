package app.firelens.core.util

/**
 * Compares app version strings like "1.10.2" and "1.9" numerically segment by segment,
 * falling back to lexical comparison for non-numeric parts ("1.2.0-beta").
 */
object VersionComparator : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        val pa = split(a)
        val pb = split(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            // A missing segment counts as 0 ("1.2" == "1.2.0"), but a release ranks above
            // its own pre-release ("1.2.0" > "1.2.0-beta").
            val x = pa.getOrNull(i) ?: if (pb[i].toLongOrNull() == null) return 1 else "0"
            val y = pb.getOrNull(i) ?: if (pa[i].toLongOrNull() == null) return -1 else "0"
            val xn = x.toLongOrNull()
            val yn = y.toLongOrNull()
            val c = when {
                xn != null && yn != null -> xn.compareTo(yn)
                xn != null -> 1 // a numeric segment ranks above a pre-release tag
                yn != null -> -1
                else -> x.compareTo(y)
            }
            if (c != 0) return c
        }
        return 0
    }

    private fun split(v: String) = v.trim().split('.', '-', '+', '_', ' ').filter { it.isNotEmpty() }
}

fun isPlaceholderVersion(v: String) = v.isBlank() || v == "(not set)" || v == "(other)"
