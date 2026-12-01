package cube.lab.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.Random

class InputFillTest {
    @Before
    fun load() {
        val bytes = File("src/main/assets/cube3.bin").readBytes()
        assertTrue(Kociemba.loadFromBytes(bytes))
    }

    private fun preserved(partial: IntArray, full: IntArray) {
        for (i in partial.indices) if (partial[i] >= 0) {
            assertEquals("cell $i changed", partial[i], full[i])
        }
    }

    private fun scrambleMoves(cubeSize: Int, count: Int, seed: Long): List<String> {
        val rnd = Random(seed)
        val faces = listOf("U", "D", "F", "B", "R", "L")
        val out = ArrayList<String>()
        var prev = ""
        while (out.size < count) {
            val f = faces[rnd.nextInt(faces.size)]
            if (f == prev) continue
            prev = f
            out.add(f + listOf("", "2", "'")[rnd.nextInt(3)])
        }
        return out
    }

    private fun legalSmall(n: Int, board: IntArray): Boolean {
        val cube = Cube(n)
        if (cube.isSolved(board)) return true
        if (board.any { it < 0 }) return false
        return patternPossible(board, n)
    }

    private fun legalBig(n: Int, board: IntArray): Boolean {
        val cube = Cube(n)
        if (cube.isSolved(board)) return true
        if (board.any { it < 0 }) return false
        val perm = BigCube.inferHomePerm(cube, board) ?: return false
        val mapped = BigCube.mapToHome(board, perm) ?: return false
        return BigCube.solve(cube, mapped) != null
    }

    @Test
    fun smallCubesCompleteFiveHundredPartialsEach() {
        for (n in 2..3) {
            val cube = Cube(n)
            val rnd = Random(1000L + n)
            repeat(500) { t ->
                val moves = scrambleMoves(n, 10 + n * 4, 50_000L + t * 17L + n)
                val board = cube.apply(cube.solved(), moves)
                val partial = board.copyOf()
                for (i in partial.indices) if (rnd.nextDouble() < 0.45) partial[i] = -1
                val out = InputFill.complete(n, partial)
                assertNotNull("${n}x$n partial $t did not complete", out)
                preserved(partial, out!!)
                assertTrue("${n}x$n completion $t is not legal", legalSmall(n, out))
            }
        }
    }

    private fun mirrorScheme(): IntArray {
        // Swaps the R/L face colours: preserves opposite pairs, not a rotation.
        val mirror = intArrayOf(4, 0, 1, 3, 5, 2)
        assertFalse("test needs a mirrored scheme", ROTATION_SCHEMES.any { it.contentEquals(mirror) })
        return mirror
    }

    @Test
    fun mirroredThreeByThreeCompletes() {
        val cube = Cube(3)
        val scheme = mirrorScheme()
        val rnd = Random(4242)
        repeat(20) { t ->
            val base = recolourToScheme(cube.solved(), scheme)
            val board = cube.apply(base, scrambleMoves(3, 12, 900L + t))
            val partial = board.copyOf()
            for (i in partial.indices) if (rnd.nextDouble() < 0.5) partial[i] = -1
            val out = InputFill.complete(3, partial)
            assertNotNull("mirror 3x3 partial $t did not complete", out)
            preserved(partial, out!!)
            val state = decodeCubies(out, cube, scheme)
            assertNotNull("mirror 3x3 completion $t does not decode", state)
            assertTrue("mirror 3x3 completion $t is not legal", Kociemba.isValid3(state!!))
        }
    }

    @Test
    fun mirroredTwoByTwoCompletes() {
        val cube = Cube(2)
        val scheme = mirrorScheme()
        val rnd = Random(4343)
        repeat(20) { t ->
            val base = recolourToScheme(cube.solved(), scheme)
            val board = cube.apply(base, scrambleMoves(2, 8, 1100L + t))
            val partial = board.copyOf()
            for (i in partial.indices) if (rnd.nextDouble() < 0.5) partial[i] = -1
            val out = InputFill.complete(2, partial)
            assertNotNull("mirror 2x2 partial $t did not complete", out)
            preserved(partial, out!!)
            val state = decodeCubies(out, cube, scheme)
            assertNotNull("mirror 2x2 completion $t does not decode", state)
            assertTrue("mirror 2x2 corners not solvable", Kociemba.solveCorners(state!!.cp, state.co) != null)
        }
    }

    @Test
    fun thirtyFourStickerThreeByThreeIsFast() {
        val cube = Cube(3)
        val board = cube.apply(cube.solved(), scrambleMoves(3, 20, 777L))
        val partial = IntArray(54) { -1 }
        for (f in 0 until 6) {
            partial[f * 9 + 4] = board[f * 9 + 4] // centres
            for (r in intArrayOf(0, 2)) for (c in intArrayOf(0, 2)) {
                partial[f * 9 + r * 3 + c] = board[f * 9 + r * 3 + c] // all corners
            }
        }
        for (i in 0 until 4) partial[i * 2 + 1] = board[i * 2 + 1] // four edges
        assertEquals(34, partial.count { it >= 0 })
        val start = System.nanoTime()
        val out = InputFill.complete(3, partial)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertNotNull("34-sticker 3x3 did not complete", out)
        preserved(partial, out!!)
        assertTrue("34-sticker completion is not legal", patternPossible(out, 3))
        assertTrue("34-sticker 3x3 took ${ms}ms", ms < 2000)
    }

    @Test
    fun pyraminxCompletesScrambledPartials() {
        val solved = Pyraminx.solvedColors()
        val keys = Pyraminx.mainKeys
        val rnd = Random(555)
        repeat(12) { t ->
            var board = solved.copyOf()
            repeat(12) {
                val move = keys[rnd.nextInt(keys.size)]
                board = Pyraminx.applyPerm(board, Pyraminx.moves[move]!!.perm)
            }
            val partial = board.copyOf()
            for (i in partial.indices) if (rnd.nextDouble() < 0.5) partial[i] = -1
            val out = InputFill.completePyraminx(partial)
            assertNotNull("Pyraminx partial $t did not complete", out)
            preserved(partial, out!!)
            assertNotNull("Pyraminx completion $t is not solvable", Pyraminx.solve(out).moves)
        }
    }

    @Test
    fun bigCubesCompletePartialScrambles() {
        for (n in 4..7) {
            val cube = Cube(n)
            val nn = n * n
            val rnd = Random(7000L + n)

            // Empty.
            val empty = InputFill.complete(n, IntArray(6 * nn) { -1 })
            assertNotNull("empty $n did not complete", empty)
            assertTrue("empty $n is not solved", cube.isSolved(empty!!))

            // One full face, two valid faces (opposite and adjacent), partial faces.
            val board = cube.apply(cube.solved(), scrambleMoves(n, 30 + n * 4, 8000L + n))
            for (faces in listOf(listOf(0), listOf(0, 1), listOf(0, 2))) {
                val partial = IntArray(board.size) { -1 }
                for (f in faces) for (k in 0 until nn) partial[f * nn + k] = board[f * nn + k]
                val out = InputFill.complete(n, partial)
                assertNotNull("$n faces $faces did not complete", out)
                preserved(partial, out!!)
                assertTrue("$n faces $faces completion is not legal", legalBig(n, out))
            }
            val partialFaces = IntArray(board.size) { -1 }
            for (f in intArrayOf(0, 0, 2, 2)) {
                for (k in 0 until nn) if ((k + f) % 2 == 0) partialFaces[f * nn + k] = board[f * nn + k]
            }
            val pfOut = InputFill.complete(n, partialFaces)
            assertNotNull("$n partial faces did not complete", pfOut)
            preserved(partialFaces, pfOut!!)
            assertTrue("$n partial faces completion is not legal", legalBig(n, pfOut))

            // Partial solved stays solved.
            val solvedPartial = cube.solved()
            for (i in solvedPartial.indices) if (rnd.nextDouble() < 0.3) solvedPartial[i] = -1
            val solvedOut = InputFill.complete(n, solvedPartial)
            assertNotNull("$n partial solved did not complete", solvedOut)
            preserved(solvedPartial, solvedOut!!)
            assertTrue("$n partial solved did not stay solved", cube.isSolved(solvedOut))

            // Legal scramble with 40% and 60% of the stickers masked out.
            for (blankProb in listOf(0.4, 0.6)) repeat(2) { t ->
                val scramble = cube.apply(cube.solved(), scrambleMoves(n, 30 + n * 4, 9000L + n * 100 + t))
                val partial = scramble.copyOf()
                for (i in partial.indices) if (rnd.nextDouble() < blankProb) partial[i] = -1
                val out = InputFill.complete(n, partial)
                assertNotNull("$n masked scramble $t/$blankProb did not complete", out)
                preserved(partial, out!!)
                assertTrue("$n masked scramble $t/$blankProb completion is not legal", legalBig(n, out))
            }

            // Genuinely impossible: an edge piece with opposite colours.
            val model = BigModel(n)
            val wing = model.pieces.first { model.pieceKind[model.pieceOrbit[it.id]!!] == 1 }
            val impossible = IntArray(6 * nn) { -1 }
            impossible[wing.stickers[0]] = 0
            impossible[wing.stickers[1]] = 4
            assertNull("$n accepted an impossible edge", InputFill.complete(n, impossible))
        }
    }
}
