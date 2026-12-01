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
import dev.coretide.plugin.armor.util.LogUtil
import org.gradle.api.Project
import org.jlleitschuh.gradle.ktlint.KtlintExtension
import org.jlleitschuh.gradle.ktlint.reporter.ReporterType

object KtlintConfigurator {
    const val PLUGIN_ID = "org.jlleitschuh.gradle.ktlint"
    const val CHECK_TASK = "ktlintCheck"
    const val FORMAT_TASK = "ktlintFormat"
    private const val KOTLIN_JVM_PLUGIN_ID = "org.jetbrains.kotlin.jvm"

    fun configure(
        project: Project,
        extension: CodeArmorExtension,
    ) {
        if (!extension.ktlint.enabled.get() || !project.plugins.hasPlugin(KOTLIN_JVM_PLUGIN_ID)) return
        project.pluginManager.apply(PLUGIN_ID)
        project.extensions.configure(KtlintExtension::class.java) { ktlint ->
            ktlint.version.set(extension.ktlint.toolVersion)
            ktlint.ignoreFailures.set(extension.ktlint.ignoreFailures)
            ktlint.filter { filter ->
                filter.exclude { element ->
                    element.file.path.contains("/build/") || element.file.path.contains("/generated/")
                }
            }
            ktlint.reporters { reporters ->
                reporters.reporter(ReporterType.PLAIN)
                reporters.reporter(ReporterType.CHECKSTYLE)
            }
        }
        LogUtil.verbose("🎨 ktlint ${extension.ktlint.toolVersion.get()} configured for ${project.name}")
    }
}
