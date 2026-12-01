/*
 * Copyright 2025 Kushal Patel
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.coretide.plugin.armor.git

import dev.coretide.plugin.armor.CodeArmorExtension
import dev.coretide.plugin.armor.codestats.CodeStatsFiles
import dev.coretide.plugin.armor.codestats.CodeStatsPaths
import dev.coretide.plugin.armor.task.InstallGitHooksTask
import dev.coretide.plugin.armor.task.UninstallGitHooksTask
import org.gradle.api.Project
import org.gradle.api.logging.Logger
import java.io.File

/**
 * Git hooks CodeArmor manages.
 *
 * Hooks are only ever written by `armorInstallGitHooks` and removed by `armorUninstallGitHooks`.
 * Nothing is written while Gradle configures a build: that would change files under `.git` as a
 * side effect of any build, including on CI, and invalidates the configuration cache on the next run.
 */
object GitHooksManager {
    /** Marks a hook as written by CodeArmor, so it can be upgraded or removed safely. */
    const val MARKER = "CODEARMOR-MANAGED-HOOK"

    /**
     * Text in the hooks CodeArmor 0.1.x wrote during configuration, before [MARKER] existed. The
     * 0.1.3 pre-commit hook calls tasks that no longer exist, so installing removes it.
     */
    private val LEGACY_SIGNATURES = listOf("CodeArmor: Running pre-push", "CodeArmor: Running pre-commit")

    fun registerTasks(
        project: Project,
        extension: CodeArmorExtension,
    ) {
        project.tasks.register("armorInstallGitHooks", InstallGitHooksTask::class.java) { task ->
            task.gradleRootDirectory.set(project.rootDir)
            task.prePushEnabled.set(extension.gitHooks.prePush)
            task.prePushTasks.set(extension.checks.prePush)
            task.conventionalCommits.set(extension.gitHooks.conventionalCommits)
            task.conventionalCommitTypes.set(extension.gitHooks.conventionalCommitTypes)
            task.secretScan.set(extension.secretScan)
        }
        registerUninstallTask(project)
    }

    fun registerUninstallTask(project: Project) {
        project.tasks.register("armorUninstallGitHooks", UninstallGitHooksTask::class.java) { task ->
            task.gradleRootDirectory.set(project.rootDir)
        }
    }

    /** The hooks CodeArmor may install, and so remove. */
    val HOOKS = listOf("pre-push", "commit-msg", "pre-commit")

    /** A Conventional Commit type: a plain word, which the commit-msg hook's pattern can hold as it is. */
    val COMMIT_TYPE = Regex("[A-Za-z0-9_-]+")

    /** True for a hook CodeArmor wrote, in this version or in 0.1.x. */
    fun isManagedByCodeArmor(hook: File): Boolean {
        if (!hook.isFile) return false
        return MARKER in hook.readText() || isLegacy(hook)
    }

    /** True for a hook CodeArmor 0.1.x wrote during configuration. */
    fun isLegacy(hook: File): Boolean {
        if (!hook.isFile) return false
        val text = hook.readText()
        return MARKER !in text && LEGACY_SIGNATURES.any { it in text }
    }

    /**
     * The commit-msg hook. The message's first line must read `type(scope)!: description`, with a type from
     * [types]; the scope and `!` are optional. Merge, revert, fixup!, squash! and amend! commits pass: git writes
     * those subjects itself.
     */
    fun commitMsgScript(types: List<String>): String {
        val pattern = "^(${types.joinToString("|")})(\\([^)]+\\))?!?: [^ ]"
        return """
            |#!/bin/sh
            |# $MARKER
            |# Installed by `./gradlew armorInstallGitHooks`; `./gradlew armorUninstallGitHooks` removes it.
            |# Rejects a commit message that is not a Conventional Commit.
            |# Skip it once with `git commit --no-verify`.
            |
            |subject=${'$'}(grep -v '^#' "${'$'}1" | sed -n '/[^[:space:]]/{p;q;}')
            |case "${'$'}subject" in
            |  "Merge "* | "Revert "* | "fixup! "* | "squash! "* | "amend! "*) exit 0 ;;
            |esac
            |if printf '%s\n' "${'$'}subject" | grep -Eq ${shellQuote(pattern)}; then
            |  exit 0
            |fi
            |echo "❌ CodeArmor: the commit message is not a Conventional Commit:"
            |printf '   %s\n' "${'$'}subject"
            |echo "   Start it with a type, an optional scope, and a colon, for example:"
            |echo "   feat(parser): accept dates without a year"
            |echo ${shellQuote("   Types: ${types.joinToString(", ")}")}
            |echo "   Skip this check once with: git commit --no-verify"
            |exit 1
            |
        """.trimMargin()
    }

    /**
     * The pre-commit hook. It scans the staged changes with gitleaks (or `CODEARMOR_GITLEAKS`) and blocks a commit
     * that adds a secret. Without gitleaks it warns and lets the commit through.
     */
    fun secretScanScript(): String =
        """
        |#!/bin/sh
        |# $MARKER
        |# Installed by `./gradlew armorInstallGitHooks`; `./gradlew armorUninstallGitHooks` removes it.
        |# Scans the staged changes for secrets with gitleaks, and blocks a commit that adds one.
        |# Skip it once with `git commit --no-verify`.
        |
        |gitleaks="${'$'}{CODEARMOR_GITLEAKS:-gitleaks}"
        |if ! command -v "${'$'}gitleaks" >/dev/null 2>&1; then
        |  echo "⚠️ CodeArmor: gitleaks is not installed, so the staged changes were not scanned for secrets."
        |  echo "   Install it: https://github.com/gitleaks/gitleaks#installing"
        |  exit 0
        |fi
        |# gitleaks 8.19 replaced `protect --staged` with `git --pre-commit --staged`.
        |if "${'$'}gitleaks" git --help >/dev/null 2>&1; then
        |  "${'$'}gitleaks" git --pre-commit --staged --redact --no-banner
        |else
        |  "${'$'}gitleaks" protect --staged --redact --no-banner
        |fi
        |if [ "${'$'}?" -ne 0 ]; then
        |  echo "❌ CodeArmor: gitleaks found a secret in the staged changes, or could not scan them, so the commit was blocked."
        |  echo "   Remove the secret, or mark a false positive with a gitleaks:allow comment or in .gitleaksignore."
        |  echo "   Skip the scan once with: git commit --no-verify"
        |  exit 1
        |fi
        |
        """.trimMargin()

    /**
     * The pre-push hook. It runs [tasks] from the Gradle root, which may be a subdirectory of the
     * repository, and blocks the push when they fail. `git push --no-verify` skips it once.
     */
    fun prePushScript(
        gradleRootFromTopLevel: String,
        tasks: List<String>,
    ): String {
        val gradleRoot =
            if (gradleRootFromTopLevel.isEmpty()) {
                "\"\$(git rev-parse --show-toplevel)\""
            } else {
                "\"\$(git rev-parse --show-toplevel)\"/${shellQuote(gradleRootFromTopLevel)}"
            }
        val announce = shellQuote("🛡️ CodeArmor: running pre-push checks: ${tasks.joinToString(" ")}")
        return """
            |#!/bin/sh
            |# $MARKER
            |# Installed by `./gradlew armorInstallGitHooks`; `./gradlew armorUninstallGitHooks` removes it.
            |# Runs CodeArmor's pre-push checks and blocks the push when they fail.
            |# Skip it once with `git push --no-verify`.
            |
            |cd $gradleRoot || exit 1
            |
            |run_gradle() {
            |  if [ -f ./gradlew ]; then
            |    sh ./gradlew "${'$'}@"
            |  else
            |    gradle "${'$'}@"
            |  fi
            |}
            |
            |echo $announce
            |# Git passes the refs being pushed on stdin; Gradle must not consume them.
            |if run_gradle --quiet ${tasks.joinToString(" ") { shellQuote(it) }} </dev/null; then
            |  echo "✅ CodeArmor: pre-push checks passed"
            |else
            |  echo "❌ CodeArmor: pre-push checks failed, so the push was blocked."
            |  echo "   Fix the failures, or skip the checks once with: git push --no-verify"
            |  exit 1
            |fi
            |
        """.trimMargin()
    }

    /**
     * Warns when `core.hooksPath` makes Git ignore the repository's own hooks directory, which is
     * where CodeArmor installs.
     */
    fun reportHooksPath(
        repository: GitRepository,
        logger: Logger,
    ) {
        val configured = repository.hooksPath ?: return
        val hooksPath = repository.resolveHooksPath(configured)
        if (hooksPath.canonicalFile == repository.hooksDir.canonicalFile) return
        if (CodeStatsFiles.isCodeStatsHooksDir(hooksPath)) {
            // The code stats router hands every hook over to what Git ran before it was installed.
            val target = CodeStatsFiles.dispatchDirectory(repository, CodeStatsPaths.fromEnvironment())
            if (target.canonicalFile == repository.hooksDir.canonicalFile) {
                logger.lifecycle(
                    "ℹ️ core.hooksPath points at the code stats hooks, which hand pre-push over to " +
                        "${repository.hooksDir}, so CodeArmor's pre-push hook runs",
                )
            } else {
                logger.warn(
                    "⚠️ core.hooksPath points at the code stats hooks, which hand pre-push over to $target. " +
                        "Run CodeArmor's hook from its pre-push: ${File(repository.hooksDir, "pre-push").absolutePath}",
                )
            }
            return
        }
        logger.warn(
            "⚠️ core.hooksPath is set to $configured, so Git runs hooks from there instead of " +
                "${repository.hooksDir}. Unless that directory hands pre-push over to " +
                "${repository.hooksDir}, run CodeArmor's hook from its pre-push: " +
                File(repository.hooksDir, "pre-push").absolutePath,
        )
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
