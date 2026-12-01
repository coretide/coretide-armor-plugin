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
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class NoPrintlnTest {
    private val on = "    noPrintln { enabled = true }\n    spotbugs { enabled = false }\n    coverage { minimum = 0.0; classMinimum = 0.0 }"

    private fun writeJava(
        dir: File,
        name: String,
        body: String,
        source: String = "main",
    ) {
        dir.resolve("src/$source/java/com/example").apply { mkdirs() }.resolve("$name.java").writeText(
            "package com.example;\n\npublic class $name {\n    public void run() {\n$body\n    }\n}\n",
        )
    }

    @Test
    fun `a System out in main fails the build, with the file and line`(
        @TempDir dir: File,
    ) {
        ArmorTestFixture.writeProject(dir, armorConfig = on)
        writeJava(dir, "Noisy", "        System.out.println(\"hello\");")

        val failure = ArmorTestFixture.runAndFail(dir, "codeQuality")

        assertEquals(TaskOutcome.FAILED, failure.task(":noPrintln")?.outcome)
        assertContains(failure.output, "src/main/java/com/example/Noisy.java:5  System.out.println(\"hello\");")
    }

    @Test
    fun `println and print in Kotlin main fail the build`(
        @TempDir dir: File,
    ) {
        ArmorTestFixture.writeProject(dir, language = Language.KOTLIN, armorConfig = "$on\n    detekt { enabled = false }")
        dir.resolve("src/main/kotlin/com/example/Noisy.kt").writeText("package com.example\n\nfun shout() {\n    println(\"a\")\n    print(\"b\")\n    System.err.println(\"c\")\n}\n")

        val failure = ArmorTestFixture.runAndFail(dir, "noPrintln")

        assertContains(failure.output, "Noisy.kt:4  println(\"a\")")
        assertContains(failure.output, "Noisy.kt:5  print(\"b\")")
        assertContains(failure.output, "Noisy.kt:6  System.err.println(\"c\")")
    }

    @Test
    fun `comments, declarations, test sources and logger calls pass`(
        @TempDir dir: File,
    ) {
        ArmorTestFixture.writeProject(dir, language = Language.KOTLIN, armorConfig = "$on\n    detekt { enabled = false }")
        dir.resolve("src/main/kotlin/com/example/Quiet.kt").writeText(
            "package com.example\n\n// println(\"no\")\n/*\n System.out.println(\"no\")\n*/\n" +
                "class Quiet {\n    fun print(value: String) = value.length\n\n    fun pretty() = listOf(1).toString().length\n}\n",
        )
        dir.resolve("src/test/kotlin/com/example").apply { mkdirs() }.resolve("QuietTest.kt").writeText(
            "package com.example\n\nclass QuietTest {\n    fun go() {\n        println(\"fine in tests\")\n    }\n}\n",
        )

        val result = ArmorTestFixture.run(dir, "noPrintln")

        assertEquals(TaskOutcome.SUCCESS, result.task(":noPrintln")?.outcome)
    }

    @Test
    fun `noPrintln is in the build tier when on`(
        @TempDir dir: File,
    ) {
        ArmorTestFixture.writeProject(dir, armorConfig = on)
        writeJava(dir, "Quiet", "        int value = 1;")

        val result = ArmorTestFixture.run(dir, "codeQuality")

        assertEquals(TaskOutcome.SUCCESS, result.task(":noPrintln")?.outcome)
    }

    @Test
    fun `it is off by default, and a println in main passes`(
        @TempDir dir: File,
    ) {
        ArmorTestFixture.writeProject(dir, armorConfig = "    spotbugs { enabled = false }\n    coverage { minimum = 0.0; classMinimum = 0.0 }")
        writeJava(dir, "Noisy", "        System.out.println(\"hello\");")

        val result = ArmorTestFixture.run(dir, "codeQuality", "tasks", "--all")

        assertEquals(TaskOutcome.SUCCESS, result.task(":codeQuality")?.outcome)
        assertEquals(null, result.task(":noPrintln"), "noPrintln ran although it is off")
        assertFalse(result.output.lineSequence().any { it.startsWith("noPrintln ") }, "a noPrintln task exists although it is off")
    }

    @Test
    fun `it works with the configuration cache`(
        @TempDir dir: File,
    ) {
        ArmorTestFixture.writeProject(dir, armorConfig = on)
        writeJava(dir, "Quiet", "        int value = 1;")

        ArmorTestFixture.run(dir, "noPrintln", "--configuration-cache")
        val reused = ArmorTestFixture.run(dir, "noPrintln", "--configuration-cache")

        assertContains(reused.output, "Reusing configuration cache")
    }
}
