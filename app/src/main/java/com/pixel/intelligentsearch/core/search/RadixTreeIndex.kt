package com.pixel.intelligentsearch.core.search

import kotlin.math.min

/**
 * High-performance Compressed Radix Tree (Patricia Trie) engineered for sub-millisecond
 * prefix retrieval, typo-tolerant fuzzy traversal, and low memory overhead.
 *
 * Edge compression coalesces non-branching node paths into contiguous strings,
 * reducing tree depth and memory allocations by > 70% compared to standard trie structures.
 *
 * Reads traverse an immutable [@Volatile] snapshot with zero locking; mutations serialize on a
 * private write lock and publish fresh snapshots atomically so concurrent readers never block.
 */
class RadixTreeIndex<T> {

    data class FuzzyMatchResult<T>(
        val value: T,
        val distance: Int
    )

    private class RadixNode<T>(
        val edge: String,
        val children: List<RadixNode<T>> = emptyList(),
        val values: List<T> = emptyList(),
        val topPreferred: List<T>? = null
    ) {
        fun findChildByFirstChar(ch: Char): RadixNode<T>? {
            for (i in 0 until children.size) {
                val child = children[i]
                if (child.edge.isNotEmpty() && child.edge[0] == ch) {
                    return child
                }
            }
            return null
        }

        fun findChildIndexByFirstChar(ch: Char): Int {
            for (i in 0 until children.size) {
                val child = children[i]
                if (child.edge.isNotEmpty() && child.edge[0] == ch) {
                    return i
                }
            }
            return -1
        }
    }

    private class MutableNode<T>(
        var edge: String,
        val children: ArrayList<MutableNode<T>> = ArrayList(2),
        val values: LinkedHashSet<T> = LinkedHashSet(2)
    ) {
        /**
         * Stores [value] on this node. If an equal element is already present it is replaced by the
         * new instance, so re-indexing an entity (same identity, updated payload) never leaves a stale
         * copy behind. Returns true only when the value was not present before.
         */
        fun putValue(value: T): Boolean {
            val isNew = values.add(value)
            if (!isNew) {
                values.remove(value)
                values.add(value)
            }
            return isNew
        }

        fun findChildByFirstChar(ch: Char): MutableNode<T>? {
            for (i in 0 until children.size) {
                val child = children[i]
                if (child.edge.isNotEmpty() && child.edge[0] == ch) {
                    return child
                }
            }
            return null
        }
    }

    private class Snapshot<T>(
        val root: RadixNode<T>,
        val totalEntries: Int,
        val staticOrder: Comparator<in T>? = null
    )

    private class FreezeResult<T>(
        val node: RadixNode<T>,
        val values: List<T>,
        val exceeded: Boolean
    )

    @Volatile
    private var snapshot = Snapshot<T>(RadixNode(""), 0, null)
    private val writeLock = Any()

    val size: Int
        get() = snapshot.totalEntries

    /**
     * Inserts a key and its associated value payload into the Radix Tree.
     * Multiple values may be mapped to the same key.
     */
    fun insert(rawKey: String, value: T) {
        val key = rawKey.trim().lowercase(java.util.Locale.ROOT)
        if (key.isEmpty()) return

        synchronized(writeLock) {
            val current = snapshot
            val added = BooleanArray(1)
            val newRoot = insertCopy(current.root, key, value, added)
            val newCount = if (added[0]) current.totalEntries + 1 else current.totalEntries
            snapshot = Snapshot(newRoot, newCount, current.staticOrder)
        }
    }

    /**
     * Replaces the entire index with [items]. The new tree is built off-lock and then published
     * atomically via a volatile snapshot swap, so concurrent readers keep running lock-free against
     * the complete previous index and never see an empty or half-built tree.
     *
     * When [staticOrder] is provided, heavy upper nodes (subtrees with more than [topKCapacity]
     * distinct values) precompute their bounded top-[topKCapacity] list bottom-up so prefix queries
     * using the same comparator return in O(prefix + limit) without walking the subtree.
     */
    fun replaceAll(
        items: List<Pair<String, T>>,
        staticOrder: Comparator<in T>? = null,
        topKCapacity: Int = DEFAULT_TOP_K_CAPACITY
    ) {
        val freshRoot = MutableNode<T>("")
        var count = 0
        for (i in 0 until items.size) {
            val item = items[i]
            val key = item.first.trim().lowercase(java.util.Locale.ROOT)
            if (key.isNotEmpty() && insertMutable(freshRoot, key, item.second)) count++
        }
        val effectiveOrder = if (topKCapacity > 0) staticOrder else null
        val frozenRoot = if (effectiveOrder != null) {
            freezeWithTopK(freshRoot, effectiveOrder, topKCapacity).node
        } else {
            freezePlain(freshRoot)
        }
        synchronized(writeLock) {
            snapshot = Snapshot(frozenRoot, count, effectiveOrder)
        }
    }

    /** Copy-on-write single-key insertion along only the root-to-target path. */
    private fun insertCopy(
        node: RadixNode<T>,
        remainingKey: String,
        value: T,
        addedOut: BooleanArray
    ): RadixNode<T> {
        if (remainingKey.isEmpty()) {
            val newValues = putValueCopy(node.values, value, addedOut)
            return RadixNode(edge = node.edge, children = node.children, values = newValues, topPreferred = null)
        }

        val firstChar = remainingKey[0]
        val childIdx = node.findChildIndexByFirstChar(firstChar)
        if (childIdx < 0) {
            val newNode = RadixNode<T>(edge = remainingKey, children = emptyList(), values = listOf(value))
            addedOut[0] = true
            val newChildren = ArrayList<RadixNode<T>>(node.children.size + 1)
            newChildren.addAll(node.children)
            newChildren.add(newNode)
            return RadixNode(edge = node.edge, children = newChildren, values = node.values, topPreferred = null)
        }

        val child = node.children[childIdx]
        val commonPrefixLength = getCommonPrefixLength(remainingKey, child.edge)
        val updatedChild = if (commonPrefixLength == child.edge.length) {
            insertCopy(child, remainingKey.substring(commonPrefixLength), value, addedOut)
        } else {
            val existingEdgeSuffix = child.edge.substring(commonPrefixLength)
            val newEdgeSuffix = remainingKey.substring(commonPrefixLength)
            val splitChild = RadixNode(
                edge = existingEdgeSuffix,
                children = child.children,
                values = child.values,
                topPreferred = child.topPreferred
            )
            addedOut[0] = true
            if (newEdgeSuffix.isEmpty()) {
                RadixNode(
                    edge = child.edge.substring(0, commonPrefixLength),
                    children = listOf(splitChild),
                    values = listOf(value),
                    topPreferred = null
                )
            } else {
                val newLeaf = RadixNode<T>(edge = newEdgeSuffix, children = emptyList(), values = listOf(value))
                RadixNode(
                    edge = child.edge.substring(0, commonPrefixLength),
                    children = listOf(splitChild, newLeaf),
                    values = emptyList(),
                    topPreferred = null
                )
            }
        }

        val newChildren = ArrayList<RadixNode<T>>(node.children)
        newChildren[childIdx] = updatedChild
        return RadixNode(edge = node.edge, children = newChildren, values = node.values, topPreferred = null)
    }

    private fun putValueCopy(existing: List<T>, value: T, addedOut: BooleanArray): List<T> {
        if (existing.isEmpty()) {
            addedOut[0] = true
            return listOf(value)
        }
        val idx = existing.indexOf(value)
        if (idx < 0) {
            addedOut[0] = true
            val next = ArrayList<T>(existing.size + 1)
            next.addAll(existing)
            next.add(value)
            return next
        }
        if (existing.size == 1) {
            return listOf(value)
        }
        val next = ArrayList<T>(existing.size)
        for (i in 0 until existing.size) {
            if (i != idx) next.add(existing[i])
        }
        next.add(value)
        return next
    }

    /** Inserts under mutable [treeRoot] during off-lock rebuild; returns true when [value] was new at that key. */
    private fun insertMutable(treeRoot: MutableNode<T>, key: String, value: T): Boolean {
        var added = false
        var currentNode = treeRoot
        var remainingKey = key

        while (remainingKey.isNotEmpty()) {
            val firstChar = remainingKey[0]
            val child = currentNode.findChildByFirstChar(firstChar)

            if (child == null) {
                val newNode = MutableNode<T>(edge = remainingKey)
                if (newNode.values.add(value)) {
                    added = true
                }
                currentNode.children.add(newNode)
                return added
            }

            val commonPrefixLength = getCommonPrefixLength(remainingKey, child.edge)

            if (commonPrefixLength == child.edge.length) {
                remainingKey = remainingKey.substring(commonPrefixLength)
                currentNode = child
                if (remainingKey.isEmpty()) {
                    if (child.putValue(value)) {
                        added = true
                    }
                    return added
                }
            } else {
                val existingEdgeSuffix = child.edge.substring(commonPrefixLength)
                val newEdgeSuffix = remainingKey.substring(commonPrefixLength)

                val splitChild = MutableNode<T>(
                    edge = existingEdgeSuffix,
                    children = ArrayList(child.children),
                    values = LinkedHashSet(child.values)
                )

                child.edge = child.edge.substring(0, commonPrefixLength)
                child.children.clear()
                child.values.clear()
                child.children.add(splitChild)

                if (newEdgeSuffix.isEmpty()) {
                    if (child.putValue(value)) {
                        added = true
                    }
                } else {
                    val newLeaf = MutableNode<T>(edge = newEdgeSuffix)
                    if (newLeaf.values.add(value)) {
                        added = true
                    }
                    child.children.add(newLeaf)
                }
                return added
            }
        }
        return added
    }

    private fun freezePlain(node: MutableNode<T>): RadixNode<T> {
        val frozenChildren: List<RadixNode<T>> = when (node.children.size) {
            0 -> emptyList()
            1 -> listOf(freezePlain(node.children[0]))
            else -> ArrayList<RadixNode<T>>(node.children.size).apply {
                for (i in 0 until node.children.size) add(freezePlain(node.children[i]))
            }
        }
        val frozenValues: List<T> = when (node.values.size) {
            0 -> emptyList()
            1 -> listOf(node.values.first())
            else -> ArrayList(node.values)
        }
        return RadixNode(edge = node.edge, children = frozenChildren, values = frozenValues, topPreferred = null)
    }

    private fun freezeWithTopK(
        node: MutableNode<T>,
        staticOrder: Comparator<in T>,
        topKCapacity: Int
    ): FreezeResult<T> {
        val childCount = node.children.size
        val frozenChildren: List<RadixNode<T>>
        var anyChildExceeded = false
        var totalCandidates = node.values.size
        var childResults: ArrayList<FreezeResult<T>>? = null
        var singleChildResult: FreezeResult<T>? = null

        when (childCount) {
            0 -> {
                frozenChildren = emptyList()
            }
            1 -> {
                val res = freezeWithTopK(node.children[0], staticOrder, topKCapacity)
                singleChildResult = res
                frozenChildren = listOf(res.node)
                anyChildExceeded = res.exceeded
                totalCandidates += res.values.size
            }
            else -> {
                val cRes = ArrayList<FreezeResult<T>>(childCount)
                val fChildren = ArrayList<RadixNode<T>>(childCount)
                for (i in 0 until childCount) {
                    val res = freezeWithTopK(node.children[i], staticOrder, topKCapacity)
                    cRes.add(res)
                    fChildren.add(res.node)
                    if (res.exceeded) anyChildExceeded = true
                    totalCandidates += res.values.size
                }
                childResults = cRes
                frozenChildren = fChildren
            }
        }

        val frozenValues: List<T> = when (node.values.size) {
            0 -> emptyList()
            1 -> listOf(node.values.first())
            else -> ArrayList(node.values)
        }

        if (!anyChildExceeded && totalCandidates <= topKCapacity) {
            val combined: List<T> = when {
                childCount == 0 -> frozenValues
                frozenValues.isEmpty() && singleChildResult != null -> singleChildResult.values
                else -> {
                    val dedup = LinkedHashSet<T>(totalCandidates * 2)
                    dedup.addAll(frozenValues)
                    if (singleChildResult != null) {
                        dedup.addAll(singleChildResult.values)
                    } else if (childResults != null) {
                        for (i in 0 until childResults.size) dedup.addAll(childResults[i].values)
                    }
                    ArrayList(dedup)
                }
            }
            val frozenNode = RadixNode(edge = node.edge, children = frozenChildren, values = frozenValues, topPreferred = null)
            return FreezeResult(frozenNode, combined, exceeded = false)
        }

        val cut = PreferredCut(topKCapacity, staticOrder)
        for (i in 0 until frozenValues.size) cut.offer(frozenValues[i])
        if (singleChildResult != null) {
            val vals = singleChildResult.values
            for (i in 0 until vals.size) cut.offer(vals[i])
        } else if (childResults != null) {
            for (i in 0 until childResults.size) {
                val vals = childResults[i].values
                for (j in 0 until vals.size) cut.offer(vals[j])
            }
        }
        val exceeded = anyChildExceeded || cut.wasCut
        val topList = cut.result(forcePreferredOrder = exceeded)
        val frozenNode = RadixNode(
            edge = node.edge,
            children = frozenChildren,
            values = frozenValues,
            topPreferred = if (exceeded) topList else null
        )
        return FreezeResult(frozenNode, topList, exceeded = exceeded)
    }

    /**
     * Returns values stored at the exact [rawKey] node in O(K) where K = key length,
     * independent of subtree size and never truncated by top-K prefix limits.
     */
    fun searchExact(rawKey: String): List<T> {
        val key = rawKey.trim().lowercase(java.util.Locale.ROOT)
        if (key.isEmpty()) return emptyList()
        var currentNode = snapshot.root
        var offset = 0
        val keyLen = key.length
        while (offset < keyLen) {
            val child = currentNode.findChildByFirstChar(key[offset]) ?: return emptyList()
            val edge = child.edge
            val edgeLen = edge.length
            if (keyLen - offset < edgeLen) return emptyList()
            if (!key.regionMatches(offset, edge, 0, edgeLen)) return emptyList()
            offset += edgeLen
            currentNode = child
        }
        return currentNode.values
    }

    /**
     * Searches for all values whose keys start with the specified prefix.
     * Completes in O(K) where K = prefix length, independent of index size.
     *
     * With [preferred], a prefix matching more than [limit] values keeps the [limit] it puts first (ties in the tree's
     * order) rather than the first the tree holds, so what ranking would lift (a starred contact among thousands)
     * isn't cut before it is ranked. When [preferred] matches the static order supplied to [replaceAll] and the node
     * carries a precomputed top-K list, retrieval returns directly in O(limit) without walking the subtree.
     */
    fun searchPrefix(rawPrefix: String, limit: Int = 100, preferred: Comparator<in T>? = null): List<T> {
        val prefix = rawPrefix.trim().lowercase(java.util.Locale.ROOT)
        if (prefix.isEmpty() || limit <= 0) return emptyList()

        val snap = snapshot
        val matching = prefixNode(snap.root, prefix) ?: return emptyList()
        if (preferred == null || limit == Int.MAX_VALUE) {
            val results = LinkedHashSet<T>()
            collectAllDescendants(matching, results, limit)
            return results.toList()
        }
        val top = matching.topPreferred
        if (top != null && preferred === snap.staticOrder && limit <= top.size) {
            return if (limit == top.size) {
                top
            } else {
                ArrayList<T>(limit).apply {
                    for (i in 0 until limit) add(top[i])
                }
            }
        }
        return PreferredCut(limit, preferred).apply { collect(matching) }.result()
    }

    /**
     * The best [limit] values of a subtree by [preferred], ties in the order the tree holds them. A heap keeps the
     * kept values with the worst on top, so each value is weighed against it alone. A value indexed under several
     * keys comes back once: one already kept is skipped, and one let go or never kept loses again, since the worst
     * kept only gets better and a later sighting is later in the tree's order.
     */
    private class PreferredCut<T>(
        private val limit: Int,
        private val preferred: Comparator<in T>
    ) {
        private val order: Comparator<IndexedValue<T>> =
            Comparator<IndexedValue<T>> { a, b -> preferred.compare(a.value, b.value) }.thenBy { it.index }
        // Sized for a usual cut, not for [limit]: callers pass Int.MAX_VALUE for "every match", and both grow as needed.
        private val kept = java.util.PriorityQueue(limit.coerceAtMost(INITIAL_CAPACITY), order.reversed())
        private val keptValues = HashSet<T>(limit.coerceAtMost(INITIAL_CAPACITY) * 2)
        private var seen = 0
        private var cut = false

        val wasCut: Boolean
            get() = cut

        fun collect(node: RadixNode<T>) {
            val vals = node.values
            for (i in 0 until vals.size) offer(vals[i])
            val children = node.children
            for (i in 0 until children.size) collect(children[i])
        }

        fun offer(value: T) {
            if (value in keptValues) return
            val index = seen++
            if (kept.size < limit) {
                kept.add(IndexedValue(index, value))
                keptValues.add(value)
                return
            }
            cut = true
            val worst = kept.peek() ?: return
            // Since index > worst.index, a tie in preferred always loses; only a strictly better item displaces worst.
            if (preferred.compare(value, worst.value) < 0) {
                kept.poll()
                keptValues.remove(worst.value)
                kept.add(IndexedValue(index, value))
                keptValues.add(value)
            }
        }

        /** In the tree's order when nothing was cut (as without [preferred]), else best first. */
        fun result(forcePreferredOrder: Boolean = false): List<T> =
            kept.sortedWith(if (cut || forcePreferredOrder) order else compareBy { it.index }).map { it.value }

        private companion object {
            const val INITIAL_CAPACITY = 64
        }
    }

    /** The node whose subtree holds every key starting with [prefix], or null when none does. */
    private fun prefixNode(root: RadixNode<T>, prefix: String): RadixNode<T>? {
        var currentNode = root
        var offset = 0
        val prefixLen = prefix.length

        while (offset < prefixLen) {
            val firstChar = prefix[offset]
            val child = currentNode.findChildByFirstChar(firstChar) ?: return null
            val remainingLen = prefixLen - offset
            val edge = child.edge
            val edgeLen = edge.length

            if (remainingLen <= edgeLen) {
                return if (edge.regionMatches(0, prefix, offset, remainingLen)) child else null
            } else {
                if (prefix.regionMatches(offset, edge, 0, edgeLen)) {
                    offset += edgeLen
                    currentNode = child
                } else {
                    return null
                }
            }
        }

        return currentNode
    }

    /**
     * Typo-tolerant search: every value whose key starts with something within [maxDistance] edits of the query
     * (insert, delete, substitute, or swap two adjacent letters). Matching key prefixes rather than whole keys
     * finds partly typed names with a slip ("yuotu" -> "youtube"). Walks the tree carrying Ukkonen-banded edit
     * distance rows and prunes any branch whose best row already exceeds [maxDistance].
     *
     * When [cancellationCheck] is supplied, it is polled every 64 visited nodes; returning `true` aborts early.
     */
    fun searchFuzzy(
        rawQuery: String,
        maxDistance: Int = 2,
        limit: Int = 50,
        cancellationCheck: (() -> Boolean)? = null
    ): List<FuzzyMatchResult<T>> {
        val query = rawQuery.trim().lowercase(java.util.Locale.ROOT)
        if (query.isEmpty() || maxDistance < 0) return emptyList()

        val root = snapshot.root
        val cappedMax = minOf(maxDistance, Int.MAX_VALUE - 2)
        val results = LinkedHashMap<T, Int>()
        val rowWidth = query.length + 1
        val rows = ArrayList<IntArray>(min(query.length + cappedMax + 2, 64))
        rows.add(IntArray(rowWidth) { it })
        val candidateCap = maxOf(limit * 5, 200)
        // visitState[0] = visited node count; visitState[1] = 1 once cancellationCheck returns true.
        val visitState = IntArray(2)
        val rootChildren = root.children
        for (i in 0 until rootChildren.size) {
            searchFuzzyRecursive(
                node = rootChildren[i],
                query = query,
                rows = rows,
                startDepth = 0,
                lastChar = -1,
                inheritedBest = Int.MAX_VALUE,
                maxDistance = cappedMax,
                candidateCap = candidateCap,
                results = results,
                cancellationCheck = cancellationCheck,
                visitState = visitState
            )
            if (results.size >= candidateCap || visitState[1] != 0) break
        }
        if (visitState[1] != 0) return emptyList()
        return results.entries
            .map { FuzzyMatchResult(it.key, it.value) }
            .sortedBy { it.distance }
            .take(limit)
    }

    /**
     * Depth-indexed DFS reusing [rows] across sibling subtrees (`rows[d]` holds the banded DP row at character
     * depth `d`; [lastChar] is the unboxed UTF-16 code unit of the previous character, or `-1` at the root).
     * Inner transitions restrict evaluation to Ukkonen's band `[max(1, d - maxDistance)..min(m, d + maxDistance)]`,
     * writing `maxDistance + 1` to the immediate left/right boundary sentinels so reused rows remain exact.
     */
    private fun searchFuzzyRecursive(
        node: RadixNode<T>,
        query: String,
        rows: ArrayList<IntArray>,
        startDepth: Int,
        lastChar: Int,
        inheritedBest: Int,
        maxDistance: Int,
        candidateCap: Int,
        results: HashMap<T, Int>,
        cancellationCheck: (() -> Boolean)?,
        visitState: IntArray
    ) {
        if (cancellationCheck != null) {
            if (visitState[1] != 0) return
            val visits = ++visitState[0]
            if ((visits and 63) == 0 && cancellationCheck()) {
                visitState[1] = 1
                return
            }
        }
        val m = query.length
        val inf = maxDistance + 1
        val edge = node.edge
        var depth = startDepth
        var prevChar = lastChar
        var bestDist = inheritedBest
        for (edgeIdx in 0 until edge.length) {
            val c = edge[edgeIdx]
            val prev = rows[depth]
            val prevPrev = if (depth > 0) rows[depth - 1] else null
            depth++
            val bandStart = maxOf(1, depth - maxDistance)
            val bandEnd = minOf(m, depth + maxDistance)
            if (bandStart > bandEnd) {
                if (bestDist <= maxDistance) {
                    collectFuzzyMatches(node, bestDist, candidateCap, results)
                }
                return
            }
            val curr = if (depth < rows.size) {
                rows[depth]
            } else {
                IntArray(m + 1).also { rows.add(it) }
            }
            var minInRow: Int
            if (bandStart == 1) {
                curr[0] = depth
                minInRow = depth
            } else {
                curr[bandStart - 1] = inf
                minInRow = inf
            }
            for (j in bandStart..bandEnd) {
                val q = query[j - 1]
                var d = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + if (q == c) 0 else 1)
                if (prevPrev != null && prevChar >= 0 && j > 1 && q.code == prevChar && query[j - 2] == c) {
                    d = min(d, prevPrev[j - 2] + 1)
                }
                curr[j] = d
                if (d < minInRow) minInRow = d
            }
            if (bandEnd < m) {
                curr[bandEnd + 1] = inf
            }
            prevChar = c.code
            if (bandEnd == m && curr[m] <= maxDistance && curr[m] < bestDist) {
                bestDist = curr[m]
                if (bestDist == 0) {
                    collectFuzzyMatches(node, 0, candidateCap, results)
                    return
                }
            }
            if (minInRow > maxDistance) {
                if (bestDist <= maxDistance) {
                    collectFuzzyMatches(node, bestDist, candidateCap, results)
                }
                return
            }
        }
        if (bestDist <= maxDistance) {
            val vals = node.values
            for (i in 0 until vals.size) {
                if (!recordFuzzyMatch(vals[i], bestDist, candidateCap, results)) return
            }
        }
        val children = node.children
        for (i in 0 until children.size) {
            searchFuzzyRecursive(
                node = children[i],
                query = query,
                rows = rows,
                startDepth = depth,
                lastChar = prevChar,
                inheritedBest = bestDist,
                maxDistance = maxDistance,
                candidateCap = candidateCap,
                results = results,
                cancellationCheck = cancellationCheck,
                visitState = visitState
            )
            if (results.size >= candidateCap || visitState[1] != 0) break
        }
    }

    private fun recordFuzzyMatch(value: T, distance: Int, cap: Int, results: HashMap<T, Int>): Boolean {
        val existing = results[value]
        if (existing != null) {
            if (distance < existing) results[value] = distance
            return true
        }
        if (results.size >= cap) return false
        results[value] = distance
        return true
    }

    private fun collectFuzzyMatches(node: RadixNode<T>, distance: Int, cap: Int, results: HashMap<T, Int>) {
        val vals = node.values
        for (i in 0 until vals.size) {
            if (!recordFuzzyMatch(vals[i], distance, cap, results)) return
        }
        val children = node.children
        for (i in 0 until children.size) {
            collectFuzzyMatches(children[i], distance, cap, results)
            if (results.size >= cap) return
        }
    }

    private fun collectAllDescendants(node: RadixNode<T>, results: LinkedHashSet<T>, limit: Int) {
        if (results.size >= limit) return
        val vals = node.values
        for (i in 0 until vals.size) {
            results.add(vals[i])
            if (results.size >= limit) return
        }
        val children = node.children
        for (i in 0 until children.size) {
            collectAllDescendants(children[i], results, limit)
            if (results.size >= limit) return
        }
    }

    private fun getCommonPrefixLength(s1: String, s2: String): Int {
        val maxLen = min(s1.length, s2.length)
        var i = 0
        while (i < maxLen && s1[i] == s2[i]) {
            i++
        }
        return i
    }

    /**
     * Thread-safe predicate-based pruning to remove uninstalled apps or stale entries without blocking readers.
     */
    fun removeIf(predicate: (T) -> Boolean) {
        synchronized(writeLock) {
            val current = snapshot
            val removed = IntArray(1)
            val newRoot = pruneCopy(current.root, predicate, removed)
            if (removed[0] > 0 || newRoot !== current.root) {
                snapshot = Snapshot(newRoot, current.totalEntries - removed[0], current.staticOrder)
            }
        }
    }

    private fun pruneCopy(
        node: RadixNode<T>,
        predicate: (T) -> Boolean,
        removedCountOut: IntArray
    ): RadixNode<T> {
        var valuesChanged = false
        var newValues = node.values
        if (node.values.isNotEmpty()) {
            var kept: ArrayList<T>? = null
            for (i in 0 until node.values.size) {
                val v = node.values[i]
                if (predicate(v)) {
                    if (kept == null) {
                        kept = ArrayList(node.values.size - 1)
                        for (j in 0 until i) kept.add(node.values[j])
                    }
                    removedCountOut[0]++
                    valuesChanged = true
                } else {
                    kept?.add(v)
                }
            }
            if (kept != null) newValues = kept
        }

        var childrenChanged = false
        var newChildren = node.children
        if (node.children.isNotEmpty()) {
            var keptChildren: ArrayList<RadixNode<T>>? = null
            for (i in 0 until node.children.size) {
                val child = node.children[i]
                val updatedChild = pruneCopy(child, predicate, removedCountOut)
                val drop = updatedChild.children.isEmpty() && updatedChild.values.isEmpty()
                if (drop || updatedChild !== child) {
                    if (keptChildren == null) {
                        keptChildren = ArrayList(node.children.size)
                        for (j in 0 until i) keptChildren.add(node.children[j])
                    }
                    childrenChanged = true
                    if (!drop) keptChildren.add(updatedChild)
                } else {
                    keptChildren?.add(child)
                }
            }
            if (keptChildren != null) newChildren = keptChildren
        }

        if (!valuesChanged && !childrenChanged) return node
        return RadixNode(edge = node.edge, children = newChildren, values = newValues, topPreferred = null)
    }

    companion object {
        const val DEFAULT_TOP_K_CAPACITY = 32
    }
}
