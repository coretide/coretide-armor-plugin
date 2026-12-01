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

import dev.coretide.plugin.armor.ArmorTestFixture.Language
import java.io.File
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class KtlintTest {
    private val focus = "    ktlint { enabled = true }\n    spotbugs { enabled = false }\n    detekt { enabled = false }\n    coverage { minimum = 0.0; classMinimum = 0.0 }"

    private fun writeFormatted(
        dir: File,
        armorConfig: String = focus,
    ) {
        ArmorTestFixture.writeProject(dir, language = Language.KOTLIN, armorConfig = armorConfig)
        ArmorTestFixture.run(dir, "ktlintFormat")
    }

    private fun writeMisformatted(dir: File) {
        dir.resolve("src/main/kotlin/com/example/Messy.kt").writeText("package com.example\n\nclass Messy{fun go() = 1}\n")
    }

    @Test
    fun `a formatting violation fails check, and ktlintFormat fixes it`(
        @TempDir dir: File,
    ) {
        writeFormatted(dir)
        writeMisformatted(dir)

        val failure = ArmorTestFixture.runAndFail(dir, "check")
        assertEquals(TaskOutcome.FAILED, failure.task(":ktlintMainSourceSetCheck")?.outcome)
        assertContains(failure.output, "Messy.kt")

        ArmorTestFixture.run(dir, "ktlintFormat")
        val result = ArmorTestFixture.run(dir, "check")

        assertEquals(TaskOutcome.SUCCESS, result.task(":ktlintCheck")?.outcome)
        assertFalse(dir.resolve("src/main/kotlin/com/example/Messy.kt").readText().contains("Messy{"))
    }

    @Test
    fun `ktlint runs in the build tier`(
        @TempDir dir: File,
    ) {
        writeFormatted(dir)

        val result = ArmorTestFixture.run(dir, "codeQuality")

        assertEquals(TaskOutcome.SUCCESS, result.task(":ktlintCheck")?.outcome)
    }

    @Test
    fun `ktlint { ignoreFailures = true } reports and carries on`(
        @TempDir dir: File,
    ) {
        writeFormatted(dir, "$focus\n    ktlint { ignoreFailures = true }")
        writeMisformatted(dir)

        val result = ArmorTestFixture.run(dir, "check")

        assertEquals(TaskOutcome.SUCCESS, result.task(":ktlintCheck")?.outcome)
    }

    @Test
    fun `ktlint { enabled = false } leaves ktlint out`(
        @TempDir dir: File,
    ) {
        ArmorTestFixture.writeProject(dir, language = Language.KOTLIN, armorConfig = "$focus\n    ktlint { enabled = false }")
        writeMisformatted(dir)

        val result = ArmorTestFixture.run(dir, "check", "tasks", "--all")

        assertFalse(result.output.contains("ktlintCheck"), "ktlint is on although it is off")
        assertEquals(TaskOutcome.SUCCESS, result.task(":check")?.outcome)
    }

    @Test
    fun `the flat ktlint setting still works, and says what to write`(
        @TempDir dir: File,
    ) {
        ArmorTestFixture.writeProject(dir, language = Language.KOTLIN, armorConfig = "$focus\n    ktlint = false")
        writeMisformatted(dir)

        val result = ArmorTestFixture.run(dir, "check")

        assertContains(result.output, "ktlint = false is deprecated, and 1.0.0 removes it. Use ktlint { enabled = false }.")
        assertEquals(TaskOutcome.SUCCESS, result.task(":check")?.outcome)
    }

    @Test
    fun `a Java project gets no ktlint`(
        @TempDir dir: File,
    ) {
        ArmorTestFixture.writeProject(dir, armorConfig = focus)

        val result = ArmorTestFixture.run(dir, "codeQuality", "tasks", "--all")

        assertTrue(result.task(":codeQuality") != null)
        assertFalse(result.output.contains("ktlintCheck"), "ktlint ran in a Java project")
    }
}
