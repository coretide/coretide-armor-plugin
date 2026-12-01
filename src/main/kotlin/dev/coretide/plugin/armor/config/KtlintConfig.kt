/*
 * Copyright 2025 Kushal Patel
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.coretide.plugin.armor.config

import org.gradle.api.SupportsKotlinAssignmentOverloading
import org.gradle.api.provider.Property
import javax.inject.Inject

@SupportsKotlinAssignmentOverloading
abstract class KtlintConfig
    @Inject
    constructor(
        deprecations: Deprecations,
    ) : ToolConfig("ktlint", deprecations) {
        abstract val toolVersion: Property<String>

        abstract val ignoreFailures: Property<Boolean>

        companion object {
            const val DEFAULT_TOOL_VERSION = "1.8.0"
        }
    }
