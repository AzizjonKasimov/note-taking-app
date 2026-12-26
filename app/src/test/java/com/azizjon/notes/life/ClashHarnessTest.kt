package com.azizjon.notes.life

import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentSkipListMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Runs the clash harness on the PC over many random seeds, several at a time. Set the system
 * properties `clash.seeds` and `clash.rounds` for a longer run (`-Pclash.seeds=500
 * -Pclash.rounds=300`), and `clash.from` to start at a later seed (`-Pclash.from=26
 * -Pclash.seeds=26` runs seed 26 alone). A failed seed's repos stay on disk, and the failure names
 * their folder and the command that runs that seed alone.
 */
class ClashHarnessTest {

    @Test
    fun clashingEditsLoseNothing() {
        val first = System.getProperty("clash.from")?.toInt() ?: 1
        val last = System.getProperty("clash.seeds")?.toInt() ?: 40
        val rounds = System.getProperty("clash.rounds")?.toInt() ?: 150
        require(first <= last) { "no seeds from $first to $last" }
        val root = Files.createTempDirectory("clash").toFile()
        ClashHarness.isolateGitConfig(File(root, "config"))

        // A seed spends nearly all its time in small file operations, and seeds share nothing but
        // the git settings above, so several run side by side: on half the processors, since more
        // gain little, and on threads that give way to whatever else the PC is doing.
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
        val pool = Executors.newFixedThreadPool(threads) { work ->
            Thread(work, "clash").apply { priority = Thread.MIN_PRIORITY }
        }
        val reports = ConcurrentSkipListMap<Int, ClashHarness.Report>()
        val failures = ConcurrentSkipListMap<Int, Throwable>()
        for (seed in first..last) {
            pool.execute {
                // After a failure the seeds already running finish, and no other starts.
                if (failures.isNotEmpty()) return@execute
                val dir = File(root, "run$seed")
                try {
                    reports[seed] = ClashHarness(dir, seed.toLong()).run(rounds)
                    dir.deleteRecursively()
                } catch (e: Throwable) {
                    val alone = "\"-Pclash.from=$seed\" \"-Pclash.seeds=$seed\" \"-Pclash.rounds=$rounds\""
                    failures[seed] = AssertionError(
                        "seed $seed: ${e.message}\nIts repos are in $dir. To run it alone: " +
                            ".\\gradlew.bat testDebugUnitTest --tests *ClashHarnessTest $alone",
                        e,
                    )
                }
            }
        }
        pool.shutdown()
        pool.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS)

        failures.values.firstOrNull()?.let { shown ->
            failures.values.drop(1).forEach(shown::addSuppressed)
            throw shown
        }
        check(reports.size == last - first + 1) { "only seeds ${reports.keys} ran" }
        root.deleteRecursively()
        val totals = ClashHarness.Report().apply { reports.values.forEach { add(it) } }
        println("clash harness, seeds $first to $last x $rounds rounds, $threads at a time: $totals")
    }
}

private fun ClashHarness.Report.add(other: ClashHarness.Report) {
    phoneEdits += other.phoneEdits
    pcEdits += other.pcEdits
    editorSaves += other.editorSaves
    commitEdits += other.commitEdits
    syncs += other.syncs
    crashes += other.crashes
    partialCheckouts += other.partialCheckouts
    pushesDuringSync += other.pushesDuringSync
    editsDuringSync += other.editsDuringSync
    staleLocks += other.staleLocks
    conflictFiles += other.conflictFiles
    keptBoth += other.keptBoth
    tokensAlive += other.tokensAlive
    tokensRemoved += other.tokensRemoved
}
