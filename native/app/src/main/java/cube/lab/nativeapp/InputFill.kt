package cube.lab.nativeapp

// Completes a partially painted board into a legal cube.
//
// "Fill rest" used to place colours in order, which produced impossible
// schemes (e.g. white next to yellow centres). This completes a real cube
// instead:
//  * 1x1: fill the remaining distinct colours.
//  * 2x2/3x3: choose a colour scheme (proper rotations and their mirrors, all
//    preserving opposite colours; painted centres pin it), then backtrack over
//    the corner and edge pieces while respecting every painted sticker, and
//    validate the resulting cubie state.
//  * 4x4-7x7: match every piece position to a distinct home piece, choose
//    corner twists and midge flips, and repair piece-permutation parity. This
//    completes any masked scramble, not only paint that matches a solved cube.
//  * Pyraminx: edge matching with even permutation/flip parity; tips and centre
//    pieces only twist.

object InputFill {
    private val PERMS3 = arrayOf(
        intArrayOf(0, 1, 2), intArrayOf(0, 2, 1),
        intArrayOf(1, 0, 2), intArrayOf(1, 2, 0),
        intArrayOf(2, 0, 1), intArrayOf(2, 1, 0),
    )
    private val PERMS2 = arrayOf(intArrayOf(0, 1), intArrayOf(1, 0))

    fun complete(n: Int, board: IntArray): IntArray? {
        if (board.size != 6 * n * n) return null
        return when {
            n == 1 -> complete1(board)
            n == 2 || n == 3 -> completeSmall(n, board)
            else -> completeBig(n, board)
        }
    }

    private fun complete1(board: IntArray): IntArray? {
        val have = HashSet<Int>()
        for (c in board) {
            if (c < 0) continue
            if (c > 5 || !have.add(c)) return null
        }
        val remaining = (0..5).filter { !have.contains(it) }.toMutableList()
        val out = board.copyOf()
        for (i in out.indices) if (out[i] < 0) {
            if (remaining.isEmpty()) return null
            out[i] = remaining.removeAt(0)
        }
        return if (out.toSet().size == 6) out else null
    }

    private fun completeSmall(n: Int, board: IntArray): IntArray? {
        val cube = Cube(n)
        val map = buildCubieMap(cube)
        for (scheme in schemeCandidates(n, board)) {
            if (n == 3) {
                var ok = true
                for (f in 0 until 6) {
                    val idx = f * 9 + 4
                    if (board[idx] >= 0 && board[idx] != scheme[f]) { ok = false; break }
                }
                if (!ok) continue
            }
            if (!schemeMatchesPainted(n, board, map, scheme)) continue
            val out = completeWithScheme(n, board, cube, map, scheme) { b ->
                val state = decodeCubies(b, cube, scheme) ?: return@completeWithScheme false
                if (n == 2) state.cp.toSet().size == 8 && state.co.sum() % 3 == 0
                else Kociemba.isValid3(state)
            }
            if (out != null) return out
        }
        return null
    }

    /**
     * Face -> colour arrangements that keep the cube's opposite colour pairs.
     * There are 48: the 24 proper rotations first (the common case), then the
     * 24 mirrored arrangements. Painted centres pin faces.
     */
    private fun schemeCandidates(n: Int, board: IntArray): List<IntArray> {
        val fixed = IntArray(6) { -1 }
        val used = BooleanArray(6)
        if (n == 3) {
            for (f in 0 until 6) {
                val c = board[f * 9 + 4]
                if (c < 0) continue
                if (c > 5 || used[c]) return emptyList()
                fixed[f] = c
                used[c] = true
            }
        }
        val proper = ROTATION_SCHEMES.filter { s -> (0 until 6).all { fixed[it] < 0 || fixed[it] == s[it] } }
        val out = ArrayList<IntArray>(proper)
        val seen = HashSet<String>()
        out.forEach { seen.add(it.joinToString(",")) }
        val pairs = arrayOf(intArrayOf(4, 0), intArrayOf(1, 3), intArrayOf(2, 5))
        val order = arrayOf(intArrayOf(0, 1, 2), intArrayOf(0, 2, 1), intArrayOf(1, 0, 2), intArrayOf(1, 2, 0), intArrayOf(2, 0, 1), intArrayOf(2, 1, 0))
        for (po in order) for (m in 0 until 8) {
            val s = IntArray(6)
            for (i in 0 until 3) {
                val pair = pairs[po[i]]
                val flip = (m shr i) and 1
                s[i * 2] = pair[flip]
                s[i * 2 + 1] = pair[1 - flip]
            }
            if ((0 until 6).any { fixed[it] >= 0 && fixed[it] != s[it] }) continue
            if (!seen.add(s.joinToString(","))) continue
            out.add(s)
        }
        return out
    }

    /** Corner twist sum under [scheme], or -1 when a corner is not decodable. */
    private fun cornerTwistSum(colors: IntArray, cube: Cube, map: CubieMap, scheme: IntArray): Int {
        val colourToFace = IntArray(6) { -1 }
        scheme.forEachIndexed { f, c -> colourToFace[c] = f }
        var sum = 0
        for (p in 0 until 8) {
            val info = map.corners[p]
            var upFace = -1
            for (k in 0..2) {
                val c = colors[info.facelets[k]]
                if (c < 0) return -1
                val f = colourToFace[c]
                if (f < 0) return -1
                if (f == 0 || f == 1) upFace = info.faces[k]
            }
            if (upFace < 0) return -1
            val co = cornerOrder(cube, map, p).indexOf(upFace)
            if (co < 0) return -1
            sum += co
        }
        return sum % 3
    }

    /** Cheap prune: every fully painted corner/edge must exist under this scheme. */
    private fun schemeMatchesPainted(n: Int, board: IntArray, map: CubieMap, scheme: IntArray): Boolean {
        val cornerKeys = HashSet<String>()
        for (p in 0 until 8) cornerKeys.add(map.corners[p].faces.map { scheme[it] }.sorted().joinToString(","))
        for (p in 0 until 8) {
            val fs = map.corners[p].facelets
            val cols = fs.map { board[it] }
            if (cols.all { it >= 0 } && cols.sorted().joinToString(",") !in cornerKeys) return false
        }
        if (n == 3) {
            val edgeKeys = HashSet<String>()
            for (p in 0 until 12) edgeKeys.add(map.edges[p].faces.map { scheme[it] }.sorted().joinToString(","))
            for (p in 0 until 12) {
                val fs = map.edges[p].facelets
                val cols = fs.map { board[it] }
                if (cols.all { it >= 0 } && cols.sorted().joinToString(",") !in edgeKeys) return false
            }
        }
        return true
    }

    private fun completeWithScheme(
        n: Int,
        board: IntArray,
        cube: Cube,
        map: CubieMap,
        scheme: IntArray,
        validate: (IntArray) -> Boolean,
    ): IntArray? {
        val out = board.copyOf()
        if (n == 3) for (f in 0 until 6) out[f * 9 + 4] = scheme[f]

        val cornerFaces = Array(8) { q -> IntArray(3) { k -> scheme[map.corners[q].faces[k]] } }
        val edgeFaces = Array(12) { q -> IntArray(2) { k -> scheme[map.edges[q].faces[k]] } }
        // Only the three cyclic placements of a corner are physical; a mirrored
        // placement can pass the twist/parity checks but is not reachable.
        val cornerPhysical = Array(8) { p ->
            val ordP = cornerOrder(cube, map, p)
            val pf = map.corners[p].faces
            Array(8) { q ->
                val ordQ = cornerOrder(cube, map, q)
                Array(3) { shift ->
                    IntArray(3) { k ->
                        val idxP = ordP.indexOf(pf[k])
                        scheme[ordQ[(idxP + shift) % 3]]
                    }
                }
            }
        }
        val usedC = BooleanArray(8)
        val usedE = BooleanArray(12)
        var nodes = 0
        val nodeLimit = 20_000_000

        fun placeEdges(i: Int, order: IntArray): Boolean {
            if (i == order.size) return validate(out)
            if (++nodes > nodeLimit) return false
            val p = order[i]
            val facelets = map.edges[p].facelets
            val candidates = (0 until 12).sortedBy { if (it == p) 0 else 1 }
            for (q in candidates) {
                if (usedE[q]) continue
                for (pp in PERMS2) {
                    var ok = true
                    for (k in 0 until 2) {
                        val f = facelets[k]
                        val c = edgeFaces[q][pp[k]]
                        if (out[f] >= 0 && out[f] != c) { ok = false; break }
                    }
                    if (!ok) continue
                    val saved = IntArray(2) { out[facelets[it]] }
                    for (k in 0 until 2) out[facelets[k]] = edgeFaces[q][pp[k]]
                    usedE[q] = true
                    if (placeEdges(i + 1, order)) return true
                    usedE[q] = false
                    for (k in 0 until 2) out[facelets[k]] = saved[k]
                }
            }
            return false
        }

        val cornerOrder = (0 until 8).sortedByDescending { p ->
            map.corners[p].facelets.count { board[it] >= 0 }
        }.toIntArray()
        val edgeOrder = if (n == 3) {
            (0 until 12).sortedByDescending { p ->
                map.edges[p].facelets.count { board[it] >= 0 }
            }.toIntArray()
        } else {
            IntArray(0)
        }

        fun placeCorners(i: Int): Boolean {
            if (i == cornerOrder.size) {
                if (n == 3 && cornerTwistSum(out, cube, map, scheme) != 0) return false
                return if (n == 3) placeEdges(0, edgeOrder) else validate(out)
            }
            if (++nodes > nodeLimit) return false
            val p = cornerOrder[i]
            val facelets = map.corners[p].facelets
            val candidates = (0 until 8).sortedBy { if (it == p) 0 else 1 }
            for (q in candidates) {
                if (usedC[q]) continue
                for (assign in cornerPhysical[p][q]) {
                    var ok = true
                    for (k in 0 until 3) {
                        val f = facelets[k]
                        if (out[f] >= 0 && out[f] != assign[k]) { ok = false; break }
                    }
                    if (!ok) continue
                    val saved = IntArray(3) { out[facelets[it]] }
                    for (k in 0 until 3) out[facelets[k]] = assign[k]
                    usedC[q] = true
                    if (placeCorners(i + 1)) return true
                    usedC[q] = false
                    for (k in 0 until 3) out[facelets[k]] = saved[k]
                }
            }
            return false
        }

        return if (placeCorners(0)) out else null
    }

    private fun completeSolvedBig(n: Int, board: IntArray): IntArray? {
        val nn = n * n
        for (scheme in ROTATION_SCHEMES) {
            var ok = true
            for (i in board.indices) {
                if (board[i] < 0) continue
                if (board[i] != scheme[i / nn]) { ok = false; break }
            }
            if (!ok) continue
            return IntArray(board.size) { scheme[it / nn] }
        }
        return null
    }

    // ------------------------------------------------------------- big cubes

    private class BigOption(
        val home: Int,
        val cells: IntArray,
        val homeCells: IntArray,
        val co: Int = -1,
    )

    private class BigToggle(val orbit: Int, val p1: Int, val p2: Int)

    private class BigParity(val basis: IntArray) {
        fun inSpan(v: Int): Boolean {
            var x = v
            for (b in basis) {
                if (x and Integer.highestOneBit(b) != 0) x = x xor b
            }
            return x == 0
        }
    }

    /**
     * Piece model, corner map and the parity relations of one cube size.
     * The relations are the span of the piece-permutation parities of every
     * generator, so a sticker permutation is reachable exactly when its
     * per-orbit parity vector lies in that span (plus corner twist and, on odd
     * sizes, midge flips).
     */
    private class BigContext(val model: BigModel) {
        val cube = Cube(model.n)
        val corners = buildCubieMap(cube)
        val orbitOrder: IntArray = model.orbitPieces.keys.sorted().toIntArray()
        val orbitBit = HashMap<Int, Int>()
        val cornerIndex = HashMap<Int, Int>()
        val pieceIds = IntArray(model.pieces.size) { it }
        val parity: BigParity
        val faceParity: BigParity

        init {
            orbitOrder.forEachIndexed { i, o -> orbitBit[o] = i }
            for (pid in pieceIds) {
                val o = model.pieceOrbit[pid] ?: continue
                if (model.pieceKind[o] != 0) continue
                val cells = model.byPiece[pid]!!.toSet()
                val j = corners.corners.indexOfFirst { it.facelets.toSet() == cells }
                if (j >= 0) cornerIndex[pid] = j
            }
            fun genMasks(gens: List<String>): IntArray {
                val masks = gens.map { g ->
                    val perm = model.move(g).perm
                    var mask = 0
                    for (o in orbitOrder) {
                        val ps = model.orbitPieces[o]!!.sortedArray()
                        val idx = HashMap<Int, Int>()
                        ps.forEachIndexed { i, p -> idx[p] = i }
                        val arr = IntArray(ps.size) { i -> idx[model.pids[perm[model.reps[ps[i]]!!]]]!! }
                        if (parityOfList(arr) != 0) mask = mask or (1 shl orbitBit[o]!!)
                    }
                    mask
                }
                val reduced = ArrayList<Int>()
                for (m in masks) {
                    var x = m
                    for (b in reduced) {
                        if (x and Integer.highestOneBit(b) != 0) x = x xor b
                    }
                    if (x != 0) reduced.add(x)
                }
                return reduced.toIntArray()
            }
            parity = BigParity(genMasks(model.gens))
            // The solver's outer-turn pipeline handles the subgroup of single
            // outer face turns; target that first so its result stays solvable.
            faceParity = BigParity(
                genMasks(model.gens.filter { g ->
                    val info = model.move(g)
                    info.layers.size == 1 && info.layers[0] == 0
                }),
            )
        }

        fun assignmentMask(homeAt: Map<Int, Int>): Int {
            var mask = 0
            for (o in orbitOrder) {
                val ps = model.orbitPieces[o]!!.sortedArray()
                val posIdx = HashMap<Int, Int>()
                val homeIdx = HashMap<Int, Int>()
                ps.forEachIndexed { i, p -> posIdx[p] = i; homeIdx[p] = i }
                val slotToPos = IntArray(ps.size)
                for (p in ps) {
                    val h = homeAt[p] ?: return -1
                    slotToPos[homeIdx[h]!!] = posIdx[p]!!
                }
                if (parityOfList(slotToPos) != 0) mask = mask or (1 shl orbitBit[o]!!)
            }
            return mask
        }
    }

    private val bigContexts = HashMap<Int, BigContext>()

    @Synchronized
    private fun bigContext(n: Int): BigContext = bigContexts.getOrPut(n) { BigContext(BigModel(n)) }

    /**
     * Completes a 4x4-7x7 board into any reachable colouring.
     *
     * Every sticker belongs to a piece (corner, wing/midge, centre). Painted
     * stickers give each piece position a set of legal home pieces; a bipartite
     * matching per piece orbit assigns one distinct home piece to every
     * position. Corner twists and midge flips are then chosen to make their
     * sums valid, and orbit permutation parity is repaired with legal
     * transpositions. The fast solved-scheme path is kept so fully solved
     * partials stay solved.
     */
    private fun completeBig(n: Int, board: IntArray): IntArray? {
        completeSolvedBig(n, board)?.let { return it }
        if (board.any { it > 5 }) return null
        val cap = n * n
        val count = IntArray(6)
        for (c in board) {
            if (c < 0) continue
            if (c > 5 || ++count[c] > cap) return null
        }
        val ctx = bigContext(n)
        val options = Array(ctx.pieceIds.size) { pid -> bigOptions(ctx, board, pid) }
        if (options.any { it.isEmpty() }) return null
        val seed = board.contentHashCode() * 31L + n
        repeat(16) { attempt ->
            val rng = java.util.Random(seed + attempt * 7919L)
            val homeAt = bigMatch(ctx, options, rng) ?: return null
            val pv = ctx.assignmentMask(homeAt)
            if (pv < 0) return@repeat
            val out = bigFinish(ctx, board, homeAt, options, pv, ctx.faceParity)
                ?: bigFinish(ctx, board, homeAt, options, pv, ctx.parity)
                ?: return@repeat
            return out
        }
        return null
    }

    /** One legal option for every sticker a piece position may hold. */
    private fun bigOptions(ctx: BigContext, board: IntArray, pid: Int): List<BigOption> {
        val model = ctx.model
        val orbit = model.pieceOrbit[pid] ?: return emptyList()
        val kind = model.pieceKind[orbit] ?: return emptyList()
        val pcells = model.byPiece[pid] ?: return emptyList()
        val homes = model.orbitPieces[orbit] ?: return emptyList()
        val out = ArrayList<BigOption>()
        when (kind) {
            0 -> {
                val pIdx = ctx.cornerIndex[pid] ?: return out
                val map = ctx.corners
                val ordP = cornerOrder(ctx.cube, map, pIdx)
                val pf = map.corners[pIdx].faces
                val pfl = map.corners[pIdx].facelets
                for (h in homes) {
                    val qIdx = ctx.cornerIndex[h] ?: continue
                    val ordQ = cornerOrder(ctx.cube, map, qIdx)
                    val qf = map.corners[qIdx].faces
                    val qfl = map.corners[qIdx].facelets
                    val upFace = if (qf.contains(0)) 0 else 1
                    for (shift in 0..2) {
                        val homeFaces = IntArray(3)
                        val homeCells = IntArray(3)
                        var ok = true
                        for (k in 0..2) {
                            val idxP = ordP.indexOf(pf[k])
                            val hf = ordQ[(idxP + shift) % 3]
                            homeFaces[k] = hf
                            val qi = qf.indexOf(hf)
                            if (qi < 0) { ok = false; break }
                            val j = qfl[qi]
                            homeCells[k] = j
                            val c = board[pfl[k]]
                            if (c >= 0 && HOME_COLORS[j / model.NN] != c) { ok = false; break }
                        }
                        if (!ok) continue
                        val kUp = homeFaces.indexOf(upFace)
                        if (kUp < 0) continue
                        val co = ordP.indexOf(pf[kUp])
                        if (co < 0) continue
                        out.add(BigOption(h, pfl, homeCells, co))
                    }
                }
            }
            2 -> {
                val pc = pcells[0]
                val c = board[pc]
                for (h in homes) {
                    val hc = model.byPiece[h]!![0]
                    if (model.orb[hc] != model.orb[pc]) continue
                    if (c >= 0 && HOME_COLORS[hc / model.NN] != c) continue
                    out.add(BigOption(h, pcells, intArrayOf(hc)))
                }
            }
            else -> {
                for (h in homes) {
                    val hcells = model.byPiece[h]!!
                    for (pp in PERMS2) {
                        var ok = true
                        val assign = IntArray(pcells.size)
                        for (k in pcells.indices) {
                            val j = hcells[pp[k]]
                            if (model.orb[j] != model.orb[pcells[k]]) { ok = false; break }
                            val c = board[pcells[k]]
                            if (c >= 0 && HOME_COLORS[j / model.NN] != c) { ok = false; break }
                            assign[k] = j
                        }
                        if (ok) out.add(BigOption(h, pcells, assign))
                    }
                }
            }
        }
        return out
    }

    /** Bipartite matching from piece positions to distinct home pieces per orbit. */
    private fun bigMatch(
        ctx: BigContext,
        options: Array<List<BigOption>>,
        rng: java.util.Random,
    ): HashMap<Int, Int>? {
        val allowed = Array(options.size) { i -> options[i].map { it.home }.distinct() }
        val homeAt = HashMap<Int, Int>()
        val homeToPos = HashMap<Int, Int>()

        fun augment(p: Int, visited: MutableSet<Int>): Boolean {
            val hs = allowed[p].toMutableList()
            val orbitSize = ctx.model.orbitPieces[ctx.model.pieceOrbit[p]!!]!!.size
            if (orbitSize == 6) {
                // The solver's parity pre-fix must solve this orbit by search;
                // keeping it at home keeps that search short.
                hs.sortBy { if (it == p) 0 else 1 }
            } else {
                java.util.Collections.shuffle(hs, rng)
            }
            for (h in hs) {
                if (!visited.add(h)) continue
                val cur = homeToPos[h]
                if (cur == null || augment(cur, visited)) {
                    homeToPos[h] = p
                    homeAt[p] = h
                    return true
                }
            }
            return false
        }

        val order = ctx.pieceIds.toMutableList()
        java.util.Collections.shuffle(order, rng)
        for (p in order) if (!augment(p, HashSet())) return null
        return homeAt
    }

    private fun bigToggles(
        ctx: BigContext,
        options: Array<List<BigOption>>,
        homeAt: Map<Int, Int>,
    ): List<BigToggle> {
        val allowed = Array(options.size) { i -> options[i].map { it.home }.toHashSet() }
        val out = ArrayList<BigToggle>()
        for (o in ctx.orbitOrder) {
            val ps = ctx.model.orbitPieces[o]!!.sortedArray()
            var found: BigToggle? = null
            loop@ for (i in ps.indices) for (j in i + 1 until ps.size) {
                val p1 = ps[i]
                val p2 = ps[j]
                val h1 = homeAt[p1] ?: continue
                val h2 = homeAt[p2] ?: continue
                if (allowed[p1].contains(h2) && allowed[p2].contains(h1)) {
                    found = BigToggle(o, p1, p2)
                    break@loop
                }
            }
            if (found != null) out.add(found)
        }
        return out
    }

    private fun bigFinish(
        ctx: BigContext,
        board: IntArray,
        homeAt: HashMap<Int, Int>,
        options: Array<List<BigOption>>,
        pv: Int,
        reach: BigParity,
    ): IntArray? {
        if (reach.inSpan(pv)) return bigBuild(ctx, board, homeAt, options)
        val toggles = bigToggles(ctx, options, homeAt)
        if (toggles.isEmpty()) return null
        val masks = (0 until (1 shl toggles.size)).sortedBy { Integer.bitCount(it) }
        for (mask in masks) {
            if (mask == 0) continue
            var v = pv
            for (i in toggles.indices) if (mask and (1 shl i) != 0) {
                v = v xor (1 shl ctx.orbitBit[toggles[i].orbit]!!)
            }
            if (!reach.inSpan(v)) continue
            val alt = HashMap(homeAt)
            for (i in toggles.indices) if (mask and (1 shl i) != 0) {
                val t = toggles[i]
                val h1 = alt[t.p1]!!
                val h2 = alt[t.p2]!!
                alt[t.p1] = h2
                alt[t.p2] = h1
            }
            val out = bigBuild(ctx, board, alt, options) ?: continue
            return out
        }
        return null
    }

    /** Paints the assigned pieces, choosing corner twists and midge flips. */
    private fun bigBuild(
        ctx: BigContext,
        board: IntArray,
        homeAt: Map<Int, Int>,
        options: Array<List<BigOption>>,
    ): IntArray? {
        val model = ctx.model
        val out = board.copyOf()
        val cornerPids = ctx.pieceIds.filter { model.pieceKind[model.pieceOrbit[it]!!] == 0 }
        val chosen = HashMap<Int, BigOption>()
        var reach = BooleanArray(3)
        reach[0] = true
        val parent = Array(cornerPids.size) { arrayOfNulls<Pair<Int, Int>>(3) }
        val lists = ArrayList<List<BigOption>>()
        for ((i, pid) in cornerPids.withIndex()) {
            val h = homeAt[pid] ?: return null
            val opts = options[pid].filter { it.home == h }
            lists.add(opts)
            if (opts.isEmpty()) return null
            val next = BooleanArray(3)
            for (r in 0..2) if (reach[r]) for (oi in opts.indices) {
                val nr = (r + opts[oi].co) % 3
                if (!next[nr]) {
                    next[nr] = true
                    parent[i][nr] = r to oi
                }
            }
            reach = next
        }
        if (!reach[0]) return null
        var r = 0
        for (i in cornerPids.indices.reversed()) {
            val pr = parent[i][r] ?: return null
            chosen[cornerPids[i]] = lists[i][pr.second]
            r = pr.first
        }

        fun paint(pid: Int, o: BigOption) {
            for (k in o.cells.indices) out[o.cells[k]] = HOME_COLORS[o.homeCells[k] / model.NN]
        }

        for (pid in cornerPids) paint(pid, chosen[pid]!!)
        for (pid in ctx.pieceIds) {
            if (model.pieceKind[model.pieceOrbit[pid]!!] == 0) continue
            val h = homeAt[pid] ?: return null
            val o = options[pid].firstOrNull { it.home == h } ?: return null
            paint(pid, o)
        }
        if (model.n % 2 == 1) {
            var eo = bigMidgeFlip(out, model.n) ?: return null
            if (eo % 2 != 0) {
                val orbit = model.orbitPieces.entries.firstOrNull {
                    model.pieceKind[it.key] == 1 && it.value.size == 12
                }?.key ?: return null
                var flipped = false
                for (pid in model.orbitPieces[orbit]!!.sorted()) {
                    val h = homeAt[pid]!!
                    val opts = options[pid].filter { it.home == h }
                    if (opts.size < 2) continue
                    paint(pid, opts[1])
                    flipped = true
                    break
                }
                if (!flipped) return null
                eo = bigMidgeFlip(out, model.n) ?: return null
                if (eo % 2 != 0) return null
            }
        }
        for (i in board.indices) if (board[i] >= 0 && out[i] != board[i]) return null
        return out
    }

    /** Midge flip parity, read from the reduced 3x3 layer (odd sizes only). */
    private fun bigMidgeFlip(colors: IntArray, n: Int): Int? {
        val mid = (n - 1) / 2
        val board3 = IntArray(54)
        for (f in 0 until 6) for (r3 in 0..2) for (c3 in 0..2) {
            val r = when (r3) { 0 -> 0; 2 -> n - 1; else -> mid }
            val c = when (c3) { 0 -> 0; 2 -> n - 1; else -> mid }
            board3[f * 9 + r3 * 3 + c3] = colors[f * n * n + r * n + c]
        }
        val state = decodeCubies(board3, Cube(3), HOME_COLORS) ?: return null
        return state.eo.sum() % 2
    }

    private val PYRA_FACE_PERMS: List<IntArray> = buildList {
        val p = IntArray(4)
        val used = BooleanArray(4)
        fun rec(i: Int) {
            if (i == 4) { add(p.copyOf()); return }
            for (v in 0..3) if (!used[v]) {
                used[v] = true
                p[i] = v
                rec(i + 1)
                used[v] = false
            }
        }
        rec(0)
    }

    /**
     * Fills a partially painted Pyraminx with a reachable colouring. Tips and
     * the four centre pieces only twist in place; the six edges permute and
     * flip. A reachable edge state has even permutation parity and an even
     * number of flips, and all centre/tip twists are free.
     */
    fun completePyraminx(board: IntArray): IntArray? {
        if (board.size != 36) return null
        val counts = IntArray(4)
        for (c in board) {
            if (c < 0) continue
            if (c > 3 || ++counts[c] > 9) return null
        }
        for (faceColour in PYRA_FACE_PERMS) {
            val out = pyraCompleteForScheme(board, faceColour) ?: continue
            return out
        }
        return null
    }

    private fun pyraCompleteForScheme(board: IntArray, faceColour: IntArray): IntArray? {
        val centerTwist = IntArray(4)
        for (v in 0 until 4) {
            val r = pyraTwist(Pyraminx.centers[v], board, faceColour) ?: return null
            centerTwist[v] = r
        }
        val tipTwist = IntArray(4)
        for (v in 0 until 4) {
            val r = pyraTwist(Pyraminx.tips[v], board, faceColour) ?: return null
            tipTwist[v] = r
        }

        val options = Array(6) { s ->
            val edge = Pyraminx.edges[s]
            val a = edge.cells[0]
            val b = edge.cells[1]
            val list = ArrayList<Pair<Int, Int>>()
            for (p in 0 until 6) {
                val piece = Pyraminx.edges[p]
                for (ori in 0..1) {
                    val ca = faceColour[piece.faceColors[if (ori == 0) 0 else 1]]
                    val cb = faceColour[piece.faceColors[if (ori == 0) 1 else 0]]
                    if (board[a] >= 0 && board[a] != ca) continue
                    if (board[b] >= 0 && board[b] != cb) continue
                    list.add(p to ori)
                }
            }
            if (list.isEmpty()) return null
            list.sortedBy { (p, ori) -> (if (p == s) 0 else 1) * 2 + ori }
        }
        val order = (0 until 6).sortedBy { options[it].size }
        val chosenPiece = IntArray(6)
        val chosenOri = IntArray(6)
        val used = BooleanArray(6)

        fun place(i: Int, eoSum: Int): Boolean {
            if (i == 6) {
                if (eoSum % 2 != 0) return false
                return parityOfList(chosenPiece) == 0
            }
            val s = order[i]
            for ((p, ori) in options[s]) {
                if (used[p]) continue
                used[p] = true
                chosenPiece[s] = p
                chosenOri[s] = ori
                if (place(i + 1, eoSum + ori)) return true
                used[p] = false
            }
            return false
        }
        if (!place(0, 0)) return null

        val out = IntArray(36) { -1 }
        for (v in 0 until 4) pyraPaint(Pyraminx.centers[v], centerTwist[v], faceColour, out)
        for (v in 0 until 4) pyraPaint(Pyraminx.tips[v], tipTwist[v], faceColour, out)
        for (s in 0 until 6) {
            val edge = Pyraminx.edges[s]
            val piece = Pyraminx.edges[chosenPiece[s]]
            val ori = chosenOri[s]
            out[edge.cells[0]] = faceColour[piece.faceColors[if (ori == 0) 0 else 1]]
            out[edge.cells[1]] = faceColour[piece.faceColors[if (ori == 0) 1 else 0]]
        }
        for (i in board.indices) if (board[i] >= 0 && out[i] != board[i]) return null
        return out
    }

    private fun pyraTwist(piece: PyraPiece, board: IntArray, faceColour: IntArray): Int? {
        for (r in 0..2) {
            var ok = true
            for (i in piece.cells.indices) {
                val c = board[piece.cells[i]]
                if (c < 0) continue
                if (c != faceColour[piece.faceColors[(i - r + 3) % 3]]) { ok = false; break }
            }
            if (ok) return r
        }
        return null
    }

    private fun pyraPaint(piece: PyraPiece, r: Int, faceColour: IntArray, out: IntArray) {
        for (i in piece.cells.indices) {
            out[piece.cells[i]] = faceColour[piece.faceColors[(i - r + 3) % 3]]
        }
    }
}
