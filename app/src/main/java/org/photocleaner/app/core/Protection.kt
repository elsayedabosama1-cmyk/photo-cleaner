package org.photocleaner.app.core

/**
 * The one rule that decides what a delete may touch.
 *
 * Every group keeps its best-quality and its newest member. That promise is made in the UI, in the
 * changelog and in the FAQ, so it cannot live in a checkbox handler: the delete path asks this
 * object, and nothing else, before it moves a file.
 */
object Protection {

    /** Every id a group protects: the best quality and the newest edit of each group. */
    fun protectedIds(groups: List<Group>): Set<Long> {
        val out = HashSet<Long>()
        for (g in groups) {
            out.add(g.bestId)
            out.add(g.newestId)
        }
        return out
    }

    /**
     * What is left of [selection] after every protected id is removed. A selection that is entirely
     * protected comes back empty, which the caller reports instead of deleting.
     */
    fun deletable(selection: Collection<Long>, groups: List<Group>): Set<Long> {
        val blocked = protectedIds(groups)
        return selection.filter { it !in blocked }.toSet()
    }

    /** How many of [selection] a group protects, so the caller can say so. */
    fun blockedCount(selection: Collection<Long>, groups: List<Group>): Int {
        val blocked = protectedIds(groups)
        return selection.count { it in blocked }
    }
}
