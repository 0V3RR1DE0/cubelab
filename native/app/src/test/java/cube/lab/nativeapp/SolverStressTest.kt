package cube.lab.nativeapp

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.Random

/**
 * Catalogue-level acceptance: every legal input must produce a verified
 * solution for 2x2-7x7 and the Pyraminx, through the same entry points the app
 * uses. Counts and timings are printed so a regression is visible in CI logs.
 */
class SolverStressTest {
    private val classicPatterns = listOf(
        "Checkerboard" to listOf("R2", "L2", "U2", "D2", "F2", "B2"),
        "Six spots" to listOf("U", "D'", "R", "L'", "F", "B'", "U", "D'"),
        "Cube in a cube" to listOf(
            "F", "L", "F", "U'", "R", "U", "F2", "L2", "U'", "L'", "B", "D'", "B'", "L2", "U",
        ),
        "Cube in a cube in a cube" to listOf(
            "U'", "L'", "U'", "F'", "R2", "B'", "R", "F", "U", "B2", "U", "B'", "L", "U'", "F", "U", "R", "F'",
        ),
        "Anaconda" to listOf("L", "U", "B'", "U'", "R", "L'", "B", "R'", "F", "B'", "D", "R", "D'", "F'"),
        "Cross" to listOf("U", "F", "B'", "L2", "U2", "L2", "F'", "B", "U2", "L2", "U"),
        "Four spots" to listOf("F2", "B2", "U", "D'", "R2", "L2", "U", "D'"),
        "Superflip" to listOf(
            "U", "R2", "F", "B", "R", "B2", "R", "U2", "L", "B2", "R", "U'", "D'", "R2", "F", "R'", "L", "B2", "U2", "F2",
        ),
        "Tetris" to listOf("L", "R", "F", "B", "U'", "D'", "L'", "R'"),
        "Vertical stripes" to listOf("F", "U", "F", "R", "L2", "B", "D'", "R", "D2", "L", "D'", "B", "R2", "L", "F", "U", "F"),
    )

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

    private fun check(cube: Cube, board: IntArray, moves: List<String>, label: String) {
        assertNotNull("$label: no solution", moves)
        val out = cube.apply(board, moves)
        assertTrue("$label: solution does not solve the board", cube.isSolved(out))
        assertTrue("$label: solution does not reach the HOME scheme", out.contentEquals(cube.solved()))
    }

    @Test
    fun randomCubes2And3Solve() {
        run {
            val cube = Cube(2)
            val solved = IntArray(24) { it / 4 }
            val rnd = Random(20_261_201L)
            val t0 = System.nanoTime()
            repeat(200) { i ->
                val board = cube.apply(solved, randomMoves(rnd, 8 + rnd.nextInt(13)))
                val phases = Human2.solve(board)
                assertNotNull("2x2 #$i: no solution", phases)
                val flat = phases!!.flatMap { it.moves }
                assertTrue("2x2 #$i: not solved", cube.apply(board, flat).contentEquals(solved))
            }
            println("STRESS 2x2: 200 solves in ${(System.nanoTime() - t0) / 1_000_000}ms")
        }
        run {
            val cube = Cube(3)
            val solved = IntArray(54) { it / 9 }
            val rnd = Random(30_303_303L)
            val t0 = System.nanoTime()
            repeat(200) { i ->
                val board = cube.apply(solved, randomMoves(rnd, 15 + rnd.nextInt(16)))
                val phases = Human3.solve(board)
                assertNotNull("3x3 #$i: no solution", phases)
                val flat = phases!!.flatMap { it.moves }
                assertTrue("3x3 #$i: not solved", cube.apply(board, flat).contentEquals(solved))
            }
            println("STRESS 3x3: 200 solves in ${(System.nanoTime() - t0) / 1_000_000}ms")
        }
    }

    @Test
    fun randomBigCubes200Each() {
        for (n in 4..7) {
            val cube = Cube(n)
            val rnd = Random(4_000L + n * 1000)
            val t0 = System.nanoTime()
            var worst = 0L
            repeat(200) { i ->
                val board = cube.apply(cube.solved(), randomMoves(rnd, 40 + n * 5))
                val s0 = System.nanoTime()
                val moves = BigCube.solve(cube, board)
                worst = maxOf(worst, (System.nanoTime() - s0) / 1_000_000)
                check(cube, board, moves ?: emptyList(), "${n}x$n random #$i")
            }
            println("STRESS ${n}x$n random: 200 solves in ${(System.nanoTime() - t0) / 1_000_000}ms worst=${worst}ms")
        }
    }

    @Test
    fun everyCataloguePatternBoardSolves() {
        for (n in 4..7) {
            val cube = Cube(n)
            val names = patternNames(n)
            val t0 = System.nanoTime()
            for (i in names.indices) {
                val board = patternBoard(n, i)
                val moves = BigCube.solve(cube, board)
                check(cube, board, moves ?: emptyList(), "${n}x$n pattern ${names[i]}")
            }
            println("STRESS ${n}x$n patterns: ${names.size} boards in ${(System.nanoTime() - t0) / 1_000_000}ms")
        }
    }

    @Test
    fun allClassicPatternPairsPerSize() {
        for (n in 4..7) {
            val cube = Cube(n)
            val solved = cube.solved()
            val boards = classicPatterns.map { (_, moves) -> cube.apply(solved, moves) }
            // Solve each board once; every ordered pair then uses the same verified legs.
            val legs = boards.mapIndexed { i, board ->
                val moves = BigCube.solve(cube, board)
                check(cube, board, moves ?: emptyList(), "${n}x$n classic ${classicPatterns[i].first}")
                moves!!
            }
            val t0 = System.nanoTime()
            var pairs = 0
            for (i in boards.indices) for (j in boards.indices) {
                val all = legs[i] + invSeq(legs[j])
                assertTrue(
                    "${n}x$n pair ${classicPatterns[i].first} <- ${classicPatterns[j].first}",
                    cube.apply(boards[i], all).contentEquals(boards[j]),
                )
                pairs++
            }
            println("STRESS ${n}x$n pattern pairs: $pairs verified in ${(System.nanoTime() - t0) / 1_000_000}ms")
        }
    }

    @Test
    fun verticalStripes5To7Regression() {
        val alg = "F U F R L2 B D' R D2 L D' B R2 L F U F".split(" ")
        for (n in 5..7) {
            val cube = Cube(n)
            val board = cube.apply(cube.solved(), alg)
            val moves = BigCube.solve(cube, board)
            check(cube, board, moves ?: emptyList(), "${n}x$n vertical stripes")
        }
    }

    @Test
    fun rotatedColourSchemes() {
        for (n in 4..7) {
            val cube = Cube(n)
            val rnd = Random(7_000L + n)
            val baseBoards = ArrayList<IntArray>()
            baseBoards.add(cube.apply(cube.solved(), randomMoves(rnd, 30 + n * 5)))
            baseBoards.add(patternBoard(n, 1))
            baseBoards.add(cube.apply(cube.solved(), classicPatterns.last().second))
            val t0 = System.nanoTime()
            var solves = 0
            for (board in baseBoards) {
                val basePerm = BigCube.inferHomePerm(cube, board)
                assertNotNull("${n}x$n: HOME scheme not inferred", basePerm)
                val baseMapped = BigCube.mapToHome(board, basePerm!!)
                val baseMoves = BigCube.solve(cube, baseMapped)
                check(cube, baseMapped, baseMoves ?: emptyList(), "${n}x$n rotation base")
                for (rot in ROTATION_SCHEMES) {
                    val rotated = IntArray(board.size) { rot[board[it]] }
                    val mapped = BigCube.inferHomeBoard(cube, rotated)
                    assertNotNull("${n}x$n rotated scheme not inferred", mapped)
                    val mappedBoard = mapped!!
                    val moves = if (mappedBoard.contentEquals(baseMapped)) baseMoves!! else {
                        BigCube.solve(cube, mappedBoard) ?: emptyList()
                    }
                    assertTrue(
                        "${n}x$n rotated scheme not solved",
                        cube.isSolved(cube.apply(rotated, moves)),
                    )
                    solves++
                }
            }
            println("STRESS ${n}x$n rotations: $solves verified in ${(System.nanoTime() - t0) / 1_000_000}ms")
        }
    }

    @Test
    fun pyraminx500Scrambles() {
        val solved = Pyraminx.solvedColors()
        val rnd = Random(50_005L)
        val t0 = System.nanoTime()
        var worst = 0L
        repeat(500) { i ->
            val scramble = ArrayList<String>()
            val length = 15 + rnd.nextInt(11)
            while (scramble.size < length) {
                val key = Pyraminx.turnKeys[rnd.nextInt(Pyraminx.turnKeys.size)]
                if (scramble.lastOrNull()?.get(0) == key[0]) continue
                scramble.add(key)
            }
            var board = solved
            for (key in scramble) board = Pyraminx.applyPerm(board, Pyraminx.moves[key]!!.perm)
            val s0 = System.nanoTime()
            val phases = HumanPyra.solve(board)
            worst = maxOf(worst, (System.nanoTime() - s0) / 1_000_000)
            assertNotNull("Pyraminx #$i: no solution", phases)
            var out = board
            for (key in phases!!.flatMap { it.moves }) out = Pyraminx.applyPerm(out, Pyraminx.moves[key]!!.perm)
            assertTrue("Pyraminx #$i: not solved", Pyraminx.isSolved(out))
        }
        println("STRESS Pyraminx: 500 solves in ${(System.nanoTime() - t0) / 1_000_000}ms worst=${worst}ms")
    }
}
