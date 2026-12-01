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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Regressions from the solver audit: schemes, shared state and dead fallbacks. */
class SolverAuditRegressionTest {
    private val cube2 = Cube(2)
    private val cube3 = Cube(3)

    @Before
    fun load() {
        val bytes = File("src/main/assets/cube3.bin").readBytes()
        assertTrue(Kociemba.loadFromBytes(bytes))
    }

    private fun randomMoves(rnd: Random, count: Int): List<String> {
        val out = ArrayList<String>(count)
        var prev = ""
        repeat(count) {
            var face: String
            do {
                face = FACE_KEYS[rnd.nextInt(6)]
            } while (face == prev)
            prev = face
            out.add(face + arrayOf("", "2", "'")[rnd.nextInt(3)])
        }
        return out
    }

    private fun faceBoardOf(colors: IntArray, scheme: IntArray, size: Int): IntArray {
        val faceOf = IntArray(6) { -1 }
        scheme.forEachIndexed { f, c -> faceOf[c] = f }
        return IntArray(size) { faceOf[colors[it]] }
    }

    @Test
    fun mirrored2x2SchemesSolveSolvedAndScrambled() {
        val solved = IntArray(24) { it / 4 }
        // Includes reflections and relabellings outside the 24 proper rotations.
        val perms = listOf(
            intArrayOf(0, 1, 2, 3, 4, 5),
            intArrayOf(1, 0, 2, 3, 4, 5),
            intArrayOf(0, 2, 1, 3, 4, 5),
            intArrayOf(0, 1, 2, 3, 5, 4),
            intArrayOf(2, 1, 0, 3, 4, 5),
            intArrayOf(5, 4, 3, 2, 1, 0),
            intArrayOf(0, 1, 2, 4, 5, 3),
            intArrayOf(2, 4, 0, 5, 1, 3),
            // Exact relabellings that the old 24-rotation inference rejected.
            intArrayOf(1, 2, 0, 3, 5, 4),
            intArrayOf(1, 2, 0, 4, 3, 5),
        )
        val rnd = Random(9_002)
        val boards = ArrayList<IntArray>()
        boards.add(solved)
        repeat(20) { boards.add(cube2.apply(solved, randomMoves(rnd, 8 + rnd.nextInt(10)))) }

        for (perm in perms) for (board in boards) {
            val relabelled = IntArray(24) { perm[board[it]] }
            val scheme = infer2x2Scheme(cube2, relabelled)
            assertNotNull("2x2 scheme not inferred for ${perm.joinToString("")}", scheme)
            assertNull(diagnoseCube(cube2, relabelled, 2))
            val faceBoard = faceBoardOf(relabelled, scheme!!, 24)
            val phases = Human2.solve(faceBoard)
            assertNotNull("2x2 not solved for ${perm.joinToString("")}", phases)
            assertTrue(
                "2x2 solution did not solve the relabelled board",
                cube2.isSolved(cube2.apply(relabelled, phases!!.flatMap { it.moves })),
            )
        }
    }

    @Test(timeout = 180_000)
    fun overlappingSolvesDoNotInterfere() {
        Pyraminx.buildDistances()
        val threads = 6
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val error = AtomicReference<Throwable?>()
        repeat(threads) { t ->
            pool.execute {
                try {
                    start.await()
                    val rnd = Random(8_800L + t)
                    repeat(8) { i ->
                        when ((t + i) % 4) {
                            0 -> {
                                val board = cube3.apply(IntArray(54) { it / 9 }, randomMoves(rnd, 18))
                                val state = decodeCubies(board, cube3, intArrayOf(0, 1, 2, 3, 4, 5))
                                assertNotNull("3x3 concurrent decode", state)
                                val moves = Kociemba.solveCube(state!!)
                                assertNotNull("3x3 concurrent solve", moves)
                                assertTrue("3x3 concurrent verify", cube3.isSolved(cube3.apply(board, moves!!)))
                            }
                            1 -> {
                                val cube = Cube(4)
                                val board = cube.apply(cube.solved(), randomMoves(rnd, 40))
                                val moves = BigCube.solve(cube, board)
                                assertNotNull("4x4 concurrent solve", moves)
                                assertTrue("4x4 concurrent verify", cube.isSolved(cube.apply(board, moves!!)))
                            }
                            2 -> {
                                val board = cube2.apply(IntArray(24) { it / 4 }, randomMoves(rnd, 10))
                                val phases = Human2.solve(board)
                                assertNotNull("2x2 concurrent solve", phases)
                                assertTrue(
                                    "2x2 concurrent verify",
                                    cube2.apply(board, phases!!.flatMap { it.moves }).contentEquals(IntArray(24) { it / 4 }),
                                )
                            }
                            else -> {
                                var board = Pyraminx.solvedColors()
                                repeat(14) {
                                    val key = Pyraminx.turnKeys[rnd.nextInt(Pyraminx.turnKeys.size)]
                                    board = Pyraminx.applyPerm(board, Pyraminx.moves[key]!!.perm)
                                }
                                val phases = HumanPyra.solve(board)
                                assertNotNull("Pyraminx concurrent solve", phases)
                                var out = board
                                for (key in phases!!.flatMap { it.moves }) {
                                    out = Pyraminx.applyPerm(out, Pyraminx.moves[key]!!.perm)
                                }
                                assertTrue("Pyraminx concurrent verify", Pyraminx.isSolved(out))
                            }
                        }
                    }
                } catch (t: Throwable) {
                    error.compareAndSet(null, t)
                } finally {
                    done.countDown()
                }
            }
        }
        start.countDown()
        assertTrue("concurrent solves timed out", done.await(150, TimeUnit.SECONDS))
        pool.shutdownNow()
        error.get()?.let { throw AssertionError("concurrent solver failure", it) }
    }

    @Test
    fun human3FallsBackOnRotatedScheme() {
        val solved = IntArray(54) { it / 9 }
        val rnd = Random(3_141)
        var fallbacks = 0
        repeat(20) { i ->
            val board = cube3.apply(solved, randomMoves(rnd, 20))
            val rot = ROTATION_SCHEMES[1 + rnd.nextInt(ROTATION_SCHEMES.size - 1)]
            val rotated = IntArray(54) { rot[board[it]] }
            val phases = Human3.solve(rotated)
            assertNotNull("3x3 rotated scheme #$i: no solution", phases)
            val flat = phases!!.flatMap { it.moves }
            assertTrue("3x3 rotated scheme #$i: not solved", cube3.isSolved(cube3.apply(rotated, flat)))
            if (phases.any { it.alg == "Kociemba" }) fallbacks++
        }
        assertTrue("fallback path never exercised", fallbacks > 0)
    }

    @Test
    fun kociembaRetrySolvesAfterFirstAttemptBudget() {
        val state = CubieState(
            intArrayOf(3, 2, 1, 0, 7, 6, 5, 4),
            IntArray(8),
            IntArray(12) { it },
            IntArray(12),
        )
        val moves = Kociemba.solveCube(state, 1L, 120_000_000L)
        assertNotNull("retry did not solve the pure corner swap", moves)
        assertTrue("retry result is not a solution", isSolvedState(applyState(state, moves!!)))
    }

    private fun applyState(s: CubieState, names: List<String>): CubieState {
        var cur = s
        for (name in names) {
            val one = decodeCubies(cube3.apply(cube3.solved(), cube3.move(name)), cube3, HOME_COLORS)!!
            cur = composeStates(cur, one)
        }
        return cur
    }

    private fun isSolvedState(s: CubieState): Boolean =
        (0 until 8).all { s.cp[it] == it && s.co[it] == 0 } &&
            (0 until 12).all { s.ep[it] == it && s.eo[it] == 0 }

    @Test
    fun twoByTwoDiagnosticsNeverMentionCentres() {
        val solved = IntArray(24) { it / 4 }
        val twisted = solved.copyOf()
        val facelets = buildCubieMap(cube2).corners[0].facelets
        val first = twisted[facelets[0]]
        twisted[facelets[0]] = twisted[facelets[1]]
        twisted[facelets[1]] = twisted[facelets[2]]
        twisted[facelets[2]] = first
        val issue = diagnoseCube(cube2, twisted, 2)
        assertNotNull("twisted 2x2 corner not diagnosed", issue)
        assertFalse("2x2 diagnostic mentions centres: ${issue!!.message}", issue.message.contains("centre", ignoreCase = true))
    }
}
