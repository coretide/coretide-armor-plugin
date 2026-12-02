/*
 * Copyright 2025 Kushal Patel
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

@file:Suppress("unused")

package dev.coretide.plugin.armor.enumeration

/**
 * What the coverage gates count, set with `coverage { counter }`. The names are JaCoCo's counters, and Kover's
 * coverage units.
 *
 * @property label The unit in messages: "at least 95% of lines".
 */
enum class CoverageCounter(
    val label: String,
) {
    /** Bytecode instructions: JaCoCo's default, and the finest grain. */
    INSTRUCTION("instructions"),

    /** Source lines with at least one covered instruction: Kover's default. */
    LINE("lines"),

    /** The outcomes of `if`, `when` and `switch`; a class with no branches has none to count and is skipped. */
    BRANCH("branches"),
}
