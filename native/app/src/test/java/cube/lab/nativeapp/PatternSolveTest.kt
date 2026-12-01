package cube.lab.nativeapp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.Random

/**
 * Cube and Pyraminx patterns must be reachable from any legal input. The app
 * composes a finished-cube solve with the pattern algorithm; these tests drive
 * the same pure helpers without an Android context.
 */
class PatternSolveTest {
    @Before
    fun load() {
        val bytes = File("src/main/assets/cube3.bin").readBytes()
        assertTrue(Kociemba.loadFromBytes(bytes))
    }

    private fun checkCubePattern(cube: Cube, input: IntArray, q: Int, n: Int, label: String) {
        val target = patternBoard(n, q)
        val alg = patternMoves(n, q)
        // Big cubes can only recover the physical scheme after finishing the
        // input, so the expected board comes from that solved frame there.
        val solvedLeg = if (n >= 4) solveBigToSolved(cube, input, n) else null
        val expected = if (n >= 4) {
            assertNotNull("$label: input could not be solved", solvedLeg)
            targetInSolvedScheme(cube, cube.apply(input, solvedLeg!!), target)
        } else {
            targetInInputScheme(cube, input, target, n)
        }
        assertNotNull("$label: target scheme could not be read", expected)
        val solution = solvePatternShort(cube, input, target, alg, n)
        assertNotNull("$label: no solution", solution)
        assertTrue(
            "$label: expected board mismatch",
            solution!!.expected.contentEquals(expected!!),
        )
        assertTrue(
            "$label: solution does not reach the target in the input scheme",
            cube.apply(input, solution.moves).contentEquals(expected),
        )
    }

    @Test
    fun solvedRotatedBigCubeUsesShortPatternAlgorithm() {
        for (n in 4..7) {
            val cube = Cube(n)
            for (r in 1 until ROTATION_SCHEMES.size) {
                val input = recolourToScheme(cube.solved(), ROTATION_SCHEMES[r])
                for (q in 1..2) {
                    val target = patternBoard(n, q)
                    val alg = patternMoves(n, q)
                    val solution = solvePatternShort(cube, input, target, alg, n)
                    assertNotNull("$n x $n rotation $r -> $q: no solution", solution)
                    assertTrue(
                        "$n x $n rotation $r -> $q: solved input must use the short algorithm",
                        solution!!.moves.size <= alg.size,
                    )
                    assertTrue(
                        "$n x $n rotation $r -> $q: wrong target",
                        cube.apply(input, solution.moves).contentEquals(solution.expected),
                    )
                }
            }
        }
    }

    @Test
    fun cubePatternsSolveFromAnyInput() {
        val random = Random(20261201)
        for (n in 2..7) {
            val cube = Cube(n)
            val names = patternNames(n)

            // Solved input into every pattern.
            for (q in 1 until names.size) {
                checkCubePattern(cube, cube.solved(), q, n, "solved ${n}x$n -> ${names[q]}")
            }

            // Every catalogue pattern as the input.
            for (p in 1 until names.size) {
                val input = patternBoard(n, p)
                val q = if (p + 1 < names.size) p + 1 else 1
                checkCubePattern(cube, input, q, n, "${names[p]} ${n}x$n -> ${names[q]}")
            }

            // Random scrambles.
            repeat(3) { trial ->
                val input = randomScramble(cube, 10 + n * 2).first
                val q = 1 + random.nextInt(names.size - 1)
                checkCubePattern(cube, input, q, n, "scramble $trial ${n}x$n -> ${names[q]}")
            }

            // A whole-cube colour rotation of the solved state.
            val rotated = recolourToScheme(cube.solved(), ROTATION_SCHEMES[7])
            assertFalse("rotated scheme must differ from home", rotated.contentEquals(cube.solved()))
            val q = 1 + random.nextInt(names.size - 1)
            checkCubePattern(cube, rotated, q, n, "rotated ${n}x$n -> ${names[q]}")
        }
    }

    @Test
    fun pyraminxPatternsAreLegalAndDistinct() {
        val names = pyraPatternNames()
        assertTrue("expected at least five named patterns", names.size >= 6)
        val seen = HashSet<String>()
        for (i in names.indices) {
            val board = pyraPatternBoard(i)
            assertNotNull("${names[i]} is not a legal Pyraminx", pyraFaceColours(board))
            assertTrue("${names[i]} duplicates an earlier pattern", seen.add(board.joinToString(",")))
            if (i == 0) {
                assertTrue("Solved must be the identity", Pyraminx.isSolved(board))
                assertTrue("Solved must have no moves", pyraPatternMoves(i).isEmpty())
            } else {
                assertFalse("${names[i]} must differ from solved", Pyraminx.isSolved(board))
                assertTrue("${names[i]} has no algorithm", pyraPatternMoves(i).isNotEmpty())
                assertTrue(
                    "${names[i]} algorithm does not solve back",
                    Pyraminx.isSolved(applyPyra(board, invPyraSeq(pyraPatternMoves(i)))),
                )
            }
        }
    }

    private fun pyraScramble(random: Random, length: Int): IntArray {
        var board = Pyraminx.solvedColors()
        var prev = '\u0000'
        var count = 0
        while (count < length) {
            val key = Pyraminx.turnKeys[random.nextInt(Pyraminx.turnKeys.size)]
            if (key[0] == prev) continue
            prev = key[0]
            board = Pyraminx.applyPerm(board, Pyraminx.moves[key]!!.perm)
            count++
        }
        return board
    }

    @Test
    fun pyraminxPatternsSolveFromRandomScrambles() {
        val random = Random(20261201)
        val names = pyraPatternNames()

        // A different sticker palette exercises the colour-scheme remap.
        val palette = intArrayOf(2, 0, 3, 1)
        for (q in 1 until names.size) {
            val target = pyraPatternBoard(q)
            val alg = pyraPatternMoves(q)
            checkPyra("${names[q]} from solved", Pyraminx.solvedColors(), target, alg)
            repeat(3) { trial ->
                val input = pyraScramble(random, 15 + trial)
                checkPyra("${names[q]} trial $trial", input, target, alg)
            }
            val recoloured = pyraScramble(random, 18).map { palette[it] }.toIntArray()
            checkPyra("${names[q]} recoloured", recoloured, target, alg)
        }
    }

    private fun checkPyra(label: String, input: IntArray, target: IntArray, alg: List<String>) {
        val expected = pyraTargetInInputScheme(input, target)
        assertNotNull("$label: target scheme could not be read", expected)
        val moves = solvePyraInto(input, target, alg)
        assertNotNull("$label: no solution", moves)
        assertTrue(
            "$label: solution does not reach the target in the input scheme",
            applyPyra(input, moves!!).contentEquals(expected!!),
        )
    }
}
