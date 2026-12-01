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

class ClassCoverageBaselineTest {
    private val baselinePath = "config/coverage/class-coverage-baseline.txt"

    private fun writeProject(
        dir: File,
        armorConfig: String = "",
    ) {
        ArmorTestFixture.writeProject(
            dir,
            armorConfig = "    spotbugs { enabled = false }\n    coverage { minimum = 0.0; classMinimum = 0.5 }\n$armorConfig",
            extraScript =
                """
                dependencies {
                    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
                    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
                }
                """.trimIndent(),
        )
        dir.resolve("src/test/java/com/example").apply { mkdirs() }.resolve("SampleTest.java").writeText(
            "package com.example;\n\nimport org.junit.jupiter.api.Test;\n\nclass SampleTest {\n    @Test\n    void adds() {\n" +
                "        org.junit.jupiter.api.Assertions.assertEquals(3, new Sample().add(1, 2));\n    }\n}\n",
        )
        writeUntested(dir, "Untested")
    }

    private fun writeUntested(
        dir: File,
        name: String,
    ) {
        dir.resolve("src/main/java/com/example/$name.java").writeText(
            "package com.example;\n\npublic class $name {\n    public int twice(int value) {\n        return value * 2;\n    }\n\n" +
                "    public static class Inner {\n        public int thrice(int value) {\n            return value * 3;\n        }\n    }\n}\n",
        )
    }

    @Test
    fun `a class below the minimum that is not in the baseline fails the gate`(
        @TempDir dir: File,
    ) {
        writeProject(dir)

        val failure = ArmorTestFixture.runAndFail(dir, "jacocoTestCoverageVerification")

        assertEquals(TaskOutcome.FAILED, failure.task(":jacocoTestCoverageVerification")?.outcome)
        assertContains(failure.output, "Rule violated for class com.example.Untested: instructions covered ratio is 0.0")
        assertFalse(failure.output.contains("class com.example.Sample:"), "a covered class was reported")
    }

    @Test
    fun `the baseline lists the classes below the minimum, and the gate then leaves them out`(
        @TempDir dir: File,
    ) {
        writeProject(dir)

        val written = ArmorTestFixture.run(dir, "armorCoverageBaseline")
        val gate = ArmorTestFixture.run(dir, "jacocoTestCoverageVerification")

        val classes = dir.resolve(baselinePath).readLines().filterNot { it.startsWith("#") }
        assertEquals(listOf("com.example.Untested", "com.example.Untested.Inner"), classes)
        assertContains(written.output, "2 classes below 50% of instructions are listed in")
        assertEquals(TaskOutcome.SUCCESS, gate.task(":jacocoTestCoverageVerification")?.outcome)
    }

    @Test
    fun `a class added after the baseline must meet the minimum`(
        @TempDir dir: File,
    ) {
        writeProject(dir)
        ArmorTestFixture.run(dir, "armorCoverageBaseline")
        writeUntested(dir, "Newer")

        val failure = ArmorTestFixture.runAndFail(dir, "jacocoTestCoverageVerification")

        assertContains(failure.output, "Rule violated for class com.example.Newer: instructions covered ratio is 0.0")
        assertFalse(failure.output.contains("class com.example.Untested:"), "a baselined class was reported")
    }

    @Test
    fun `the baseline refuses to grow unless that is asked for, and drops a class that is now covered`(
        @TempDir dir: File,
    ) {
        writeProject(dir)
        ArmorTestFixture.run(dir, "armorCoverageBaseline")
        writeUntested(dir, "Newer")

        val refused = ArmorTestFixture.runAndFail(dir, "armorCoverageBaseline")
        assertContains(refused.output, "Refusing to grow the coverage baseline")
        assertContains(refused.output, "com.example.Newer")
        assertFalse(dir.resolve(baselinePath).readText().contains("Newer"), "the baseline grew without being asked")

        ArmorTestFixture.run(dir, "armorCoverageBaseline", "-Parmor.baseline.allowGrowth=true")
        assertTrue(dir.resolve(baselinePath).readText().contains("com.example.Newer"))

        dir.resolve("src/test/java/com/example/NewerTest.java").writeText(
            "package com.example;\n\nimport org.junit.jupiter.api.Test;\n\nclass NewerTest {\n    @Test\n    void covers() {\n" +
                "        new Newer().twice(1);\n        new Newer.Inner().thrice(1);\n    }\n}\n",
        )
        val dropped = ArmorTestFixture.run(dir, "armorCoverageBaseline")

        assertContains(dropped.output, "2 that now meet it were dropped")
        assertFalse(dir.resolve(baselinePath).readText().contains("Newer"))
    }

    @Test
    fun `coverage { classBaselineFile } moves the baseline`(
        @TempDir dir: File,
    ) {
        writeProject(dir, armorConfig = "    coverage { classBaselineFile = \"quality/classes.txt\" }")

        ArmorTestFixture.run(dir, "armorCoverageBaseline")

        assertTrue(dir.resolve("quality/classes.txt").isFile)
        assertFalse(dir.resolve(baselinePath).exists())
        assertEquals(TaskOutcome.SUCCESS, ArmorTestFixture.run(dir, "jacocoTestCoverageVerification").task(":jacocoTestCoverageVerification")?.outcome)
    }

    @Test
    fun `the baseline works with the configuration cache`(
        @TempDir dir: File,
    ) {
        writeProject(dir)

        ArmorTestFixture.run(dir, "armorCoverageBaseline", "--configuration-cache")
        val gate = ArmorTestFixture.run(dir, "jacocoTestCoverageVerification", "--configuration-cache")

        assertEquals(TaskOutcome.SUCCESS, gate.task(":jacocoTestCoverageVerification")?.outcome)
    }
}
