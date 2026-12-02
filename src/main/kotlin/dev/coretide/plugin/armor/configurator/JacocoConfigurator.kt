/*
 * Copyright 2025 Kushal Patel
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.coretide.plugin.armor.configurator

import dev.coretide.plugin.armor.CodeArmorExtension
import dev.coretide.plugin.armor.enumeration.CoverageCounter
import dev.coretide.plugin.armor.task.CoverageBaselineTask
import dev.coretide.plugin.armor.util.ExclusionUtil
import dev.coretide.plugin.armor.util.ExclusionUtil.generateJacocoVerificationExclusions
import dev.coretide.plugin.armor.util.LogUtil
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPlugin
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.withType
import org.gradle.testing.jacoco.plugins.JacocoPluginExtension
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReport
import org.gradle.testing.jacoco.tasks.JacocoReportBase

object JacocoConfigurator {
    const val TOOL_VERSION = "0.8.15"

    /**
     * The integration tests' coverage too, when they run in the same build; a report or check run on its own
     * reads whatever execution data exists.
     */
    private fun includeIntegrationTests(
        project: Project,
        extension: CodeArmorExtension,
        task: JacocoReportBase,
    ) {
        if (!extension.tests.integrationTests.get()) return
        task.executionData.from(project.layout.buildDirectory.file("jacoco/${IntegrationTestsConfigurator.TASK_NAME}.exec"))
        task.mustRunAfter(project.tasks.named { it == IntegrationTestsConfigurator.TASK_NAME })
    }

    private fun excludeFrom(
        project: Project,
        task: JacocoReportBase,
        exclusions: List<String>,
    ) {
        task.classDirectories.setFrom(
            project.files(task.classDirectories.files.map { directory -> project.fileTree(directory).exclude(exclusions) }),
        )
    }

    const val ALLOW_GROWTH_PROPERTY = "armor.baseline.allowGrowth"

    private fun classBaseline(
        project: Project,
        extension: CodeArmorExtension,
    ): List<String> =
        project.providers
            .fileContents(project.layout.projectDirectory.file(extension.coverage.classBaselineFile))
            .asText
            .map { text -> text.lines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() } }
            .getOrElse(emptyList())

    fun configureJacoco(
        project: Project,
        extension: CodeArmorExtension,
    ) {
        project.pluginManager.apply("jacoco")
        project.configure<JacocoPluginExtension> {
            toolVersion = extension.toolVersions.jacoco.get()
        }
        // The JaCoCo plugin only creates its report tasks alongside the Java plugin; looking them up in, say, a docs
        // or aggregator project failed the whole configuration.
        project.plugins.withType(JavaPlugin::class.java) {
            project.tasks.withType<Test>().configureEach { testTask ->
                testTask.finalizedBy("jacocoTestReport")
            }
            project.tasks.named("jacocoTestReport", JacocoReport::class.java) { report ->
                report.dependsOn("test")
                includeIntegrationTests(project, extension, report)
                report.reports { reports ->
                    reports.xml.required.set(true)
                    reports.html.required.set(true)
                    reports.csv.required.set(false)
                }
                excludeFrom(project, report, ExclusionUtil.generateJacocoReportExclusions(extension))
                report.doLast {
                    LogUtil.verbose("📊 JaCoCo coverage report generated")
                }
            }
            project.tasks.named("jacocoTestCoverageVerification", JacocoCoverageVerification::class.java) { verification ->
                verification.dependsOn("jacocoTestReport")
                includeIntegrationTests(project, extension, verification)
                // The classes the report leaves out, left out of the overall minimum too. Until 0.5.0 only the
                // per-class rule skipped them, so an untested main class dragged the whole project below it.
                excludeFrom(project, verification, ExclusionUtil.generateJacocoReportExclusions(extension))
                val counter = extension.coverage.effectiveCounter(kover = false).name
                verification.violationRules { rules ->
                    rules.rule { rule ->
                        rule.limit { limit ->
                            limit.counter = counter
                            limit.minimum = extension.coverage.minimum.get().toBigDecimal()
                        }
                    }
                    rules.rule { rule ->
                        rule.element = "CLASS"
                        rule.excludes = generateJacocoVerificationExclusions(extension) + classBaseline(project, extension)
                        extension.coverage.inclusions.get().takeIf { it.isNotEmpty() }?.let { rule.includes = it }
                        rule.limit { limit ->
                            limit.counter = counter
                            limit.minimum = extension.coverage.classMinimum.get().toBigDecimal()
                        }
                    }
                }
                verification.doLast {
                    LogUtil.verbose("✅ JaCoCo coverage verification completed")
                }
            }
            project.tasks.register(CoverageBaselineTask.TASK_NAME, CoverageBaselineTask::class.java) { task ->
                task.dependsOn("jacocoTestReport")
                task.report.from(project.layout.buildDirectory.file("reports/jacoco/test/jacocoTestReport.xml"))
                task.baseline.set(project.layout.projectDirectory.file(extension.coverage.classBaselineFile))
                task.classMinimum.set(extension.coverage.classMinimum)
                task.counter.set(extension.coverage.counter.orElse(CoverageCounter.INSTRUCTION))
                task.allowGrowth.set(project.providers.gradleProperty(ALLOW_GROWTH_PROPERTY).map { it == "true" }.orElse(false))
                task.projectName.set(project.name)
            }
        }
    }
}
