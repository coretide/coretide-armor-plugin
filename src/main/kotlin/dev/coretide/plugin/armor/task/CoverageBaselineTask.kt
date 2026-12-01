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

import dev.coretide.plugin.armor.util.LogUtil
import dev.coretide.plugin.armor.util.XmlReports
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import org.w3c.dom.Element
import java.io.File

@UntrackedTask(because = "Writes the baseline into the source tree, where it is meant to be committed")
abstract class CoverageBaselineTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val report: ConfigurableFileCollection

    @get:OutputFile
    abstract val baseline: RegularFileProperty

    @get:Input
    abstract val classMinimum: Property<Double>

    @get:Input
    abstract val allowGrowth: Property<Boolean>

    @get:Input
    abstract val projectName: Property<String>

    init {
        group = "verification"
        description = "📉 Writes the classes below the per-class coverage minimum, which the gate then leaves out"
    }

    @TaskAction
    fun write() {
        val source = report.files.firstOrNull { it.isFile }
        if (source == null) {
            LogUtil.essential(this, "📉 ${projectName.get()}: no JaCoCo report, so there is nothing to baseline")
            return
        }
        val floor = classMinimum.get()
        val below = classesBelow(source, floor)
        val target = baseline.get().asFile
        val previous = if (target.isFile) read(target) else null
        val added = previous?.let { below - it }.orEmpty()
        if (added.isNotEmpty() && !allowGrowth.get()) {
            throw GradleException(
                "Refusing to grow the coverage baseline of ${projectName.get()}: these classes are newly below " +
                    "${percent(floor)} of instructions:\n${added.sorted().joinToString("\n") { "  $it" }}\n" +
                    "Cover them, or run again with -Parmor.baseline.allowGrowth=true to accept them on purpose.",
            )
        }
        target.parentFile.mkdirs()
        target.writeText(render(below, floor))
        val dropped = previous.orEmpty() - below
        LogUtil.essential(
            this,
            "📉 ${projectName.get()}: ${below.size} classes below ${percent(floor)} of instructions are listed in ${target.path}" +
                if (dropped.isEmpty()) "" else ", and ${dropped.size} that now meet it were dropped",
        )
    }

    private fun render(
        classes: Set<String>,
        floor: Double,
    ): String =
        buildString {
            appendLine("# Classes below ${percent(floor)} of instructions covered, which the per-class coverage gate leaves out.")
            appendLine("# Every other class must meet it. Delete an entry once its class is covered; regenerate with")
            appendLine("# ./gradlew armorCoverageBaseline, which refuses to add a class unless -Parmor.baseline.allowGrowth=true.")
            classes.sorted().forEach { appendLine(it) }
        }

    private fun percent(fraction: Double): String = "${Math.round(fraction * 100)}%"

    companion object {
        const val TASK_NAME = "armorCoverageBaseline"

        fun read(file: File): Set<String> =
            file
                .readLines()
                .map { it.substringBefore('#').trim() }
                .filter { it.isNotEmpty() }
                .toSet()

        fun classesBelow(
            report: File,
            floor: Double,
        ): Set<String> =
            XmlReports
                .parse(report)
                .getElementsByTagName("class")
                .let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }
                .filter { clazz -> ratio(clazz)?.let { it < floor } == true }
                .map { it.getAttribute("name").replace('/', '.').replace('$', '.') }
                .toSet()

        private fun ratio(clazz: Element): Double? {
            val instructions = XmlReports.children(clazz, "counter").firstOrNull { it.getAttribute("type") == "INSTRUCTION" } ?: return null
            val missed = instructions.getAttribute("missed").toInt()
            val covered = instructions.getAttribute("covered").toInt()
            return if (missed + covered == 0) null else covered.toDouble() / (missed + covered)
        }
    }
}
