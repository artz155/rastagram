package com.ayurust.ui.media

/**
 * Result of one scheduling pass.
 *
 * [assignments] contains every requested key, including the ones that fell back
 * to [AnimatedMediaRenderMode.STATIC_IMAGE], so the UI never has to infer why a
 * tile is not animating.
 */
data class AnimatedMediaSchedule(
    val assignments: Map<String, AnimatedMediaRenderMode>,
    val started: List<String>,
    val stopped: List<String>,
    val deferred: List<String>,
    val evicted: List<String>,
    val paused: Boolean,
) {
    fun modeFor(key: String): AnimatedMediaRenderMode =
        assignments[key] ?: AnimatedMediaRenderMode.STATIC_IMAGE

    companion object {
        val EMPTY = AnimatedMediaSchedule(
            assignments = emptyMap(),
            started = emptyList(),
            stopped = emptyList(),
            deferred = emptyList(),
            evicted = emptyList(),
            paused = false,
        )
    }
}

/**
 * Decides which visible tiles may hold a decoder and which cached Lottie
 * compositions stay in RAM.
 *
 * The scheduler is deliberately synchronous and allocation-light: Compose calls
 * it whenever a tile enters/leaves composition, the window changes or the app
 * goes to the background. Visible tiles are admitted in request order, limited
 * by [AnimatedMediaLimits.maxLottieDecoders] / [AnimatedMediaLimits.maxVideoPlayers]
 * and by the shared RAM budget. Compositions of stopped tiles become LRU cache
 * entries; players are released immediately because they are expensive and
 * cannot be reused as cheaply.
 *
 * Invariant after every pass: `activeBytes + cachedBytes <= ramBudgetBytes`.
 */
class AnimatedMediaScheduler(
    private val limits: AnimatedMediaLimits = AnimatedMediaLimits(),
) {

    private data class Held(
        val request: AnimatedMediaRequest,
        var lastUsed: Long,
    )

    private val active = LinkedHashMap<String, Held>()
    private val cached = LinkedHashMap<String, Held>()
    private var lastRequests: List<AnimatedMediaRequest> = emptyList()
    private var paused = false
    private var useCounter = 0L

    @Synchronized
    fun update(
        requests: List<AnimatedMediaRequest>,
        paused: Boolean = this.paused,
    ): AnimatedMediaSchedule {
        val deduplicated = ArrayList<AnimatedMediaRequest>(requests.size)
        val seen = HashSet<String>(requests.size)
        for (request in requests) {
            if (seen.add(request.key)) deduplicated += request
        }
        lastRequests = deduplicated
        this.paused = paused

        val wanted = deduplicated.associateBy { it.key }
        val previousActive = LinkedHashSet(active.keys)
        val chosen = LinkedHashMap<String, AnimatedMediaRequest>()
        val evicted = LinkedHashSet<String>()

        // Keep still-valid active leases. A changed format/cost is re-admitted
        // below, which also re-checks the limits after a rotation or policy hit.
        for ((key, held) in active.toList()) {
            val request = wanted[key]
            if (!paused &&
                request != null &&
                request.mode == held.request.mode &&
                request.costBytes == held.request.costBytes
            ) {
                held.lastUsed = nextUse()
                chosen[key] = held.request
            }
        }
        for (key in previousActive) {
            if (chosen.containsKey(key)) continue
            val held = active.remove(key) ?: continue
            // A stopped Lottie composition stays in the LRU cache; a stopped
            // player is released by the caller and holds no scheduler slot.
            if (held.request.mode == AnimatedMediaRenderMode.LOTTIE) {
                putCached(held, evicted)
            }
        }

        if (!paused) {
            var lottieCount = chosen.values.count { it.mode == AnimatedMediaRenderMode.LOTTIE }
            var videoCount = chosen.values.count { it.mode == AnimatedMediaRenderMode.VIDEO }
            for (request in deduplicated) {
                if (request.mode == AnimatedMediaRenderMode.STATIC_IMAGE) continue
                if (chosen.containsKey(request.key)) continue
                when (request.mode) {
                    AnimatedMediaRenderMode.LOTTIE -> {
                        if (lottieCount >= limits.maxLottieDecoders) continue
                    }
                    AnimatedMediaRenderMode.VIDEO -> {
                        if (videoCount >= limits.maxVideoPlayers) continue
                    }
                    AnimatedMediaRenderMode.STATIC_IMAGE -> continue
                }

                // Promoting a cached composition frees exactly the bytes it
                // occupied, so it must not be reported as an eviction.
                cached.remove(request.key)
                var over = activeCost(chosen) + request.costBytes + cachedCost() - limits.ramBudgetBytes
                while (over > 0L && cached.isNotEmpty()) {
                    val eldest = cached.keys.first()
                    val removed = cached.remove(eldest) ?: break
                    evicted += eldest
                    over -= removed.request.costBytes
                }
                if (activeCost(chosen) + request.costBytes > limits.ramBudgetBytes) {
                    // Not even an empty composition cache leaves room.
                    continue
                }
                chosen[request.key] = request
                when (request.mode) {
                    AnimatedMediaRenderMode.LOTTIE -> lottieCount++
                    AnimatedMediaRenderMode.VIDEO -> videoCount++
                    AnimatedMediaRenderMode.STATIC_IMAGE -> Unit
                }
            }
        }

        evicted.removeAll(chosen.keys)
        evicted.removeAll(active.keys)
        active.clear()
        for ((key, request) in chosen) {
            active[key] = Held(request, nextUse())
        }
        trimCache(evicted)

        val assignments = LinkedHashMap<String, AnimatedMediaRenderMode>(deduplicated.size)
        val deferred = ArrayList<String>()
        for (request in deduplicated) {
            val selected = chosen[request.key]
            if (selected != null) {
                assignments[request.key] = selected.mode
            } else {
                assignments[request.key] = AnimatedMediaRenderMode.STATIC_IMAGE
                if (request.mode != AnimatedMediaRenderMode.STATIC_IMAGE) deferred += request.key
            }
        }

        val started = chosen.keys.filter { it !in previousActive }
        val stopped = previousActive.filter { it !in chosen.keys }
        return AnimatedMediaSchedule(
            assignments = assignments,
            started = started,
            stopped = stopped,
            deferred = deferred,
            evicted = evicted.toList(),
            paused = paused,
        )
    }

    @Synchronized
    fun setPaused(paused: Boolean): AnimatedMediaSchedule = update(lastRequests, paused)

    /** Drops one key from active leases and from the composition cache. */
    @Synchronized
    fun release(key: String) {
        active.remove(key)
        cached.remove(key)
        lastRequests = lastRequests.filterNot { it.key == key }
    }

    /** Drops every lease and cached composition. */
    @Synchronized
    fun clear() {
        active.clear()
        cached.clear()
        lastRequests = emptyList()
        paused = false
    }

    @Synchronized
    fun activeKeys(): Set<String> = active.keys.toSet()

    @Synchronized
    fun cachedKeys(): Set<String> = cached.keys.toSet()

    @Synchronized
    fun activeBytes(): Long = active.values.sumOf { it.request.costBytes }

    @Synchronized
    fun cachedBytes(): Long = cached.values.sumOf { it.request.costBytes }

    @Synchronized
    fun activeCount(mode: AnimatedMediaRenderMode): Int =
        active.values.count { it.request.mode == mode }

    @Synchronized
    fun isPaused(): Boolean = paused

    @Synchronized
    fun cachedKeyNamesInLruOrder(): List<String> = cached.keys.toList()

    private fun activeCost(entries: Map<String, AnimatedMediaRequest>): Long =
        entries.values.sumOf { it.costBytes }

    private fun cachedCost(): Long = cached.values.sumOf { it.request.costBytes }

    private fun putCached(held: Held, evicted: MutableSet<String>) {
        cached.remove(held.request.key)
        cached[held.request.key] = Held(held.request, nextUse())
        trimCache(evicted)
    }

    private fun trimCache(evicted: MutableSet<String>) {
        while (cached.isNotEmpty() && activeBytes() + cachedCost() > limits.ramBudgetBytes) {
            val eldest = cached.keys.first()
            cached.remove(eldest)
            if (eldest !in active.keys) evicted += eldest
        }
    }

    private fun nextUse(): Long = ++useCounter
}
