package cube.lab.nativeapp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

enum class Screen { Home, Cube, Picker, PyraPicker, Pyraminx, Training }
enum class Phase { Input, Pattern }

data class Sol(val start: IntArray, val steps: List<Step>, val doneTitle: String)

private class SolveOut(val moves: List<String>, val steps: List<Step>? = null)

private class PyraSolveOut(
    val phases: List<HumanPhase>,
    val extra: List<String> = emptyList(),
    val goal: IntArray? = null,
    val name: String = "",
)

/** Verified pattern moves plus the board they must reach in the input scheme. */
class PatternSolution(val moves: List<String>, val expected: IntArray)

private fun humanSteps(cube: Cube, phases: List<HumanPhase>): List<Step> {
    val steps = ArrayList<Step>()
    for (phase in phases) {
        for (name in simplifyMoves(cube, phase.moves)) {
            val info = cube.move(name)
            steps.add(Step(name, info.turns, info, phase.name, phase.alg))
        }
    }
    return steps
}

data class PatternOption(val name: String, val board: IntArray, val moves: List<String> = emptyList())

data class CustomCube(val id: Long, val name: String, val n: Int, val solved: IntArray)

data class PyraSol(val start: IntArray, val steps: List<PyraStep>)

const val FACE_ORDER_STR = "U F R B L D"
val FACE_ORDER = intArrayOf(0, 2, 4, 3, 5, 1)
val FACE_NAMES = arrayOf("Up", "Down", "Front", "Back", "Right", "Left")

/** Pyraminx faces in the order the input screen walks them: U, L, R, B. */
val PYRA_UI_ORDER = intArrayOf(3, 1, 2, 0)

private val FACE_VIEW = arrayOf(
    0f to (PI / 2).toFloat(),
    0f to (-PI / 2).toFloat(),
    0f to 0f,
    PI.toFloat() to 0f,
    (-PI / 2).toFloat() to 0f,
    (PI / 2).toFloat() to 0f,
)

class AppState(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var screen by mutableStateOf(Screen.Home)
    var scannerOpen by mutableStateOf(false)
    var homeTab by mutableIntStateOf(0)
    var n by mutableIntStateOf(3)
    var cube by mutableStateOf(Cube(3))
    var board by mutableStateOf(IntArray(54) { -1 })
    var step by mutableIntStateOf(0)
    var selected by mutableIntStateOf(0)
    var selectedCell by mutableStateOf<Int?>(null)
    var yaw by mutableFloatStateOf(FACE_VIEW[0].first)
    var pitch by mutableFloatStateOf(FACE_VIEW[0].second)
    var anim by mutableStateOf<TurnAnim?>(null)
    var solution by mutableStateOf<Sol?>(null)
    var playing by mutableStateOf(false)
    var stepping by mutableStateOf(false)
    var solving by mutableStateOf(false)
    private val prefs = context.getSharedPreferences("cube_lab", Context.MODE_PRIVATE)
    var speed by mutableFloatStateOf(prefs.getFloat("speed", 1f).coerceIn(0.1f, 2.5f))
    var zoom by mutableFloatStateOf(1f)

    fun changeSpeed(v: Float) {
        speed = v.coerceIn(0.1f, 2.5f)
        prefs.edit().putFloat("speed", speed).apply()
    }

    /** Synchronous save on slider release, so a force-stop cannot lose it. */
    fun persistSpeed() {
        prefs.edit().putFloat("speed", speed).commit()
    }
    var phase by mutableStateOf(Phase.Input)
    var target by mutableStateOf<IntArray?>(null)
    var targetName by mutableStateOf("")
    private var targetAlg: List<String> = emptyList()
    /** Sticky "already solved" feedback, so a zero-move solve never looks like a dead tap. */
    var solvedNotice by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    var pickerN by mutableIntStateOf(3)
    var pickerOptions by mutableStateOf<List<PatternOption>>(emptyList())
    var pickerLoading by mutableStateOf(false)
    var solutionDone by mutableStateOf(false)
    var playIndex by mutableIntStateOf(0)
    var currentStep by mutableIntStateOf(-1)
    private var pauseRequested = false

    var pyraBoard by mutableStateOf(IntArray(36) { -1 })
    var pyraSelected by mutableIntStateOf(0)
    var pyraAnim by mutableStateOf<PyraAnim?>(null)
    var pyraSolution by mutableStateOf<PyraSol?>(null)
    var pyraPlaying by mutableStateOf(false)
    var pyraStepping by mutableStateOf(false)
    var pyraDone by mutableStateOf(false)
    var issue by mutableStateOf<String?>(null)
    var highlight by mutableStateOf<Set<Int>>(emptySet())
    var pyraPlayIndex by mutableIntStateOf(0)
    var pyraCurrentStep by mutableIntStateOf(-1)
    var pyraStep by mutableIntStateOf(0)
    var pyraSelectedCell by mutableStateOf<Int?>(null)
    var customMode by mutableStateOf(false)
    var customCubes by mutableStateOf<List<CustomCube>>(emptyList())
    var pyraPickerOptions by mutableStateOf<List<PatternOption>>(emptyList())
    var pyraTargetName by mutableStateOf("")
    private var pyraTarget: IntArray? = null
    private var pyraTargetMoves: List<String> = emptyList()
    private var pyraGoal: IntArray? = null
    private val customsFile get() = File(context.filesDir, "custom_cubes.json")
    private var pyraPauseRequested = false

    private var viewJob: Job? = null
    private var playJob: Job? = null
    private var messageJob: Job? = null
    private var solveJob: Job? = null
    private var pyraSolveJob: Job? = null
    private var checkJob: Job? = null
    private var pickerJob: Job? = null

    var filling by mutableStateOf(false)
        private set

    init { loadCustoms() }

    val face: Int get() = FACE_ORDER[step]
    val totalCells: Int get() = 6 * n * n
    val colourCap: Int
        get() = if (n == 1) 1 else n * n

    fun dispose() {
        scope.cancel()
    }

    fun notify(text: String) {
        message = text
        messageJob?.cancel()
        messageJob = scope.launch {
            delay(2600)
            message = null
        }
    }

    private fun emptyBoard(nn: Int = n) = IntArray(6 * nn * nn) { -1 }

    private fun cancelSolve() {
        solveJob?.cancel()
        solving = false
    }

    private fun cancelPyraSolve() {
        pyraSolveJob?.cancel()
        pyraSolveJob = null
        solving = false
    }

    private fun loadCustoms() {
        customCubes = try {
            val f = customsFile
            if (!f.exists()) emptyList()
            else {
                val arr = JSONArray(f.readText())
                (0 until arr.length()).mapNotNull { i ->
                    runCatching {
                        val o = arr.getJSONObject(i)
                        val c = o.getInt("n")
                        if (c !in 1..7) return@runCatching null
                        val a = o.getJSONArray("solved")
                        if (a.length() != 6 * c * c) return@runCatching null
                        val solved = IntArray(a.length()) { a.getInt(it) }
                        if (solved.any { it !in -1..5 }) return@runCatching null
                        CustomCube(o.getLong("id"), o.getString("name"), c, solved)
                    }.getOrNull()
                }
            }
        } catch (t: Throwable) {
            emptyList()
        }
    }

    private fun persistCustoms(list: List<CustomCube>) {
        try {
            val arr = JSONArray()
            for (c in list) {
                val o = JSONObject()
                o.put("id", c.id)
                o.put("name", c.name)
                o.put("n", c.n)
                o.put("solved", JSONArray(c.solved.toList()))
                arr.put(o)
            }
            // Write a sibling temp file first, so a crash cannot leave half a
            // JSON array where the saved cubes used to be.
            val tmp = File(context.filesDir, "custom_cubes.json.tmp")
            val text = arr.toString()
            tmp.writeText(text)
            if (!tmp.renameTo(customsFile)) {
                customsFile.writeText(text)
                tmp.delete()
            }
        } catch (t: Throwable) {
            notify("Could not save the custom cube.")
        }
    }

    fun saveCustom(n0: Int, solved: IntArray) {
        val c = CustomCube(System.currentTimeMillis(), "Custom ${n0}×$n0", n0, solved.copyOf())
        val list = customCubes + c
        customCubes = list
        persistCustoms(list)
    }

    fun deleteCustom(id: Long) {
        val list = customCubes.filter { it.id != id }
        customCubes = list
        persistCustoms(list)
        notify("Custom cube deleted.")
    }

    fun openCustomEditor(n0: Int) {
        openCube(n0)
        phase = Phase.Pattern
        customMode = true
        notify("Design a solved cube: paint the solved state of your custom ${n0}×$n0.")
    }

    fun startCustom(c: CustomCube) {
        openCube(c.n)
        target = c.solved.copyOf()
        targetAlg = emptyList()
        targetName = c.name
        phase = Phase.Input
        notify("Input your ${c.n}×${c.n} scramble.")
    }

    fun openCube(id: Int) {
        customMode = false
        issue = null
        solvedNotice = null
        highlight = emptySet()
        playJob?.cancel()
        viewJob?.cancel()
        solveJob?.cancel()
        checkJob?.cancel()
        solving = false
        n = id
        cube = Cube(id)
        board = emptyBoard(id)
        selectedCell = null
        target = null
        targetAlg = emptyList()
        targetName = ""
        phase = Phase.Input
        step = 0
        selected = 0
        solution = null
        anim = null
        playing = false
        yaw = FACE_VIEW[FACE_ORDER[0]].first
        pitch = FACE_VIEW[FACE_ORDER[0]].second
        screen = Screen.Cube
    }

    fun openPatternEditor(id: Int) {
        openCube(id)
        phase = Phase.Pattern
        notify("Paint the target pattern, face by face.")
    }

    fun openTraining() {
        playJob?.cancel()
        viewJob?.cancel()
        solveJob?.cancel()
        checkJob?.cancel()
        solving = false
        screen = Screen.Training
    }

    fun openScanner() {
        if (n in 2..7 && phase == Phase.Input) scannerOpen = true
    }

    fun applyScan(values: IntArray) {
        scannerOpen = false
        val size = n * n
        if (values.size != size) {
            notify("Scan failed — try the face again.")
            return
        }
        val next = board.copyOf()
        val base = face * size
        for (i in 0 until size) next[base + i] = if (values[i] in 0..5) values[i] else -1
        board = next
        selectedCell = null
        afterPaint()
        notify("Face scanned — correct any misread cell, then press Next.")
    }

    fun openPyraminx() {
        resetPyraminx()
        pyraTarget = null
        pyraTargetMoves = emptyList()
        pyraTargetName = ""
        screen = Screen.Pyraminx
    }

    fun openPyraPicker() {
        cancelPyraSolve()
        playJob?.cancel()
        viewJob?.cancel()
        screen = Screen.PyraPicker
        pyraPickerOptions = pyraPatternOptions()
    }

    fun startPyraPattern(option: PatternOption) {
        resetPyraminx()
        pyraTarget = option.board.copyOf()
        pyraTargetMoves = option.moves
        pyraTargetName = option.name
        screen = Screen.Pyraminx
        notify("Input your Pyraminx to reach ${option.name}.")
    }

    private fun resetPyraminx() {
        cancelPyraSolve()
        playJob?.cancel()
        viewJob?.cancel()
        pyraBoard = IntArray(36) { -1 }
        pyraSelected = 0
        pyraSolution = null
        pyraPlaying = false
        pyraStepping = false
        pyraDone = false
        pyraAnim = null
        solvedNotice = null
        pyraStep = PYRA_UI_ORDER[0]
        pyraPlayIndex = 0
        pyraCurrentStep = -1
        pyraGoal = null
        val view = pyraFaceView(pyraStep)
        yaw = view.first
        pitch = view.second
        scope.launch { withContext(Dispatchers.Default) { Pyraminx.buildDistances() } }
    }

    fun selectPyraColour(colour: Int) {
        cancelPyraSolve()
        pyraSelected = colour.coerceIn(0, 3)
        val cell = pyraSelectedCell
        if (cell != null) {
            if (paintPyraCell(cell, pyraSelected)) pyraSelectedCell = null
        } else {
            val e = nextPyraEmptyCell()
            if (e != null) paintPyraCell(e, pyraSelected)
        }
        afterPyraPaint()
    }

    fun pyraPainted(): Int = pyraBoard.count { it >= 0 }

    fun pyraFaceDone(face: Int): Boolean {
        val base = face * 9
        for (i in 0 until 9) if (pyraBoard[base + i] < 0) return false
        return true
    }

    /** Copy of the Pyraminx target board for the persistent preview, if any. */
    fun pyraTargetPreview(): IntArray? = pyraTarget?.copyOf()

    fun pyraFaceView(face: Int): Pair<Float, Float> {
        val n = Pyraminx.faces[face.coerceIn(0, 3)].normal
        val yaw = atan2(-n[0], n[2])
        val pitch = atan2(n[1], hypot(n[0], n[2]))
        return yaw.toFloat() to pitch.toFloat()
    }

    fun selectPyraFace(face: Int) {
        val f = face.coerceIn(0, 3)
        pyraStep = f
        pyraSelectedCell = null
        val v = pyraFaceView(f)
        animateView(v.first, v.second)
    }

    fun nextPyraFace() {
        val at = PYRA_UI_ORDER.indexOf(pyraStep)
        if (at < 0 || at >= PYRA_UI_ORDER.lastIndex) return
        selectPyraFace(PYRA_UI_ORDER[at + 1])
    }

    fun prevPyraFace() {
        val at = PYRA_UI_ORDER.indexOf(pyraStep)
        if (at > 0) selectPyraFace(PYRA_UI_ORDER[at - 1])
    }

    fun pyraUsed(colour: Int): Int = pyraBoard.count { it == colour }

    fun pyraRemaining(colour: Int): Int = (9 - pyraUsed(colour)).coerceAtLeast(0)

    private fun afterPyraPaint() {
        solvedNotice = null
        if (pyraRemaining(pyraSelected) == 0) {
            val next = (0 until 4).firstOrNull { pyraRemaining(it) > 0 }
            if (next != null) pyraSelected = next
        }
    }

    private fun paintPyraCell(cell: Int, colour: Int): Boolean {
        if (pyraBoard[cell] != colour && pyraUsed(colour) >= 9) {
            notify("Only 9 stickers can be this colour.")
            return false
        }
        val next = pyraBoard.copyOf()
        next[cell] = colour
        pyraBoard = next
        return true
    }

    private fun nextPyraEmptyCell(): Int? {
        val base = pyraStep * 9
        for (i in 0 until 9) if (pyraBoard[base + i] < 0) return base + i
        for (i in 0 until 36) if (pyraBoard[i] < 0) return i
        return null
    }

    fun paintPyra(cell: Int) {
        cancelPyraSolve()
        solvedNotice = null
        if (pyraSolution != null) {
            playJob?.cancel()
            pyraPlaying = false
            pyraSolution = null
            pyraDone = false
            pyraAnim = null
        }
        if (pyraBoard[cell] >= 0) {
            if (pyraSelectedCell == cell) {
                val next = pyraBoard.copyOf()
                next[cell] = -1
                pyraBoard = next
                pyraSelectedCell = null
            } else {
                pyraSelectedCell = cell
            }
            return
        }
        if (paintPyraCell(cell, pyraSelected)) {
            pyraSelectedCell = null
            afterPyraPaint()
        }
    }

    fun autofillPyraminx() {
        cancelPyraSolve()
        solvedNotice = null
        if (pyraSolution != null) {
            playJob?.cancel()
            pyraPlaying = false
            pyraSolution = null
            pyraDone = false
            pyraAnim = null
        }
        val filled = InputFill.completePyraminx(pyraBoard)
        if (filled == null) {
            notify("Those painted stickers cannot be completed into a solved Pyraminx.")
            return
        }
        pyraBoard = filled
        pyraSelectedCell = null
    }

    fun clearPyraminx() {
        cancelPyraSolve()
        solvedNotice = null
        playJob?.cancel()
        pyraPlaying = false
        pyraStepping = false
        pyraSolution = null
        pyraDone = false
        pyraGoal = null
        pyraAnim = null
        pyraBoard = IntArray(36) { -1 }
        pyraSelectedCell = null
        selectPyraFace(PYRA_UI_ORDER[0])
    }

    fun solvePyraminx() {
        if (solving || pyraSolution != null) return
        if (pyraBoard.any { it < 0 }) {
            notify("Paint all 36 stickers first.")
            return
        }
        solvedNotice = null
        val input = pyraBoard.copyOf()
        val wantedTarget = pyraTarget?.copyOf()
        val wantedMoves = pyraTargetMoves
        val wantedName = pyraTargetName
        solving = true
        pyraSolveJob = scope.launch {
            val out = withContext(Dispatchers.Default) {
                if (wantedTarget == null) {
                    val phases = HumanPyra.solve(input) ?: return@withContext null
                    if (!Pyraminx.isSolved(applyPyra(input, phases.flatMap { it.moves }))) {
                        return@withContext null
                    }
                    PyraSolveOut(phases)
                } else {
                    val expected = pyraTargetInInputScheme(input, wantedTarget) ?: return@withContext null
                    if (input.contentEquals(expected)) {
                        return@withContext PyraSolveOut(emptyList(), goal = expected, name = wantedName)
                    }
                    val phases = HumanPyra.solve(input) ?: return@withContext null
                    // Catalogue algorithms already run solved -> target; an
                    // unknown target is solved back and inverted.
                    val extra = if (wantedMoves.isNotEmpty()) wantedMoves else {
                        Pyraminx.solve(wantedTarget).moves?.let { invPyraSeq(it) }
                            ?: return@withContext null
                    }
                    val all = phases.flatMap { it.moves } + extra
                    if (!applyPyra(input, all).contentEquals(expected)) return@withContext null
                    PyraSolveOut(phases, extra, expected, wantedName)
                }
            }
            solving = false
            if (screen != Screen.Pyraminx || !pyraBoard.contentEquals(input) || pyraSolution != null) {
                return@launch
            }
            if (out == null) {
                notify(
                    if (wantedTarget != null) "That Pyraminx pattern could not be solved. Check the colours."
                    else "Those stickers cannot be a real Pyraminx.",
                )
                return@launch
            }
            if (out.phases.isEmpty() && out.extra.isEmpty()) {
                val text = if (wantedTarget != null) {
                    "Already at ${wantedName.ifEmpty { "that pattern" }} — no moves needed."
                } else {
                    "Already solved — no moves needed."
                }
                solvedNotice = text
                notify(text)
                return@launch
            }
            val steps = withContext(Dispatchers.Default) {
                val list = ArrayList<PyraStep>()
                for (p in out.phases) {
                    for (s in Pyraminx.mergeMoves(p.moves)) {
                        list.add(PyraStep(s.key, s.axis, s.tip, s.count, s.label, p.name, p.alg))
                    }
                }
                if (out.extra.isNotEmpty()) {
                    for (s in Pyraminx.mergeMoves(out.extra)) {
                        list.add(PyraStep(s.key, s.axis, s.tip, s.count, s.label, "Target", out.name))
                    }
                }
                list
            }
            if (screen != Screen.Pyraminx || !pyraBoard.contentEquals(input)) return@launch
            var played = input
            for (s in steps) {
                val move = Pyraminx.moves[s.key] ?: return@launch
                repeat(s.count) { played = Pyraminx.applyPerm(played, move.perm) }
            }
            val reached = out.goal?.let { played.contentEquals(it) } ?: Pyraminx.isSolved(played)
            if (!reached) {
                notify("The Pyraminx solution did not reach the goal. Please report it.")
                return@launch
            }
            pyraGoal = out.goal
            pyraSolution = PyraSol(input, steps)
            pyraDone = false
            pyraPlayIndex = 0
            pyraCurrentStep = -1
            pyraPlaying = false
            pyraStepping = false
            animateView(0.62f, 0.42f)
        }
    }

    private fun pyraReached(board: IntArray): Boolean =
        pyraGoal?.let { board.contentEquals(it) } ?: Pyraminx.isSolved(board)

    fun playPyraminx() {
        val sol = pyraSolution ?: return
        if (pyraStepping) return
        if (pyraPlaying) {
            pyraPauseRequested = true
            return
        }
        if (pyraDone) {
            pyraPlayIndex = 0
            pyraBoard = sol.start.copyOf()
            pyraDone = false
        }
        if (pyraPlayIndex >= sol.steps.size) return
        pyraPlaying = true
        pyraPauseRequested = false
        playJob = scope.launch {
            var i = pyraPlayIndex
            while (i < sol.steps.size && !pyraPauseRequested) {
                val step = sol.steps[i]
                val move = Pyraminx.moves[step.key] ?: break
                pyraCurrentStep = i
                val total = step.count
                for (q in 0 until total) {
                    val duration = (450 / speed).toInt().coerceAtLeast(200)
                    animateValue(duration) { v ->
                        pyraAnim = PyraAnim(move, move.angle * smooth(v))
                    }
                    pyraBoard = Pyraminx.applyPerm(pyraBoard, move.perm)
                    pyraAnim = null
                    delay((220 / speed).toLong())
                }
                i++
                pyraPlayIndex = i
                if (pyraPauseRequested) break
            }
            if (pyraPlayIndex >= sol.steps.size) pyraDone = pyraReached(pyraBoard)
            pyraPlaying = false
            pyraCurrentStep = -1
            pyraAnim = null
        }
    }

    fun stepPyraminxForward() {
        val sol = pyraSolution ?: return
        if (pyraPlaying || pyraStepping) return
        if (pyraPlayIndex >= sol.steps.size) return
        val index = pyraPlayIndex
        val step = sol.steps[index]
        val move = Pyraminx.moves[step.key] ?: return
        pyraStepping = true
        pyraCurrentStep = index
        pyraAnim = null
        playJob = scope.launch {
            for (q in 0 until step.count) {
                val duration = (450 / speed).toInt().coerceAtLeast(200)
                animateValue(duration) { v -> pyraAnim = PyraAnim(move, move.angle * smooth(v)) }
                pyraBoard = Pyraminx.applyPerm(pyraBoard, move.perm)
                pyraAnim = null
                delay((220 / speed).toLong())
            }
            pyraPlayIndex = index + 1
            pyraDone = pyraPlayIndex >= sol.steps.size && pyraReached(pyraBoard)
            pyraStepping = false
        }
    }

    fun stepPyraminxBackward() {
        val sol = pyraSolution ?: return
        if (pyraPlaying || pyraStepping) return
        if (pyraPlayIndex <= 0) return
        val index = pyraPlayIndex - 1
        val step = sol.steps[index]
        val invKey = if (step.key.endsWith("'")) step.key.dropLast(1) else step.key + "'"
        val move = Pyraminx.moves[invKey] ?: return
        pyraStepping = true
        pyraCurrentStep = index
        pyraAnim = null
        playJob = scope.launch {
            for (q in 0 until step.count) {
                val duration = (450 / speed).toInt().coerceAtLeast(200)
                animateValue(duration) { v -> pyraAnim = PyraAnim(move, move.angle * smooth(v)) }
                pyraBoard = Pyraminx.applyPerm(pyraBoard, move.perm)
                pyraAnim = null
                delay((220 / speed).toLong())
            }
            pyraPlayIndex = index
            pyraDone = false
            pyraStepping = false
        }
    }

    fun jumpPyraminx(index: Int) {
        val sol = pyraSolution ?: return
        playJob?.cancel()
        pyraPlaying = false
        pyraStepping = false
        pyraPauseRequested = false
        var b = sol.start.copyOf()
        for (i in 0..index) {
            val step = sol.steps.getOrNull(i) ?: break
            val move = Pyraminx.moves[step.key] ?: continue
            repeat(step.count) { b = Pyraminx.applyPerm(b, move.perm) }
        }
        pyraBoard = b
        pyraAnim = null
        pyraPlayIndex = index + 1
        pyraDone = index == sol.steps.size - 1 && pyraReached(b)
        pyraCurrentStep = -1
    }

    fun closePyraminxSolution() {
        playJob?.cancel()
        pyraPlaying = false
        pyraStepping = false
        pyraPauseRequested = false
        pyraSolution = null
        pyraAnim = null
        pyraDone = false
        pyraGoal = null
        pyraCurrentStep = -1
        pyraPlayIndex = 0
    }

    fun openPicker(id: Int) {
        pickerJob?.cancel()
        pickerN = id
        screen = Screen.Picker
        pickerLoading = true
        pickerOptions = emptyList()
        pickerJob = scope.launch {
            val options = withContext(Dispatchers.Default) {
                if (!Kociemba.ensure(context)) return@withContext emptyList()
                val nn = id
                val cubeN = Cube(nn)
                val list = ArrayList<PatternOption>()
                val seen = HashSet<String>()
                val names = patternNames(nn)
                for (i in names.indices) {
                    val b = patternBoard(nn, i)
                    if (i > 0 && (cubeN.isSolved(b) || isUniformColourBoard(b, nn))) continue
                    if (!seen.add(b.joinToString(","))) continue
                    // Cube patterns are generated from solved by face turns, so they
                    // are legal by construction; only 2x2/3x3 need a solvability check.
                    val ok = if (nn <= 3) patternPossible(b, nn) else true
                    if (ok) list.add(PatternOption(names[i], b, patternMoves(nn, i)))
                }
                list
            }
            if (pickerN != id || screen != Screen.Picker) return@launch
            pickerOptions = options
            pickerLoading = false
        }
    }

    fun startPattern(option: PatternOption) {
        n = pickerN
        cube = Cube(n)
        board = emptyBoard(n)
        selectedCell = null
        target = option.board.copyOf()
        targetAlg = option.moves
        targetName = option.name
        phase = Phase.Input
        step = 0
        selected = 0
        solution = null
        anim = null
        solvedNotice = null
        yaw = FACE_VIEW[FACE_ORDER[0]].first
        pitch = FACE_VIEW[FACE_ORDER[0]].second
        screen = Screen.Cube
        notify("Input your cube to reach ${option.name}.")
    }

    fun goHome() {
        playJob?.cancel()
        viewJob?.cancel()
        solveJob?.cancel()
        cancelPyraSolve()
        checkJob?.cancel()
        pickerJob?.cancel()
        solving = false
        playing = false
        solution = null
        anim = null
        solvedNotice = null
        scannerOpen = false
        screen = Screen.Home
    }

    // ------------------------------------------------------------ input

    fun paintedCount(): Int = board.count { it >= 0 }

    fun faceDone(face: Int): Boolean {
        val b = face * n * n
        for (i in 0 until n * n) if (board[b + i] < 0) return false
        return true
    }

    fun allDone(): Boolean = paintedCount() == totalCells

    fun used(colour: Int): Int = board.count { it == colour }

    fun remaining(colour: Int): Int = (colourCap - used(colour)).coerceAtLeast(0)

    private fun afterPaint() {
        issue = null
        solvedNotice = null
        highlight = emptySet()
        if (n <= 3 && allDone()) {
            val d = diagnoseCube(cube, board, n)
            if (d != null) {
                issue = d.message
                highlight = d.cells.toSet()
            }
        }
        if (remaining(selected) == 0) {
            val next = (0 until 6).firstOrNull { remaining(it) > 0 }
            if (next != null) selected = next
        }
    }

    private fun paintCell(cell: Int, colour: Int): Boolean {
        if (board[cell] != colour && used(colour) >= colourCap) {
            notify("Only $colourCap stickers can be this colour.")
            return false
        }
        val next = board.copyOf()
        next[cell] = colour
        board = next
        afterPaint()
        return true
    }

    fun nextEmptyCell(): Int? {
        val base = face * n * n
        for (i in 0 until n * n) if (board[base + i] < 0) return base + i
        for (i in 0 until totalCells) if (board[i] < 0) return i
        return null
    }

    /** Palette tap: replace a selected cell, otherwise fill the next empty slot. */
    fun selectColour(colour: Int) {
        cancelSolve()
        if (solution != null) {
            solution = null
            playing = false
            stepping = false
            playJob?.cancel()
        }
        selected = colour
        val cell = selectedCell
        if (cell != null) {
            if (paintCell(cell, colour)) selectedCell = null
        } else {
            val e = nextEmptyCell()
            if (e != null) paintCell(e, colour)
        }
    }

    fun paint(cell: Int) {
        cancelSolve()
        if (solution != null) {
            solution = null
            playing = false
            stepping = false
            playJob?.cancel()
        }
        if (board[cell] >= 0) {
            if (selectedCell == cell) {
                // second tap on the same filled cell removes its colour
                val next = board.copyOf()
                next[cell] = -1
                board = next
                selectedCell = null
                afterPaint()
            } else {
                selectedCell = cell
            }
            return
        }
        if (used(selected) >= colourCap) {
            notify("Only $colourCap stickers can be this colour.")
            return
        }
        selectedCell = null
        val next = board.copyOf()
        next[cell] = selected
        board = next
        afterPaint()
    }

    /** Complete the painted cells into a legal cube (scheme/piece aware). */
    fun autofill() {
        if (filling) return
        cancelSolve()
        val snapshot = board.copyOf()
        val nn = n
        filling = true
        scope.launch {
            val filled = withContext(Dispatchers.Default) { InputFill.complete(nn, snapshot) }
            filling = false
            if (nn != n || screen != Screen.Cube || !board.contentEquals(snapshot)) return@launch
            if (filled == null) {
                notify("Those painted stickers cannot be completed into a real cube.")
                return@launch
            }
            board = filled
            selectedCell = null
            afterPaint()
        }
    }

    fun clearBoard() {
        cancelSolve()
        issue = null
        solvedNotice = null
        highlight = emptySet()
        playJob?.cancel()
        playing = false
        stepping = false
        solution = null
        solutionDone = false
        anim = null
        selectedCell = null
        board = emptyBoard()
    }

    fun selectStep(index: Int) {
        val s = index.coerceIn(0, 5)
        if (s == step) return
        selectedCell = null
        step = s
        animateView(FACE_VIEW[FACE_ORDER[s]].first, FACE_VIEW[FACE_ORDER[s]].second)
    }

    fun nextFace() {
        // Navigation is free (the face tabs already jump anywhere); Solve still
        // requires every face, so order validation stays where it matters.
        if (step < 5) selectStep(step + 1)
    }

    fun prevFace() {
        selectStep(step - 1)
    }

    fun animateView(targetYaw: Float, targetPitch: Float) {
        viewJob?.cancel()
        val startYaw = yaw
        var delta = targetYaw - startYaw
        delta = ((delta + PI.toFloat()) % (2 * PI.toFloat()) + 2 * PI.toFloat()) % (2 * PI.toFloat()) -
            PI.toFloat()
        val startPitch = pitch
        viewJob = scope.launch {
            animateValue(600) { v ->
                yaw = startYaw + delta * ease(v)
                pitch = startPitch + (targetPitch - startPitch) * ease(v)
            }
            yaw = targetYaw
            pitch = targetPitch
        }
    }

    fun dragView(dx: Float, dy: Float) {
        viewJob?.cancel()
        yaw -= dx * 0.01f
        pitch = (pitch + dy * 0.01f).coerceIn(-1.5f, 1.5f)
    }

    // ------------------------------------------------------------ solving

    fun checkPattern() {
        if (phase != Phase.Pattern || !allDone()) return
        solvedNotice = null
        val nn = n
        val draft = board.copyOf()
        if (customMode) {
            val faces = (0 until 6).map { draft[it * nn * nn] }.toSet()
            if (faces.size < 6) {
                notify("Force cubes with duplicate colours are not supported yet.")
                return
            }
        }
        checkJob = scope.launch {
            solving = true
            val ok = withContext(Dispatchers.Default) {
                if (!Kociemba.ensure(context)) return@withContext false
                if (nn <= 3) patternPossible(draft, nn)
                else {
                    val cubeN = Cube(nn)
                    val perm = BigCube.inferHomePerm(cubeN, draft) ?: return@withContext false
                    BigCube.solve(cubeN, BigCube.mapToHome(draft, perm)) != null
                }
            }
            solving = false
            if (nn != n || screen != Screen.Cube || phase != Phase.Pattern ||
                !board.contentEquals(draft)
            ) return@launch
            if (!ok) {
                notify("That pattern is not a real cube state.")
                return@launch
            }
            if (customMode) {
                saveCustom(nn, draft)
                target = draft
                targetAlg = emptyList()
                targetName = "Custom ${nn}×$nn"
                customMode = false
                phase = Phase.Input
                board = emptyBoard()
                step = 0
                selectStep(0)
                animateView(FACE_VIEW[FACE_ORDER[0]].first, FACE_VIEW[FACE_ORDER[0]].second)
                notify("Custom cube saved. Now input your scramble.")
                return@launch
            }
            target = draft
            targetAlg = emptyList()
            targetName = "your pattern"
            phase = Phase.Input
            board = emptyBoard()
            step = 0
            selectStep(0)
            animateView(FACE_VIEW[FACE_ORDER[0]].first, FACE_VIEW[FACE_ORDER[0]].second)
            notify("Pattern is possible. Now input your cube.")
        }
    }

    fun solve() {
        if (solving || phase != Phase.Input) return
        if (!allDone()) {
            notify("Input every face first.")
            return
        }
        if (n > 7) {
            notify("Solving ${n}×$n is not supported.")
            return
        }
        if (n == 1) {
            notify("A 1×1 cannot be turned.")
            return
        }
        val input = board.copyOf()
        val earlyIssue = diagnoseCube(cube, input, n)
        if (earlyIssue != null) {
            issue = earlyIssue.message
            highlight = earlyIssue.cells.toSet()
            notify(earlyIssue.message)
            return
        }
        issue = null
        solvedNotice = null
        highlight = emptySet()
        val wantedTarget = target?.copyOf()
        val wantedAlg = targetAlg
        val nn = n
        val cubeNow = cube
        playJob?.cancel()
        solving = true
        solveJob = scope.launch {
            var expectedTarget: IntArray? = null
            val result: SolveOut? = withContext(Dispatchers.Default) {
                if (!Kociemba.ensure(context)) return@withContext null
                if (nn >= 4) {
                    if (wantedTarget != null) {
                        val targetIsSolved = cubeNow.isSolved(wantedTarget)
                        val knownAlg: List<String>? = when {
                            targetIsSolved -> emptyList()
                            wantedAlg.isNotEmpty() -> wantedAlg
                            else -> patternIndexForBoard(nn, wantedTarget)
                                .takeIf { it > 0 }
                                ?.let { patternMoves(nn, it) }
                        }
                        val solution = solvePatternShort(cubeNow, input, wantedTarget, knownAlg, nn)
                            ?: return@withContext null
                        expectedTarget = solution.expected
                        return@withContext SolveOut(solution.moves)
                    }
                    val perm = BigCube.inferHomePerm(cubeNow, input) ?: return@withContext null
                    val mappedInput = BigCube.mapToHome(input, perm)
                    if (nn == 4) {
                        val phases = runCatching { HumanBig4.solve(cubeNow, mappedInput) }.getOrNull()
                        if (phases != null) {
                            val flat = phases.flatMap { it.moves }
                            val mappedOut = cubeNow.apply(mappedInput, flat)
                            val originalOut = cubeNow.apply(input, flat)
                            if (cubeNow.isSolved(mappedOut) && cubeNow.isSolved(originalOut)) {
                                return@withContext SolveOut(flat, humanSteps(cubeNow, phases))
                            }
                        }
                    }
                    return@withContext BigCube.solve(cubeNow, mappedInput)?.let { SolveOut(it) }
                }
                if (wantedTarget != null) {
                    val solution = solvePatternShort(cubeNow, input, wantedTarget, wantedAlg, nn)
                        ?: return@withContext null
                    expectedTarget = solution.expected
                    SolveOut(solution.moves)
                } else if (nn == 3) {
                    val scheme = schemeFor(cubeNow, input, nn) ?: return@withContext null
                    val state = decodeCubies(input, cubeNow, scheme) ?: return@withContext null
                    if (!isValidState(state, nn)) return@withContext null
                    val faceOfColour = IntArray(6) { -1 }
                    scheme.forEachIndexed { f, c -> faceOfColour[c] = f }
                    if (faceOfColour.any { it < 0 }) return@withContext null
                    val faceBoard = IntArray(54) { faceOfColour[input[it]] }
                    val phases = Human3.solve(faceBoard)
                    val humanMoves = phases?.flatMap { it.moves }
                    val moves = humanMoves?.takeIf { cubeNow.isSolved(cubeNow.apply(input, it)) }
                        ?: Kociemba.solveCube(state)
                            ?.takeIf { cubeNow.isSolved(cubeNow.apply(input, it)) }
                        ?: return@withContext null
                    SolveOut(moves, if (phases != null && humanMoves == moves) humanSteps(cubeNow, phases) else null)
                } else if (nn == 2) {
                    val scheme = schemeFor(cubeNow, input, nn) ?: return@withContext null
                    val state = decodeCubies(input, cubeNow, scheme) ?: return@withContext null
                    if (!isValidState(state, nn)) return@withContext null
                    val faceOfColour = IntArray(6) { -1 }
                    scheme.forEachIndexed { f, c -> faceOfColour[c] = f }
                    if (faceOfColour.any { it < 0 }) return@withContext null
                    val faceBoard = IntArray(24) { faceOfColour[input[it]] }
                    val phases = Human2.solve(faceBoard)
                    val humanMoves = phases?.flatMap { it.moves }
                    val moves = humanMoves?.takeIf { cubeNow.isSolved(cubeNow.apply(input, it)) }
                        ?: Kociemba.solveCorners(state.cp, state.co)
                            ?.takeIf { cubeNow.isSolved(cubeNow.apply(input, it)) }
                        ?: return@withContext null
                    SolveOut(moves, if (phases != null && humanMoves == moves) humanSteps(cubeNow, phases) else null)
                } else return@withContext null
            }
            solving = false
            if (nn != n || cubeNow !== cube || screen != Screen.Cube ||
                !board.contentEquals(input)
            ) return@launch
            if (result == null) {
                if (nn >= 4) {
                    issue = "This ${nn}×$nn state could not be solved. Check the colours (rotated colour schemes are fine)."
                    notify(issue!!)
                    return@launch
                }
                val still = diagnoseCube(cubeNow, input, nn)
                if (still != null) {
                    issue = still.message
                    highlight = still.cells.toSet()
                    notify(still.message)
                } else {
                    issue = "The pieces look valid but no solution was found. Please report this."
                    notify(issue!!)
                }
                return@launch
            }
            if (result.moves.isEmpty()) {
                val text = if (wantedTarget != null) {
                    "Already at that pattern — no moves needed."
                } else {
                    "Already solved — no moves needed."
                }
                solvedNotice = text
                notify(text)
                return@launch
            }
            var steps = result.steps ?: withContext(Dispatchers.Default) {
                compressMoves(cubeNow, simplifyMoves(cubeNow, result.moves))
            }
            // Never claim a solve the played sequence does not actually produce.
            val played = withContext(Dispatchers.Default) {
                cubeNow.apply(input, steps.map { it.label })
            }
            val expected = expectedTarget
            val reached = if (expected != null) played.contentEquals(expected)
            else cubeNow.isSolved(played)
            if (!reached) {
                val raw = result.moves.map { name -> Step(name, cubeNow.move(name).turns, cubeNow.move(name)) }
                val rawPlayed = withContext(Dispatchers.Default) { cubeNow.apply(input, raw.map { it.label }) }
                val rawReached = if (expected != null) rawPlayed.contentEquals(expected)
                else cubeNow.isSolved(rawPlayed)
                if (rawReached) {
                    steps = raw
                } else {
                    issue = "The solution did not solve this ${nn}×$nn state. Please report it."
                    notify(issue!!)
                    return@launch
                }
            }
            solution = Sol(input, steps, if (wantedTarget != null) "Pattern reached!" else "Solved!")
            solutionDone = false
            playIndex = 0
            currentStep = -1
            playing = false
            stepping = false
            animateView(-0.62f, 0.5f)
        }
    }

    fun play() {
        val sol = solution ?: return
        if (stepping) return
        if (playing) {
            pauseRequested = true
            return
        }
        if (solutionDone) {
            playIndex = 0
            board = sol.start.copyOf()
            solutionDone = false
        }
        if (playIndex >= sol.steps.size) return
        playing = true
        pauseRequested = false
        playJob = scope.launch {
            var i = playIndex
            while (i < sol.steps.size && !pauseRequested) {
                val stepNow = sol.steps[i]
                currentStep = i
                val info = stepNow.info
                val quarters = if (info.turns == 2) 2 else 1
                val qInfo = if (info.turns == 2) {
                    cube.move(spellMove(info.face, info.layers, 1))
                } else info
                val qAngle = if (info.turns == 3) PI / 2 else -PI / 2
                for (q in 0 until quarters) {
                    val duration = (400 / speed).toInt().coerceAtLeast(180)
                    animateValue(duration) { v ->
                        anim = TurnAnim(qInfo, qAngle * smooth(v))
                    }
                    board = cube.apply(board, qInfo)
                    anim = null
                    delay((220 / speed).toLong())
                }
                i++
                playIndex = i
                if (pauseRequested) break
            }
            if (playIndex >= sol.steps.size) solutionDone = true
            playing = false
            currentStep = -1
            anim = null
        }
    }

    fun stepForward() {
        val sol = solution ?: return
        if (playing || stepping) return
        if (playIndex >= sol.steps.size) return
        val index = playIndex
        val stepNow = sol.steps[index]
        val info = stepNow.info
        stepping = true
        currentStep = index
        anim = null
        playJob = scope.launch {
            val quarters = if (info.turns == 2) 2 else 1
            val qInfo = if (info.turns == 2) cube.move(spellMove(info.face, info.layers, 1)) else info
            val qAngle = if (info.turns == 3) PI / 2 else -PI / 2
            for (q in 0 until quarters) {
                val duration = (400 / speed).toInt().coerceAtLeast(180)
                animateValue(duration) { v -> anim = TurnAnim(qInfo, qAngle * smooth(v)) }
                board = cube.apply(board, qInfo)
                anim = null
                delay((220 / speed).toLong())
            }
            playIndex = index + 1
            solutionDone = playIndex >= sol.steps.size
            stepping = false
        }
    }

    fun stepBackward() {
        val sol = solution ?: return
        if (playing || stepping) return
        if (playIndex <= 0) return
        val index = playIndex - 1
        val info = sol.steps[index].info
        val invTurns = (4 - info.turns) % 4
        stepping = true
        currentStep = index
        anim = null
        playJob = scope.launch {
            if (invTurns == 2) {
                val q = cube.move(spellMove(info.face, info.layers, 1))
                repeat(2) {
                    val duration = (400 / speed).toInt().coerceAtLeast(180)
                    animateValue(duration) { v -> anim = TurnAnim(q, (PI / 2) * smooth(v)) }
                    board = cube.apply(board, q)
                    anim = null
                    delay((220 / speed).toLong())
                }
            } else {
                val inv = cube.move(spellMove(info.face, info.layers, invTurns))
                val angle = if (invTurns == 3) PI / 2 else -PI / 2
                val duration = (400 / speed).toInt().coerceAtLeast(180)
                animateValue(duration) { v -> anim = TurnAnim(inv, angle * smooth(v)) }
                board = cube.apply(board, inv)
                anim = null
                delay((220 / speed).toLong())
            }
            playIndex = index
            solutionDone = false
            stepping = false
        }
    }

    fun jumpTo(index: Int) {
        val sol = solution ?: return
        playJob?.cancel()
        playing = false
        stepping = false
        pauseRequested = false
        anim = null
        var b = sol.start.copyOf()
        for (i in 0..index) b = cube.apply(b, sol.steps.getOrNull(i)?.info ?: break)
        board = b
        playIndex = index + 1
        currentStep = -1
        solutionDone = index == sol.steps.size - 1
    }

    fun closeSolution() {
        playJob?.cancel()
        playing = false
        stepping = false
        pauseRequested = false
        solution = null
        anim = null
        solutionDone = false
        currentStep = -1
        playIndex = 0
    }

    private fun smooth(t: Float): Float = t * t * (3 - 2 * t)

    private fun ease(t: Float): Float {
        val q = t.coerceIn(0f, 1f)
        return q * q * (3 - 2 * q)
    }

    private suspend fun animateValue(durationMs: Int, block: (Float) -> Unit) {
        val start = System.nanoTime()
        while (true) {
            val t = (((System.nanoTime() - start) / 1_000_000.0) / durationMs).toFloat().coerceIn(0f, 1f)
            block(t)
            if (t >= 1f) break
            delay(16)
        }
    }
}

private fun isValidState(state: CubieState, n: Int): Boolean {
    if (n == 2) {
        if (state.cp.toSet().size != 8) return false
        return state.co.sum() % 3 == 0
    }
    return Kociemba.isValid3(state)
}

fun schemeFor(cube: Cube, board: IntArray, n: Int): IntArray? = when (n) {
    3 -> centreScheme(board)
    2 -> infer2x2Scheme(cube, board)
    else -> null
}

private fun composeCorners(a: CubieState, b: CubieState): CubieState {
    val cp = IntArray(8)
    val co = IntArray(8)
    for (i in 0 until 8) {
        cp[i] = a.cp[b.cp[i]]
        co[i] = (a.co[b.cp[i]] + b.co[i]) % 3
    }
    return CubieState(cp, co, IntArray(0), IntArray(0))
}

private fun invertCornersOnly(c: CubieState): CubieState {
    val cp = IntArray(8)
    for (i in 0 until 8) cp[c.cp[i]] = i
    val co = IntArray(8)
    for (i in 0 until 8) co[i] = (3 - c.co[cp[i]]) % 3
    return CubieState(cp, co, IntArray(0), IntArray(0))
}

/** Moves that take `input` to `target` (target colours mapped into the input scheme). */
fun solveInto(cube: Cube, input: IntArray, target: IntArray, n: Int): List<String>? {
    val inputScheme = schemeFor(cube, input, n) ?: return null
    val targetScheme = schemeFor(cube, target, n) ?: return null
    // target colour -> input colour, matched face by face using each board's own scheme
    val map = IntArray(6)
    for (c in 0 until 6) {
        val tf = targetScheme.indexOf(c)
        if (tf < 0) return null
        map[c] = inputScheme[tf]
    }
    val wanted = IntArray(target.size) { i ->
        val c = target[i]
        if (c < 0) -1 else map[c]
    }
    val a = decodeCubies(input, cube, inputScheme) ?: return null
    val t = decodeCubies(wanted, cube, inputScheme) ?: return null
    val moves = if (n == 2) {
        val inv = invertCornersOnly(t)
        val composed = composeCorners(inv, a)
        Kociemba.solveCorners(composed.cp, composed.co)
    } else {
        val invC = invertCorners(t)
        val invE = invertEdges(t)
        val inv = CubieState(invC.cp, invC.co, invE.ep, invE.eo)
        val composed = composeStates(inv, a)
        Kociemba.solveCube(composed)
    } ?: return null
    val out = cube.apply(input, moves)
    if (!out.contentEquals(wanted)) return null
    return moves
}

/** Recolours [target] into [input]'s colour scheme, or null when either scheme is unknown. */
fun targetInInputScheme(cube: Cube, input: IntArray, target: IntArray, n: Int): IntArray? {
    val map = IntArray(6)
    if (n <= 3) {
        val inputScheme = schemeFor(cube, input, n) ?: return null
        val targetScheme = schemeFor(cube, target, n) ?: return null
        for (c in 0 until 6) {
            val f = targetScheme.indexOf(c)
            if (f < 0) return null
            map[c] = inputScheme[f]
        }
    } else {
        val inputPerm = BigCube.inferHomePerm(cube, input) ?: return null
        val targetPerm = BigCube.inferHomePerm(cube, target) ?: return null
        for (c in 0 until 6) {
            val f = targetPerm.indexOf(c)
            if (f < 0) return null
            map[c] = inputPerm[f]
        }
    }
    return IntArray(target.size) { i -> target[i].let { if (it < 0) -1 else map[it] } }
}

/** True when every face is one colour; such a board is just a recoloured solved cube. */
internal fun isUniformColourBoard(board: IntArray, n: Int): Boolean {
    if (board.size != 6 * n * n || board.any { it < 0 }) return false
    for (f in 0 until 6) {
        val base = f * n * n
        for (k in 1 until n * n) if (board[base + k] != board[base]) return false
    }
    return true
}

// ---------------------------------------------------------------- patterns

private data class PatternAlgo(val name: String, val moves: List<String>)

// Classic face-turn algorithms. They are legal on every cube size >= 2, so the
// generated target is always a real cube; the picker dedupes the solved or
// uniform-face variants per size.
private val CUBE_IN_CUBE = listOf(
    "F", "L", "F", "U'", "R", "U", "F2", "L2", "U'", "L'", "B", "D'", "B'", "L2", "U",
)

private val PATTERN_3 = listOf(
    PatternAlgo("Checkerboard", listOf("R2", "L2", "U2", "D2", "F2", "B2")),
    PatternAlgo("Six spots", listOf("U", "D'", "R", "L'", "F", "B'", "U", "D'")),
    PatternAlgo("Cube in a cube", CUBE_IN_CUBE),
    PatternAlgo(
        "Cube in a cube in a cube",
        listOf("U'", "L'", "U'", "F'", "R2", "B'", "R", "F", "U", "B2", "U", "B'", "L", "U'", "F", "U", "R", "F'"),
    ),
    PatternAlgo(
        "Anaconda",
        listOf("L", "U", "B'", "U'", "R", "L'", "B", "R'", "F", "B'", "D", "R", "D'", "F'"),
    ),
    PatternAlgo("Cross", listOf("U", "F", "B'", "L2", "U2", "L2", "F'", "B", "U2", "L2", "U")),
    PatternAlgo("Four spots", listOf("F2", "B2", "U", "D'", "R2", "L2", "U", "D'")),
    PatternAlgo(
        "Superflip",
        listOf("U", "R2", "F", "B", "R", "B2", "R", "U2", "L", "B2", "R", "U'", "D'", "R2", "F", "R'", "L", "B2", "U2", "F2"),
    ),
    PatternAlgo("Tetris", listOf("L", "R", "F", "B", "U'", "D'", "L'", "R'")),
    PatternAlgo(
        "Vertical stripes",
        listOf("F", "U", "F", "R", "L2", "B", "D'", "R", "D2", "L", "D'", "B", "R2", "L", "F", "U", "F"),
    ),
)

// A 2x2 keeps only the corner projection of the 3x3 art, so it gets its own set
// of patterns that actually differ from each other.
private val PATTERN_2 = listOf(
    PatternAlgo("Vertical stripes", listOf("L", "R", "F", "B", "U'", "D'", "L'", "R'")),
    PatternAlgo("Horizontal bands", listOf("U")),
    PatternAlgo("Double bands", listOf("U", "D")),
    PatternAlgo("Diagonal bands", listOf("F", "U", "D'", "L2", "B2", "U2", "F2", "R2", "D2")),
    PatternAlgo("Two-colour", CUBE_IN_CUBE),
)

// Outer-layer turns cannot reproduce 3x3-only art on a 5x5-7x7, so only the
// names whose generated stickers still match the name are offered there.
private val PATTERN_BIG = PATTERN_3.filter {
    it.name in setOf("Checkerboard", "Six spots", "Cross", "Four spots")
}

// Genuine 4x4 art (wide/slice moves), from the classic 4x4 pattern set.
private val PATTERN_4 = PATTERN_BIG + listOf(
    PatternAlgo("Small box big box", listOf("B'", "U'", "B'", "L'", "D", "B", "U", "D2", "B", "U", "L", "D'", "L'", "U'", "L2", "D")),
    PatternAlgo("Opposite boxes", listOf("Bw2", "Rw'", "Dw", "Rw", "Dw'", "Rw'", "Dw", "Rw", "Uw", "Rw'", "Dw'", "Rw", "Dw", "Rw'", "Dw'", "Rw", "Uw'", "Bw2")),
    PatternAlgo("Checker", listOf("B2", "R2", "D'", "F2", "D2", "B2", "U", "B2", "L2", "U", "L'", "R'", "B", "D", "U", "L2", "R", "Fw2", "Lw2", "D", "U", "Bw2", "Dw2", "R2", "B", "U2", "R", "L")),
)

private fun patternsFor(n: Int): List<PatternAlgo> = when (n) {
    2 -> PATTERN_2
    3 -> PATTERN_3
    4 -> PATTERN_4
    else -> PATTERN_BIG
}

// Kept for callers that iterate the 3x3 list by index.
val PATTERN_NAMES = listOf("Solved") + PATTERN_3.map { it.name }

fun patternNames(n: Int): List<String> = listOf("Solved") + patternsFor(n).map { it.name }

fun patternBoard(n: Int, index: Int): IntArray {
    val cube = Cube(n)
    if (index <= 0) return cube.solved()
    val algo = patternsFor(n).getOrNull(index - 1) ?: return cube.solved()
    return cube.apply(cube.solved(), algo.moves)
}

/** Face moves that turn solved into this pattern (empty for Solved). */
fun patternMoves(n: Int, index: Int): List<String> =
    if (index <= 0) emptyList() else patternsFor(n).getOrNull(index - 1)?.moves ?: emptyList()

/** Moves that take any 4x4-7x7 input (any colour scheme) to a solved cube. */
fun solveBigToSolved(cube: Cube, input: IntArray, n: Int): List<String>? {
    if (cube.isSolved(input)) return emptyList()
    for (i in 1 until patternNames(n).size) {
        val expected = targetInInputScheme(cube, input, patternBoard(n, i), n) ?: continue
        if (!expected.contentEquals(input)) continue
        val back = invSeq(patternMoves(n, i))
        if (cube.isSolved(cube.apply(input, back))) return back
    }
    val perm = BigCube.inferHomePerm(cube, input) ?: return null
    val mapped = BigCube.mapToHome(input, perm)
    val moves = if (n == 4) {
        runCatching { HumanBig4.solve(cube, mapped) }
            .getOrNull()
            ?.flatMap { it.moves }
            ?.takeIf { cube.isSolved(cube.apply(input, it)) }
            ?: BigCube.solve(cube, mapped)
    } else {
        BigCube.solve(cube, mapped)
    }
    if (moves == null || !cube.isSolved(cube.apply(input, moves))) return null
    return moves
}

/** Index of a known pattern board in the size's catalogue, or -1. */
fun patternIndexForBoard(n: Int, board: IntArray): Int {
    for (i in 1 until patternNames(n).size) {
        if (patternBoard(n, i).contentEquals(board)) return i
    }
    return -1
}

fun patternPossible(board: IntArray, n: Int): Boolean {
    if (n == 1) {
        for (f in 0 until 6) {
            val c = board[f]
            if (c < 0) return false
            for (g in f + 1 until 6) if (board[g] == c) return false
        }
        return true
    }
    val cube = Cube(n)
    val scheme = schemeFor(cube, board, n) ?: return false
    val state = decodeCubies(board, cube, scheme) ?: return false
    return if (n == 2) {
        if (state.cp.toSet().size != 8 || state.co.sum() % 3 != 0) return false
        val moves = Kociemba.solveCorners(state.cp, state.co) ?: return false
        val c = Cube(2)
        c.isSolved(c.apply(board, moves))
    } else {
        val moves = Kociemba.solveCube(state) ?: return false
        val c = Cube(3)
        c.isSolved(c.apply(board, moves))
    }
}

// ---------------------------------------------------- short pattern composition

/** Face relabellings that re-orient a pattern algorithm round the cube. */
private val PATTERN_FACE_ROTATIONS: List<IntArray> = ROTATION_SCHEMES.map { scheme ->
    IntArray(6) { face -> scheme.indexOf(HOME_COLORS[face]) }
}

private fun patternAlgVariants(alg: List<String>): List<List<String>> {
    if (alg.isEmpty()) return listOf(alg)
    val out = ArrayList<List<String>>()
    out.add(alg)
    for (map in PATTERN_FACE_ROTATIONS) {
        val mapped = alg.map { move ->
            val c = move[0]
            if (FACE_KEYS.indexOf(c.toString()) >= 0) {
                FACE_KEYS[map[faceIndexOf(c)]] + move.substring(1)
            } else move
        }
        if (out.none { it == mapped }) out.add(mapped)
    }
    return out
}

/**
 * Verified pattern solve: finish [input], then apply [alg] from the finished
 * cube (retrying face-conjugated variants), with the generic two-leg solver as
 * fallback. The returned expected board is checked against the input scheme on
 * the real board.
 */
fun solvePatternShort(
    cube: Cube,
    input: IntArray,
    target: IntArray,
    alg: List<String>?,
    n: Int,
): PatternSolution? {
    if (n <= 3) {
        val expected = targetInInputScheme(cube, input, target, n) ?: return null
        if (input.contentEquals(expected)) return PatternSolution(emptyList(), expected)
        val moves = solveInto(cube, input, target, n) ?: return null
        if (!cube.apply(input, moves).contentEquals(expected)) return null
        return PatternSolution(moves, expected)
    }
    // Big cubes: the input's real scheme is only known once it is solved, so
    // solve first and build the expected target in that same frame.
    val toSolved = solveBigToSolved(cube, input, n) ?: return null
    val solved = cube.apply(input, toSolved)
    // A solved target is reached by the solved leg itself. A null algorithm is
    // a user-painted board in the input's own colours; catalogue patterns are
    // in the HOME scheme and are recoloured into the input's solved frame.
    val expected = when {
        cube.isSolved(target) -> solved.copyOf()
        alg == null -> target.copyOf()
        else -> targetInSolvedScheme(cube, solved, target) ?: return null
    }
    if (input.contentEquals(expected)) return PatternSolution(emptyList(), expected)
    if (alg != null) {
        for (variant in patternAlgVariants(alg)) {
            val all = toSolved + variant
            if (cube.apply(input, all).contentEquals(expected)) return PatternSolution(all, expected)
        }
    }
    if (cube.isSolved(target)) {
        return PatternSolution(toSolved, expected).takeIf {
            cube.apply(input, it.moves).contentEquals(expected)
        }
    }
    // Custom/unknown targets: solve the target in the home scheme and compose.
    val targetPerm = BigCube.inferHomePerm(cube, target) ?: return null
    val mappedTarget = BigCube.mapToHome(target, targetPerm)
    val toSolvedTarget = BigCube.solve(cube, mappedTarget) ?: return null
    val all = toSolved + invSeq(toSolvedTarget)
    if (!cube.apply(input, all).contentEquals(expected)) return null
    return PatternSolution(all, expected)
}

/** Recolour a HOME-scheme [target] into the colour scheme of a solved board. */
fun targetInSolvedScheme(cube: Cube, solved: IntArray, target: IntArray): IntArray? {
    val n = cube.n
    if (solved.size != 6 * n * n || !cube.isSolved(solved)) return null
    val scheme = IntArray(6) { solved[it * n * n] }
    if (scheme.any { it < 0 } || scheme.toSet().size != 6) return null
    return IntArray(target.size) { i ->
        val c = target[i]
        if (c < 0) -1 else {
            val f = HOME_COLORS.indexOf(c)
            if (f < 0) return null
            scheme[f]
        }
    }
}

// -------------------------------------------------------- pyraminx patterns

/** A Pyraminx pattern as moves from solved; each name is read off the result. */
private data class PyraPatternAlgo(val name: String, val moves: List<String>)

private val PYRA_PATTERNS = listOf(
    PyraPatternAlgo("Twisted tips", listOf("u", "r", "l", "b")),
    PyraPatternAlgo("Two twisted tips", listOf("u", "r")),
    PyraPatternAlgo(
        "Three-face checker",
        listOf("R", "U", "R'", "U", "R", "U", "R'"),
    ),
    PyraPatternAlgo("Pinwheel", listOf("U", "R", "L", "B")),
    PyraPatternAlgo(
        "Corner swaps",
        listOf("R", "L", "R'", "L'", "R", "L", "R'", "L'"),
    ),
    PyraPatternAlgo(
        "Triple spot",
        listOf("U", "R", "U", "R'", "U", "R", "U", "R'"),
    ),
)

fun pyraPatternNames(): List<String> = listOf("Solved") + PYRA_PATTERNS.map { it.name }

fun pyraPatternMoves(index: Int): List<String> =
    if (index <= 0) emptyList() else PYRA_PATTERNS.getOrNull(index - 1)?.moves ?: emptyList()

fun applyPyra(board: IntArray, moves: List<String>): IntArray {
    var out = board
    for (key in moves) out = Pyraminx.applyPerm(out, Pyraminx.moves[key]!!.perm)
    return out
}

fun invPyraSeq(seq: List<String>): List<String> = seq.asReversed().map {
    if (it.endsWith("'")) it.dropLast(1) else "$it'"
}

fun pyraPatternBoard(index: Int): IntArray =
    applyPyra(Pyraminx.solvedColors(), pyraPatternMoves(index))

fun pyraPatternOptions(): List<PatternOption> {
    val names = pyraPatternNames()
    return names.indices.map { PatternOption(names[it], pyraPatternBoard(it), pyraPatternMoves(it)) }
}

/** Face -> sticker colour for a legal Pyraminx, or null. */
fun pyraFaceColours(board: IntArray): IntArray? {
    if (board.size != 36 || board.any { it < 0 }) return null
    val counts = HashMap<Int, Int>()
    for (c in board) counts[c] = (counts[c] ?: 0) + 1
    if (counts.size != 4 || counts.values.any { it != 9 }) return null
    val opposite = intArrayOf(3, 2, 1, 0)
    val face = IntArray(4)
    for (v in 0 until 4) {
        val seen = Pyraminx.centers[v].cells.map { board[it] }.toSet()
        if (seen.size != 3) return null
        val missing = counts.keys.filter { it !in seen }
        if (missing.size != 1) return null
        face[opposite[v]] = missing[0]
    }
    return face.takeIf { it.toSet().size == 4 }
}

/** [target] recoloured into [input]'s scheme, or null when a scheme is unknown. */
fun pyraTargetInInputScheme(input: IntArray, target: IntArray): IntArray? {
    val inputFace = pyraFaceColours(input) ?: return null
    val targetFace = pyraFaceColours(target) ?: return null
    val map = IntArray(4)
    for (c in 0 until 4) {
        val f = targetFace.indexOf(c)
        if (f < 0) return null
        map[c] = inputFace[f]
    }
    return IntArray(target.size) { i -> target[i].let { if (it < 0) -1 else map[it] } }
}

/** Moves from [input] into [target] in the input colour scheme, verified. */
fun solvePyraInto(input: IntArray, target: IntArray, alg: List<String>? = null): List<String>? {
    val expected = pyraTargetInInputScheme(input, target) ?: return null
    if (input.contentEquals(expected)) return emptyList()
    // Catalogue algorithms already run solved -> target; an unknown target is
    // solved back and inverted.
    val targetAlg = if (alg != null && alg.isNotEmpty()) alg else {
        Pyraminx.solve(target).moves?.let { invPyraSeq(it) } ?: return null
    }
    val toSolved = HumanPyra.solve(input)?.flatMap { it.moves }
        ?: Pyraminx.solve(input).moves
        ?: return null
    val all = toSolved + targetAlg
    return all.takeIf { applyPyra(input, it).contentEquals(expected) }
}
