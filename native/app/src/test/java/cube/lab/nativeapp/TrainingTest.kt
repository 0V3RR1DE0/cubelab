package cube.lab.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TrainingTest {

    // ------------------------------------------------------------ content

    @Test
    fun contentHasAtLeastOneLessonPerMethod() {
        val ids = TrainingContent.lessons.map { it.id }.toSet()
        val required = setOf(
            // 2x2 Ortega
            "ortega.first-face",
            "ortega.oll.sune",
            "ortega.oll.antisune",
            "ortega.oll.h",
            "ortega.oll.pi",
            "ortega.oll.t",
            "ortega.oll.u",
            "ortega.oll.l",
            "ortega.pbl.adj",
            "ortega.pbl.diag",
            // 3x3 beginner LBL
            "lbl.cross",
            "lbl.corners",
            "lbl.second.right",
            "lbl.second.left",
            "lbl.yellow-cross",
            "lbl.yellow-corners.sune",
            "lbl.yellow-corners.antisune",
            "lbl.permute-corners.aa",
            "lbl.permute-corners.ab",
            "lbl.permute-edges.ua",
            "lbl.permute-edges.ub",
            // 3x3 CFOP
            "cfop.cross",
            "cfop.f2l",
            "cfop.oll.edges",
            "cfop.oll.corners",
            "cfop.pll.t",
            "cfop.pll.y",
            "cfop.pll.ua",
            "cfop.pll.ub",
            "cfop.pll.h",
            "cfop.pll.z",
            // 4x4-7x7 reduction
            "big.centres",
            "big.edge-pairing",
            "big.3x3",
            "big.parity.oll",
            "big.parity.pll",
            // Pyraminx LBL
            "pyra.centres",
            "pyra.first-layer",
            "pyra.ll.sune",
            "pyra.ll.antisune",
            "pyra.ll.two-flip",
            "pyra.ll.unsexy-r",
            "pyra.ll.unsexy-l",
            "pyra.tips",
        )
        assertEquals("missing lessons: ${required - ids}", emptySet<String>(), required - ids)
        assertEquals(
            listOf("2×2 Ortega", "3×3 Beginner LBL", "3×3 CFOP", "4×4–7×7 Reduction", "Pyraminx LBL"),
            TrainingContent.tracks.map { it.first },
        )
        TrainingContent.tracks.forEach { (track, lessons) ->
            assertTrue("track $track has no lessons", lessons.isNotEmpty())
        }
    }

    @Test
    fun everyLessonHasNonBlankTextAndAnAlgorithm() {
        for (lesson in TrainingContent.lessons) {
            assertTrue(lesson.id, lesson.puzzle.isNotBlank())
            assertTrue(lesson.id, lesson.title.isNotBlank())
            assertTrue(lesson.id, lesson.goal.isNotBlank())
            assertTrue(lesson.id, lesson.algorithmName.isNotBlank())
            assertTrue(lesson.id, lesson.moves.isNotBlank())
            assertTrue(lesson.id, lesson.explanation.isNotBlank())
            assertTrue(lesson.id, lesson.commonMistake.isNotBlank())
        }
        assertEquals(
            TrainingContent.lessons.size,
            TrainingContent.lessons.map { it.id }.toSet().size,
        )
        assertEquals(
            5,
            TrainingContent.lessons.count { it.id.startsWith("pyra.ll.") },
        )
    }

    @Test
    fun parityLessonsUseTheStandardAlgorithms() {
        val byId = TrainingContent.lessons.associateBy { it.id }
        assertEquals(
            "Rw2 B2 U2 Lw U2 Rw' U2 Rw U2 F2 Rw F2 Lw' B2 Rw2",
            byId.getValue("big.parity.oll").moves,
        )
        assertEquals("2R2 U2 2R2 Uw2 2R2 Uw2", byId.getValue("big.parity.pll").moves)
    }

    // ------------------------------------------------------------ algorithms

    private val cube2 = Cube(2)
    private val cube3 = Cube(3)
    private val cube4 = Cube(4)
    private val solved2 = cube2.solved()
    private val solved3 = cube3.solved()
    private val solved4 = cube4.solved()

    private fun lesson(id: String): Lesson = TrainingContent.lessons.first { it.id == id }

    private fun movesOf(id: String): List<String> = lesson(id).moves.split(' ').filter { it.isNotBlank() }

    private fun faceSolid(board: IntArray, face: Int, n: Int): Boolean {
        val base = face * n * n
        return (1 until n * n).all { board[base + it] == board[base] }
    }

    @Test
    fun everyLessonUsesMovesTheEngineCanRead() {
        for (lesson in TrainingContent.lessons) {
            val moves = lesson.moves.split(' ').filter { it.isNotBlank() }
            assertTrue("${lesson.id} has no moves", moves.isNotEmpty())
            for (move in moves) {
                if (lesson.puzzle == "Pyraminx LBL") {
                    assertTrue("${lesson.id}: '$move'", Pyraminx.moves.containsKey(move))
                } else {
                    assertNotNull("${lesson.id}: '$move'", parseMove(move))
                }
            }
        }
    }

    @Test
    fun ortegaOllLessonsKeepTheFirstFaceAndAreRealCases() {
        val oll = listOf(
            "ortega.oll.sune", "ortega.oll.antisune", "ortega.oll.h", "ortega.oll.pi",
            "ortega.oll.t", "ortega.oll.u", "ortega.oll.l",
        )
        for (id in oll) {
            val board = cube2.apply(solved2, movesOf(id))
            assertFalse("$id does nothing", board.contentEquals(solved2))
            assertTrue("$id breaks the first face", faceSolid(board, 1, 2))
            assertFalse("$id is not an orientation case", faceSolid(board, 0, 2))
        }
    }

    @Test
    fun ortegaPblLessonsOnlyPermuteCorners() {
        for (id in listOf("ortega.pbl.adj", "ortega.pbl.diag")) {
            val board = cube2.apply(solved2, movesOf(id))
            assertFalse("$id does nothing", board.contentEquals(solved2))
            assertTrue("$id breaks the first face", faceSolid(board, 1, 2))
            assertTrue("$id twists the top", faceSolid(board, 0, 2))
        }
    }

    @Test
    fun threeByThreeLastLayerLessonsLeaveTheFirstTwoLayers() {
        val lastLayer = listOf(
            "lbl.yellow-cross", "lbl.yellow-corners.sune", "lbl.yellow-corners.antisune",
            "lbl.permute-corners.aa", "lbl.permute-corners.ab",
            "lbl.permute-edges.ua", "lbl.permute-edges.ub",
            "cfop.oll.edges", "cfop.oll.corners",
            "cfop.pll.t", "cfop.pll.y", "cfop.pll.ua", "cfop.pll.ub", "cfop.pll.h", "cfop.pll.z",
        )
        for (id in lastLayer) {
            val board = cube3.apply(solved3, movesOf(id))
            assertFalse("$id does nothing", board.contentEquals(solved3))
            assertTrue("$id breaks the bottom face", faceSolid(board, 1, 3))
            for (face in listOf(2, 3, 4, 5)) for (row in 1..2) for (col in 0..2) {
                val cell = face * 9 + row * 3 + col
                assertEquals("$id moves an F2L sticker", solved3[cell], board[cell])
            }
        }
    }

    @Test
    fun lastLayerPermutationLessonsKeepTheTopFaceOriented() {
        val perms = listOf(
            "lbl.permute-corners.aa", "lbl.permute-corners.ab",
            "lbl.permute-edges.ua", "lbl.permute-edges.ub",
            "cfop.pll.t", "cfop.pll.y", "cfop.pll.ua", "cfop.pll.ub", "cfop.pll.h", "cfop.pll.z",
        )
        for (id in perms) {
            val board = cube3.apply(solved3, movesOf(id))
            assertTrue("$id twists a top corner", faceSolid(board, 0, 3))
        }
    }

    @Test
    fun pyraminxLastLayerLessonsLeaveTheFirstLayerAndCentresSolved() {
        val home = Pyraminx.solvedColors()
        val firstLayer = Pyraminx.edges.filter { 3 in it.faceColors }.flatMap { it.cells.toList() }
        val centres = Pyraminx.centers.flatMap { it.cells.toList() }
        val lastLayer = listOf(
            "pyra.ll.sune", "pyra.ll.antisune", "pyra.ll.two-flip",
            "pyra.ll.unsexy-r", "pyra.ll.unsexy-l",
        )
        for (id in lastLayer) {
            var board = home
            for (move in movesOf(id)) board = Pyraminx.applyPerm(board, Pyraminx.moves.getValue(move).perm)
            for (cell in firstLayer + centres) {
                assertEquals("$id moves a solved piece", cell / 9, board[cell])
            }
            assertFalse("$id does nothing", Pyraminx.isSolved(board))
        }
    }

    @Test
    fun bigCubeParityLessonsPreserveTheCentres() {
        for (id in listOf("big.parity.oll", "big.parity.pll")) {
            val board = cube4.apply(solved4, movesOf(id))
            assertFalse("$id does nothing", board.contentEquals(solved4))
            for (face in 0 until 6) for (row in 1..2) for (col in 1..2) {
                val cell = face * 16 + row * 4 + col
                assertEquals("$id breaks a centre", solved4[face * 16], board[cell])
            }
        }
    }

    // ------------------------------------------------------------ storage

    @Test
    fun storageRoundTrip() {
        val file = File.createTempFile("training-times", ".txt")
        file.deleteOnExit()
        val solves = listOf(
            TrainingSolve(TrainingPuzzle.P3, 12_340, Penalty.NONE, 1_000),
            TrainingSolve(TrainingPuzzle.P6, 98_760, Penalty.PLUS2, 2_000),
            TrainingSolve(TrainingPuzzle.PYR, 4_560, Penalty.DNF, 3_000),
        )

        assertTrue(TrainingStore.write(file, solves))
        assertEquals(solves, TrainingStore.read(file))

        val lines = file.readLines()
        assertEquals(3, lines.size)
        assertEquals(listOf("3x3", "12340", "NONE", "1000"), lines[0].split('|'))
        assertFalse("tmp file left behind", File(file.parentFile, file.name + ".tmp").exists())
    }

    @Test
    fun everyPuzzleRoundTripsThroughTheRecordFile() {
        val file = File.createTempFile("training-all-puzzles", ".txt")
        file.deleteOnExit()
        val solves = TrainingPuzzle.entries.mapIndexed { i, puzzle ->
            TrainingSolve(puzzle, 1_000L * (i + 1), Penalty.NONE, i.toLong())
        }
        assertTrue(TrainingStore.write(file, solves))
        assertEquals(solves, TrainingStore.read(file))
    }

    @Test
    fun storageSkipsCorruptLinesAndMissingFileIsEmpty() {
        val dir = File(System.getProperty("java.io.tmpdir"), "training-test-${System.nanoTime()}")
        assertTrue(dir.mkdirs())
        dir.deleteOnExit()

        assertTrue(TrainingStore.read(File(dir, "missing.txt")).isEmpty())

        val file = File(dir, TrainingStore.FILE_NAME)
        file.writeText(
            """
            3x3|10000|NONE|1
            garbage
            2x2|not-a-number|NONE|2
            9x9|5000|NONE|3
            2x2|6000|BOGUS|4
            2x2|7000|NONE|not-a-time
            2x2|-5|NONE|5
            pyraminx|8000|PLUS2|6
            """.trimIndent(),
        )

        val loaded = TrainingStore.read(file)
        assertEquals(2, loaded.size)
        assertEquals(TrainingPuzzle.P3, loaded[0].puzzle)
        assertEquals(TrainingPuzzle.PYR, loaded[1].puzzle)
        assertEquals(Penalty.PLUS2, loaded[1].penalty)
        assertEquals(8_000L, loaded[1].rawMs)
    }

    @Test
    fun storageRewriteReplacesTheWholeFile() {
        val file = File.createTempFile("training-rewrite", ".txt")
        file.deleteOnExit()
        val first = listOf(
            TrainingSolve(TrainingPuzzle.P2, 1_000, Penalty.NONE, 1),
            TrainingSolve(TrainingPuzzle.P2, 2_000, Penalty.NONE, 2),
        )
        val second = TrainingSolve(TrainingPuzzle.P3, 3_000, Penalty.PLUS2, 3)

        assertTrue(TrainingStore.write(file, first))
        assertTrue(TrainingStore.write(file, listOf(second)))
        assertEquals(listOf(second), TrainingStore.read(file))
        assertEquals(1, file.readLines().size)
    }

    @Test
    fun storageWriteFailsWhenTheDirectoryIsMissing() {
        val dir = File(System.getProperty("java.io.tmpdir"), "training-missing-${System.nanoTime()}")
        val ok = TrainingStore.write(
            File(dir, TrainingStore.FILE_NAME),
            listOf(TrainingSolve(TrainingPuzzle.P3, 1_000, Penalty.NONE, 1)),
        )
        assertFalse("write into a missing directory reported success", ok)
        assertFalse("write created the missing directory", dir.exists())
    }

    @Test
    fun penaltyCycleEditsOnlyTheTargetSolve() {
        assertEquals(Penalty.PLUS2, nextPenalty(Penalty.NONE))
        assertEquals(Penalty.DNF, nextPenalty(Penalty.PLUS2))
        assertEquals(Penalty.NONE, nextPenalty(Penalty.DNF))

        val solves = listOf(
            TrainingSolve(TrainingPuzzle.P3, 10_000, Penalty.NONE, 1),
            TrainingSolve(TrainingPuzzle.P3, 20_000, Penalty.NONE, 2),
        )
        val edited = withPenalty(solves, 1, Penalty.DNF)
        assertEquals(solves[0], edited[0])
        assertEquals(TrainingSolve(TrainingPuzzle.P3, 20_000, Penalty.DNF, 2), edited[1])
        assertSame("out-of-range index must not rebuild the list", solves, withPenalty(solves, 9, Penalty.DNF))
    }

    @Test
    fun solveFormattingShowsPenalties() {
        assertEquals("12.34", formatSolve(SolveTime(12_340)))
        assertEquals("14.34+", formatSolve(SolveTime(12_340, Penalty.PLUS2)))
        assertEquals("DNF", formatSolve(SolveTime(12_340, Penalty.DNF)))
    }

    @Test
    fun statCardsUseADashUntilTheWindowIsFull() {
        // Nothing recorded yet, or too few solves for the window: not a DNF.
        assertEquals("—", formatStat(null, solves = 0, window = 1))
        assertEquals("—", formatStat(null, solves = 4, window = 5))
        assertEquals("—", formatStat(null, solves = 2, window = 3))
        assertEquals("—", formatStat(null, solves = 11, window = 12))
        // A full window with no usable time really is a DNF.
        assertEquals("DNF", formatStat(null, solves = 5, window = 5))
        assertEquals("12.33", formatStat(12_330, solves = 12, window = 12))
    }

    @Test
    fun readoutKeepsPenaltiesAndClearsWhenTheLastSolveIsDropped() {
        assertEquals("14.34+", timerReadout(0, SolveTime(12_340, Penalty.PLUS2)))
        assertEquals("DNF", timerReadout(0, SolveTime(12_340, Penalty.DNF)))
        // Switching puzzle drops the last solve, so a stale DNF cannot linger.
        assertEquals("00.00", timerReadout(0, null))
    }

    // ------------------------------------------------------------ summary

    @Test
    fun summaryPicksSingleAo5AndAo12() {
        val times = (1..12).map { SolveTime(it * 10_000L) }

        val summary = trainingSummary(times, bigCube = false)
        // Best of all twelve.
        assertEquals(10_000L, summary.singleMs)
        // Last five: 80 90 100 110 120 -> drop 80 and 120 -> 100 s.
        assertEquals(100_000L, summary.ao5Ms)
        // All twelve: drop 10 and 120 -> mean of 20..110 = 65 s.
        assertEquals(65_000L, summary.ao12Ms)
        assertNull(summary.mo3Ms)
        assertNull(trainingSummary(times.take(4), bigCube = false).ao5Ms)
    }

    @Test
    fun summaryHandlesDnfs() {
        val oneDnf = listOf(
            SolveTime(10_000),
            SolveTime(11_000),
            SolveTime(12_000),
            SolveTime(13_000),
            SolveTime(0, Penalty.DNF),
        )
        val summary = trainingSummary(oneDnf, bigCube = false)
        assertEquals(10_000L, summary.singleMs) // the DNF is not a single
        assertEquals(12_000L, summary.ao5Ms) // DNF is the dropped worst

        val twoDnfs = listOf(
            SolveTime(10_000),
            SolveTime(11_000),
            SolveTime(12_000),
            SolveTime(0, Penalty.DNF),
            SolveTime(0, Penalty.DNF),
        )
        assertNull(trainingSummary(twoDnfs, bigCube = false).ao5Ms)

        val ao12WithOneDnf = (1..11).map { SolveTime(it * 1_000L) } +
            SolveTime(0, Penalty.DNF)
        // Drop 1 s and the DNF: mean of 2..11 s = 6.5 s.
        assertEquals(6_500L, trainingSummary(ao12WithOneDnf, bigCube = false).ao12Ms)
    }

    @Test
    fun summaryUsesPenalisedTimes() {
        // 10.00+2 counts as 12.00, so the 11.00 solve is the best single.
        val times = listOf(
            SolveTime(10_000, Penalty.PLUS2),
            SolveTime(11_000),
            SolveTime(12_000),
            SolveTime(13_000),
            SolveTime(14_000),
        )
        val summary = trainingSummary(times, bigCube = false)
        assertEquals(11_000L, summary.singleMs)
        // Finals: 12, 11, 12, 13, 14. Drop 11 and 14: (12 + 12 + 13) / 3 = 12.333 s.
        assertEquals(12_330L, summary.ao5Ms)
    }

    @Test
    fun everyPuzzleRoundTripsAndPicksItsStatsMode() {
        for (puzzle in TrainingPuzzle.entries) {
            assertSame(puzzle, TrainingPuzzle.fromId(puzzle.id))
            assertTrue(puzzle.label.isNotBlank())
        }
        assertEquals(7, TrainingPuzzle.entries.size)
        assertEquals(listOf(TrainingPuzzle.P6, TrainingPuzzle.P7), TrainingPuzzle.entries.filter { it.big })

        val pyraminx = (1..5).map {
            TrainingSolve(TrainingPuzzle.PYR, it * 1_000L, Penalty.NONE, it.toLong())
        }
        val pyraSummary = trainingSummary(pyraminx.map { it.time }, bigCube = TrainingPuzzle.PYR.big)
        assertNotNull("Pyraminx must have an Ao5", pyraSummary.ao5Ms)
        assertNull("Pyraminx must not use Mo3", pyraSummary.mo3Ms)

        val six = (1..3).map {
            TrainingSolve(TrainingPuzzle.P6, it * 10_000L, Penalty.NONE, it.toLong())
        }
        val sixSummary = trainingSummary(six.map { it.time }, bigCube = TrainingPuzzle.P6.big)
        assertEquals(20_000L, sixSummary.mo3Ms)
        assertNull("6x6 must not use Ao5", sixSummary.ao5Ms)
    }

    @Test
    fun bigCubesUseMo3() {
        val times = listOf(
            SolveTime(10_000),
            SolveTime(20_000),
            SolveTime(30_000),
            SolveTime(40_000),
        )
        val summary = trainingSummary(times, bigCube = true)
        assertEquals(10_000L, summary.singleMs)
        assertEquals(30_000L, summary.mo3Ms) // (20 + 30 + 40) / 3
        assertNull(summary.ao5Ms)
        assertNull(summary.ao12Ms)

        val dnfLast = times.dropLast(1) + SolveTime(0, Penalty.DNF)
        assertNull(trainingSummary(dnfLast, bigCube = true).mo3Ms)
    }

    @Test
    fun timeFormatting() {
        assertEquals("00.00", formatTime(0L))
        assertEquals("01.23", formatTime(1_230L))
        assertEquals("12.34", formatTime(12_345L))
        assertEquals("59.99", formatTime(59_999L))
        assertEquals("1:00.00", formatTime(60_000L))
        assertEquals("1:02.34", formatTime(62_345L))
        assertEquals("10:00.00", formatTime(600_000L))
        assertEquals("DNF", formatTime(null))
    }
}
