/*
 * Copyright 2025 Kushal Patel
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.coretide.plugin.armor.task

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File

@DisableCachingByDefault(because = "A source scan costs less than caching it")
abstract class NoPrintlnTask : DefaultTask() {
    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFiles: ConfigurableFileCollection

    @get:Internal
    abstract val projectDirectory: DirectoryProperty

    init {
        group = "verification"
        description = "🚫 Fails when src/main writes to stdout or stderr instead of logging"
    }

    @TaskAction
    fun check() {
        val root = projectDirectory.get().asFile
        val offenders = sourceFiles.files.sortedBy { it.path }.flatMap { offences(it, root) }
        if (offenders.isEmpty()) return
        throw GradleException(
            "src/main must not write to stdout or stderr; use a logger. Set noPrintln { enabled = false } to stop this check.\n" +
                offenders.joinToString("\n") { "  $it" },
        )
    }

    companion object {
        const val TASK_NAME = "noPrintln"

        private val SYSTEM_STREAM = Regex("""\bSystem\s*\.\s*(out|err)\b""")
        private val KOTLIN_PRINT = Regex("""(^|[^\w.])(println|print)\s*\(""")
        private val DECLARATION = Regex("""\bfun\s+(println|print)\b""")

        fun offences(
            file: File,
            root: File,
        ): List<String> {
            val kotlin = file.extension == "kt"
            var inBlockComment = false
            return file.readLines().mapIndexedNotNull { index, line ->
                val code = stripComments(line, inBlockComment)
                inBlockComment = code.second
                val text = code.first
                val hit = SYSTEM_STREAM.containsMatchIn(text) || (kotlin && KOTLIN_PRINT.containsMatchIn(text) && !DECLARATION.containsMatchIn(text))
                if (hit) "${file.relativeTo(root).invariantSeparatorsPath}:${index + 1}  ${line.trim()}" else null
            }
        }

        private fun stripComments(
            line: String,
            startsInBlock: Boolean,
        ): Pair<String, Boolean> {
            val out = StringBuilder()
            var inBlock = startsInBlock
            var i = 0
            while (i < line.length) {
                when {
                    inBlock && line.startsWith("*/", i) -> {
                        inBlock = false
                        i += 2
                    }
                    inBlock -> i++
                    line.startsWith("/*", i) -> {
                        inBlock = true
                        i += 2
                    }
                    line.startsWith("//", i) -> i = line.length
                    else -> out.append(line[i++])
                }
            }
            return out.toString() to inBlock
        }
    }
}
