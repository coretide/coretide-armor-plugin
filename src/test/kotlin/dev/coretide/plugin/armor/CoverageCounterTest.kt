/*
 * Copyright 2025 Kushal Patel
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.coretide.plugin.armor

import java.io.File
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * `coverage { counter }`: the overall minimum, the per-class minimum and the baseline count instructions, lines or
 * branches. Each project has one class, `Branchy`, whose single-line ternary is fully covered by lines but only half
 * covered by branches and by instructions, so a gate that counts the wrong thing gives the wrong verdict.
 */
class CoverageCounterTest {
    private val baselinePath = "config/coverage/class-coverage-baseline.txt"
    private val counters = "dev.coretide.plugin.armor.enumeration.CoverageCounter"

    private fun writeJavaProject(
        dir: File,
        coverage: String,
    ) {
        ArmorTestFixture.writeProject(
            dir,
            armorConfig = "    spotbugs { enabled = false }\n    coverage { $coverage }",
            extraScript = DEPENDENCIES,
        )
        dir.resolve("src/main/java/com/example/Branchy.java").writeText(
            "package com.example;\n\npublic class Branchy {\n    public int sign(int value) {\n" +
                "        return value > 0 ? 1 : value * 2 - 7 + value;\n    }\n}\n",
        )
        dir.resolve("src/test/java/com/example").apply { mkdirs() }.resolve("BranchyTest.java").writeText(
            "package com.example;\n\nimport org.junit.jupiter.api.Test;\n\nclass BranchyTest {\n    @Test\n    void signs() {\n" +
                "        org.junit.jupiter.api.Assertions.assertEquals(1, new Branchy().sign(1));\n" +
                "        org.junit.jupiter.api.Assertions.assertEquals(3, new Sample().add(1, 2));\n    }\n}\n",
        )
    }

    private fun writeKotlinProject(
        dir: File,
        coverage: String,
    ) {
        ArmorTestFixture.writeProject(
            dir,
            language = ArmorTestFixture.Language.KOTLIN,
            armorConfig = "    spotbugs { enabled = false }\n    detekt { enabled = false }\n    coverage { kover = true; $coverage }",
            extraScript = DEPENDENCIES,
        )
        dir.resolve("src/main/kotlin/com/example").apply { mkdirs() }.resolve("Branchy.kt").writeText(
            "package com.example\n\nclass Branchy {\n    fun sign(value: Int): Int = if (value > 0) 1 else value * 2 - 7 + value\n}\n",
        )
        dir.resolve("src/test/kotlin/com/example").apply { mkdirs() }.resolve("BranchyTest.kt").writeText(
            "package com.example\n\nimport org.junit.jupiter.api.Assertions.assertEquals\nimport org.junit.jupiter.api.Test\n\n" +
                "class BranchyTest {\n    @Test\n    fun signs() {\n        assertEquals(1, Branchy().sign(1))\n        assertEquals(3, Sample().add(1, 2))\n    }\n}\n",
        )
    }

    private fun gate(dir: File) = ArmorTestFixture.run(dir, "jacocoTestCoverageVerification")

    private fun failingGate(dir: File) = ArmorTestFixture.runAndFail(dir, "jacocoTestCoverageVerification")

    @Test
    fun `without a counter, JaCoCo counts instructions in the overall minimum`(
        @TempDir dir: File,
    ) {
        writeJavaProject(dir, "minimum = 0.9; classMinimum = 0.0")

        val failure = failingGate(dir)

        assertContains(failure.output, "Rule violated for bundle armor-fixture: instructions covered ratio is")
    }

    @Test
    fun `counter INSTRUCTION fails the overall minimum that lines would meet`(
        @TempDir dir: File,
    ) {
        writeJavaProject(dir, "counter = $counters.INSTRUCTION; minimum = 0.9; classMinimum = 0.0")

        val failure = failingGate(dir)

        assertContains(failure.output, "Rule violated for bundle armor-fixture: instructions covered ratio is")
    }

    @Test
    fun `counter LINE passes the overall minimum that instructions and branches would miss`(
        @TempDir dir: File,
    ) {
        writeJavaProject(dir, "counter = $counters.LINE; minimum = 0.9; classMinimum = 0.0")

        assertEquals(TaskOutcome.SUCCESS, gate(dir).task(":jacocoTestCoverageVerification")?.outcome)
    }

    @Test
    fun `counter LINE fails the overall minimum when lines are missed`(
        @TempDir dir: File,
    ) {
        writeJavaProject(dir, "counter = $counters.LINE; minimum = 1.0; classMinimum = 0.0")
        dir.resolve("src/main/java/com/example/Missed.java").writeText(
            "package com.example;\n\npublic class Missed {\n    public int twice(int value) {\n        int doubled = value * 2;\n" +
                "        return doubled;\n    }\n}\n",
        )

        val failure = failingGate(dir)

        assertContains(failure.output, "Rule violated for bundle armor-fixture: lines covered ratio is")
    }

    @Test
    fun `counter BRANCH fails the overall minimum that lines would meet`(
        @TempDir dir: File,
    ) {
        writeJavaProject(dir, "counter = $counters.BRANCH; minimum = 0.9; classMinimum = 0.0")

        val failure = failingGate(dir)

        assertContains(failure.output, "Rule violated for bundle armor-fixture: branches covered ratio is 0.5")
    }

    @Test
    fun `counter INSTRUCTION fails the per-class minimum that lines would meet`(
        @TempDir dir: File,
    ) {
        writeJavaProject(dir, "counter = $counters.INSTRUCTION; minimum = 0.0; classMinimum = 0.9")

        val failure = failingGate(dir)

        assertContains(failure.output, "Rule violated for class com.example.Branchy: instructions covered ratio is")
        assertFalse(failure.output.contains("class com.example.Sample:"), "a covered class was reported")
    }

    @Test
    fun `counter LINE passes the per-class minimum that instructions and branches would miss`(
        @TempDir dir: File,
    ) {
        writeJavaProject(dir, "counter = $counters.LINE; minimum = 0.0; classMinimum = 0.9")

        assertEquals(TaskOutcome.SUCCESS, gate(dir).task(":jacocoTestCoverageVerification")?.outcome)
    }

    @Test
    fun `counter LINE fails a class with uncovered lines`(
        @TempDir dir: File,
    ) {
        writeJavaProject(dir, "counter = $counters.LINE; minimum = 0.0; classMinimum = 0.8")
        dir.resolve("src/main/java/com/example/Untested.java").writeText(
            "package com.example;\n\npublic class Untested {\n    public int twice(int value) {\n        return value * 2;\n    }\n}\n",
        )

        val failure = failingGate(dir)

        assertContains(failure.output, "Rule violated for class com.example.Untested: lines covered ratio is 0.0")
        assertFalse(failure.output.contains("class com.example.Branchy:"), "a fully covered class was reported")
    }

    @Test
    fun `counter BRANCH fails the per-class minimum that lines would meet`(
        @TempDir dir: File,
    ) {
        writeJavaProject(dir, "counter = $counters.BRANCH; minimum = 0.0; classMinimum = 0.9")

        val failure = failingGate(dir)

        assertContains(failure.output, "Rule violated for class com.example.Branchy: branches covered ratio is 0.5")
        assertFalse(failure.output.contains("class com.example.Sample:"), "a class without branches was reported")
    }

    @Test
    fun `the baseline counts instructions by default, and says so`(
        @TempDir dir: File,
    ) {
        writeJavaProject(dir, "minimum = 0.0; classMinimum = 0.9")

        val written = ArmorTestFixture.run(dir, "armorCoverageBaseline")

        val file = dir.resolve(baselinePath).readLines()
        assertEquals(listOf("com.example.Branchy"), file.filterNot { it.startsWith("#") })
        assertContains(file.first(), "Classes below 90% of instructions covered")
        assertContains(written.output, "1 classes below 90% of instructions are listed in")
        assertEquals(TaskOutcome.SUCCESS, gate(dir).task(":jacocoTestCoverageVerification")?.outcome)
    }

    @Test
    fun `the baseline of counter LINE lists the classes below the minimum in lines`(
        @TempDir dir: File,
    ) {
        writeJavaProject(dir, "counter = $counters.LINE; minimum = 0.0; classMinimum = 0.8")
        dir.resolve("src/main/java/com/example/Untested.java").writeText(
            "package com.example;\n\npublic class Untested {\n    public int twice(int value) {\n        return value * 2;\n    }\n}\n",
        )

        val written = ArmorTestFixture.run(dir, "armorCoverageBaseline")
        val gate = gate(dir)

        val file = dir.resolve(baselinePath).readLines()
        assertEquals(listOf("com.example.Untested"), file.filterNot { it.startsWith("#") })
        assertContains(file.first(), "Classes below 80% of lines covered")
        assertContains(written.output, "1 classes below 80% of lines are listed in")
        assertEquals(TaskOutcome.SUCCESS, gate.task(":jacocoTestCoverageVerification")?.outcome)
    }

    @Test
    fun `the baseline of counter LINE leaves out a class that only instructions would list`(
        @TempDir dir: File,
    ) {
        writeJavaProject(dir, "counter = $counters.LINE; minimum = 0.0; classMinimum = 0.9")

        ArmorTestFixture.run(dir, "armorCoverageBaseline")

        assertEquals(emptyList(), dir.resolve(baselinePath).readLines().filterNot { it.startsWith("#") })
    }

    @Test
    fun `the baseline of counter BRANCH lists a class with half its branches covered`(
        @TempDir dir: File,
    ) {
        writeJavaProject(dir, "counter = $counters.BRANCH; minimum = 0.0; classMinimum = 0.9")

        val written = ArmorTestFixture.run(dir, "armorCoverageBaseline")

        val file = dir.resolve(baselinePath).readLines()
        assertEquals(listOf("com.example.Branchy"), file.filterNot { it.startsWith("#") })
        assertContains(file.first(), "Classes below 90% of branches covered")
        assertContains(written.output, "1 classes below 90% of branches are listed in")
    }

    @Test
    fun `the baseline still refuses to grow unless -Parmor-baseline-allowGrowth=true, in lines`(
        @TempDir dir: File,
    ) {
        writeJavaProject(dir, "counter = $counters.LINE; minimum = 0.0; classMinimum = 0.8")
        ArmorTestFixture.run(dir, "armorCoverageBaseline")
        dir.resolve("src/main/java/com/example/Newer.java").writeText(
            "package com.example;\n\npublic class Newer {\n    public int twice(int value) {\n        return value * 2;\n    }\n}\n",
        )

        val refused = ArmorTestFixture.runAndFail(dir, "armorCoverageBaseline")
        assertContains(refused.output, "Refusing to grow the coverage baseline")
        assertContains(refused.output, "newly below 80% of lines")
        assertContains(refused.output, "com.example.Newer")
        assertFalse(dir.resolve(baselinePath).readText().contains("Newer"), "the baseline grew without being asked")

        ArmorTestFixture.run(dir, "armorCoverageBaseline", "-Parmor.baseline.allowGrowth=true")
        assertTrue(dir.resolve(baselinePath).readText().contains("com.example.Newer"))
    }

    @Test
    fun `armorInfo says what the gates count`(
        @TempDir dir: File,
    ) {
        writeJavaProject(dir, "counter = $counters.LINE; minimum = 0.95; classMinimum = 0.8")

        val output = ArmorTestFixture.run(dir, "armorInfo").output

        assertContains(output, "at least 95% of lines, 80% of lines per class")
    }

    @Test
    fun `Kover counts lines when no counter is set`(
        @TempDir dir: File,
    ) {
        writeKotlinProject(dir, "minimum = 0.9; classMinimum = 0.9")

        assertEquals(TaskOutcome.SUCCESS, ArmorTestFixture.run(dir, "koverVerify").task(":koverVerify")?.outcome)
    }

    @Test
    fun `Kover honours counter LINE`(
        @TempDir dir: File,
    ) {
        writeKotlinProject(dir, "counter = $counters.LINE; minimum = 0.9; classMinimum = 0.9")

        assertEquals(TaskOutcome.SUCCESS, ArmorTestFixture.run(dir, "koverVerify").task(":koverVerify")?.outcome)
    }

    @Test
    fun `Kover honours counter INSTRUCTION`(
        @TempDir dir: File,
    ) {
        writeKotlinProject(dir, "counter = $counters.INSTRUCTION; minimum = 0.9; classMinimum = 0.0")

        val failure = ArmorTestFixture.runAndFail(dir, "koverVerify")

        assertContains(failure.output, "instructions covered percentage is")
    }

    @Test
    fun `Kover honours counter BRANCH`(
        @TempDir dir: File,
    ) {
        writeKotlinProject(dir, "counter = $counters.BRANCH; minimum = 0.0; classMinimum = 0.9")

        val failure = ArmorTestFixture.runAndFail(dir, "koverVerify")

        assertContains(failure.output, "branches covered percentage for class 'com.example.Branchy' is 50")
    }

    private companion object {
        val DEPENDENCIES =
            """
            dependencies {
                testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
                testRuntimeOnly("org.junit.platform:junit-platform-launcher")
            }
            """.trimIndent()
    }
}
