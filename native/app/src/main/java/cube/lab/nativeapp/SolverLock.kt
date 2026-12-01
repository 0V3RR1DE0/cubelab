package cube.lab.nativeapp

// One monitor for every CPU solver entry point. Solver caches and the big-cube
// pipeline are shared between calls, and a cancelled coroutine can still be
// running a search, so overlapping solves are serialised instead of racing.
internal val SOLVER_LOCK = Any()
