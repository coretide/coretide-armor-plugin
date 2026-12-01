import org.gradle.api.provider.Property
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import org.gradle.plugin.compatibility.compatibility
import org.gradle.process.ExecOperations
import org.gradle.process.ExecResult
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Callable
import javax.inject.Inject

plugins {
    kotlin("jvm") version "2.2.21"
    `java-gradle-plugin`
    `maven-publish`
    signing
    id("org.jreleaser") version "1.25.0"
    id("com.gradle.plugin-publish") version "2.1.1"
    id("org.gradle.plugin-compatibility") version "1.1.0"
}

group = "dev.coretide.plugin"

abstract class BuildscriptGitValueSource : ValueSource<String, BuildscriptGitValueSource.Parameters> {
    interface Parameters : ValueSourceParameters {
        val projectDir: Property<String>
    }

    @get:Inject
    abstract val execOperations: ExecOperations

    override fun obtain(): String {
        val projectDirPath = parameters.projectDir.get()
        val projectDir = File(projectDirPath)

        val tagRef = System.getenv("CI_COMMIT_TAG")
        if (tagRef?.startsWith("v") == true) {
            return tagRef.removePrefix("v")
        }

        val githubRef = System.getenv("GITHUB_REF")
        if (githubRef?.startsWith("refs/tags/v") == true) {
            return githubRef.removePrefix("refs/tags/v")
        }

        val gitDir = File(projectDir, ".git")
        if (!gitDir.exists()) {
            return "0.1.0-SNAPSHOT"
        }

        return try {
            val exactTagOutput = ByteArrayOutputStream()
            val exactTagResult: ExecResult =
                execOperations.exec {
                    workingDir = projectDir
                    commandLine("git", "describe", "--tags", "--exact-match", "HEAD")
                    standardOutput = exactTagOutput
                    isIgnoreExitValue = true
                }
            if (exactTagResult.exitValue == 0) {
                val tag = exactTagOutput.toString().trim()
                return tag.removePrefix("v")
            }
            val latestOutput = ByteArrayOutputStream()
            val latestTagResult: ExecResult =
                execOperations.exec {
                    workingDir = projectDir
                    commandLine("git", "describe", "--tags", "--abbrev=0")
                    standardOutput = latestOutput
                    isIgnoreExitValue = true
                }
            if (latestTagResult.exitValue == 0) {
                val tag = latestOutput.toString().trim()
                val version = tag.removePrefix("v")
                "$version-SNAPSHOT"
            } else {
                "0.1.0-SNAPSHOT"
            }
        } catch (e: Exception) {
            println("   ❌ Git command failed: ${e.message}")
            "0.1.0-SNAPSHOT"
        }
    }
}

val gitVersionProvider: Provider<String> =
    providers.of(BuildscriptGitValueSource::class.java) {
        parameters.projectDir.set(project.projectDir.absolutePath)
    }

version = gitVersionProvider.get()

// The plugin's own version, which armorInfo prints.
val pluginVersionResource =
    tasks.register<WriteProperties>("pluginVersionResource") {
        destinationFile = layout.buildDirectory.file("generated/resources/version/dev/coretide/plugin/armor/codearmor.properties")
        property("version", gitVersionProvider)
    }

sourceSets.main {
    resources.srcDir(files(layout.buildDirectory.dir("generated/resources/version")).builtBy(pluginVersionResource))
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
    withSourcesJar()
    withJavadocJar()
}

// Built with JDK 21 but compiled for Java 17, so Gradle 9 can load the plugin whether it runs on
// JDK 17 or 21. `release` also sets the Java version the published metadata advertises.
tasks.withType<JavaCompile>().configureEach {
    options.release = 17
}

repositories {
    mavenCentral()
    gradlePluginPortal()
}

// The Kotlin Gradle plugin, for TestKit builds only: TestKit loads the plugin under test in its own class
// loader, so detekt, which CodeArmor applies, can only see the Kotlin plugin's classes if it is on the same
// injected classpath. Test builds then apply it without a version. It is not a dependency of the plugin.
val kotlinPluginForTests: Configuration by configurations.creating {
    isCanBeConsumed = false
    attributes {
        // The variant Gradle itself would pick when resolving the plugin.
        val runtime = configurations.runtimeClasspath.get().attributes
        runtime.keySet().forEach { key ->
            @Suppress("UNCHECKED_CAST")
            attribute(key as Attribute<Any>, runtime.getAttribute(key)!!)
        }
    }
}

tasks.pluginUnderTestMetadata {
    pluginClasspath.from(kotlinPluginForTests)
}

dependencies {
    implementation(gradleApi())
    implementation(gradleKotlinDsl())
    implementation("com.github.spotbugs.snom:spotbugs-gradle-plugin:6.5.9")
    implementation("org.sonarsource.scanner.gradle:sonarqube-gradle-plugin:7.3.1.8318")
    implementation("org.owasp:dependency-check-gradle:12.2.2")
    implementation("dev.detekt:detekt-gradle-plugin:2.0.0-alpha.6")
    implementation("org.jlleitschuh.gradle:ktlint-gradle:12.1.2")
    implementation("org.gradle:test-retry-gradle-plugin:1.6.6")
    implementation("org.jetbrains.kotlinx:kover-gradle-plugin:0.9.10")
    implementation("info.solidsoft.gradle.pitest:gradle-pitest-plugin:1.19.0")
    implementation("net.ltgt.gradle:gradle-errorprone-plugin:5.1.1")
    implementation("com.github.ben-manes:gradle-versions-plugin:0.54.0")
    implementation("org.cyclonedx:cyclonedx-gradle-plugin:3.4.1")
    implementation("me.champeau.gradle:japicmp-gradle-plugin:0.4.6")
    // Applied by id only. Its Kotlin 2.4 libraries stay off the compile classpath, which this Kotlin cannot read.
    // Without its Kotlin BOM: the BOM's constraints lifted the Kotlin daemon client on every build's classpath to 2.4,
    // and the Kotlin Gradle plugin of an older Kotlin, such as 2.2, then failed to reach its daemon ("Daemon
    // compilation failed") and compiled without it.
    runtimeOnly("com.autonomousapps:dependency-analysis-gradle-plugin:3.19.2") {
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-bom")
    }
    kotlinPluginForTests("org.jetbrains.kotlin:kotlin-gradle-plugin:2.2.21")
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

gradlePlugin {
    website = "https://github.com/coretide/coretide-armor-plugin"
    vcsUrl = "https://github.com/coretide/coretide-armor-plugin"

    plugins {
        register("codeArmor") {
            id = "dev.coretide.plugin.armor"
            implementationClass = "dev.coretide.plugin.armor.CodeArmorPlugin"
            displayName = "CodeArmor Plugin"
            description = "Comprehensive code quality and security plugin for Java/Kotlin projects"
            tags = listOf("code-quality", "security", "kotlin", "java")
            // Shown on the Plugin Portal; ConfigurationCacheTest checks that the cache is reused.
            compatibility {
                features {
                    configurationCache = true
                }
            }
        }
    }
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            artifactId = "code-armor-plugin"
            from(components["java"])

            pom {
                name = "CodeArmor Plugin"
                description = "Comprehensive code quality and security plugin for Java/Kotlin projects"
                url = "https://github.com/coretide/coretide-armor-plugin"

                licenses {
                    license {
                        name = "Apache License, Version 2.0"
                        url = "https://www.apache.org/licenses/LICENSE-2.0"
                    }
                }

                developers {
                    developer {
                        id = "coretide"
                        name = "Kushal Patel"
                        email = "contact@coretide.dev"
                    }
                }

                scm {
                    connection = "scm:git:git://github.com/coretide/coretide-armor-plugin.git"
                    developerConnection = "scm:git:ssh://github.com/coretide/coretide-armor-plugin.git"
                    url = "https://github.com/coretide/coretide-armor-plugin"
                }
            }
        }

        withType<MavenPublication> {
            pom {
                name = "CodeArmor Plugin"
                description = "Comprehensive code quality and security plugin for Java/Kotlin projects"
                url = "https://github.com/coretide/coretide-armor-plugin"

                licenses {
                    license {
                        name = "Apache License, Version 2.0"
                        url = "https://www.apache.org/licenses/LICENSE-2.0"
                    }
                }

                developers {
                    developer {
                        id = "coretide"
                        name = "Kushal Patel"
                        email = "contact@coretide.dev"
                    }
                }

                scm {
                    connection = "scm:git:git://github.com/coretide/coretide-armor-plugin.git"
                    developerConnection = "scm:git:ssh://github.com/coretide/coretide-armor-plugin.git"
                    url = "https://github.com/coretide/coretide-armor-plugin"
                }
            }
        }
    }

    repositories {
        maven {
            name = "staging"
            url = uri(layout.buildDirectory.dir("staging-deploy"))
        }
    }
}

signing {
    // Only releases need signatures: publishing to a remote or staging repository, the Plugin
    // Portal, or through JReleaser. Decided lazily, once the task graph is known -- reading the
    // graph while configuring always saw it empty -- so `publishToMavenLocal` works without a GPG key.
    setRequired(
        Callable {
            gradle.taskGraph.allTasks.any { task ->
                task is PublishToMavenRepository || task.name == "publishPlugins" || task.name.startsWith("jreleaser")
            }
        },
    )
    if (System.getenv("CI") == "true") {
        val signingKey = System.getenv("GPG_PRIVATE_KEY") ?: System.getenv("JRELEASER_GPG_SECRET_KEY")
        val signingPassword = System.getenv("GPG_PASSPHRASE") ?: System.getenv("JRELEASER_GPG_PASSPHRASE")
        if (signingKey != null && signingPassword != null) {
            useInMemoryPgpKeys(signingKey, signingPassword)
        } else {
            useGpgCmd()
        }
    } else {
        useGpgCmd()
    }
    sign(publishing.publications)
}

tasks.withType<Sign>().configureEach {
    onlyIf("signatures are only needed when publishing a release") { signing.isRequired }
}

tasks.withType<AbstractPublishToMaven>().configureEach {
    val signingTasks = tasks.withType<Sign>()
    mustRunAfter(signingTasks)
}

tasks.withType<PublishToMavenRepository>().configureEach {
    dependsOn(tasks.withType<Sign>())
}

tasks.named("publishPlugins") {
    dependsOn(tasks.withType<Sign>())
}

tasks.named<Jar>("jar") {
    archiveFileName.set("code-armor-plugin-${gitVersionProvider.get()}.jar")
}

tasks.register("showVersion") {
    doLast {
        println("Current version: ${gitVersionProvider.get()}")
    }
}

jreleaser {
    project {
        name.set("code-armor-plugin")
        description.set("Comprehensive code quality and security plugin for Java/Kotlin projects")
        authors.set(listOf("Kushal Patel"))
        license.set("Apache-2.0")
        copyright.set("2025 Kushal Patel")

        links {
            homepage.set("https://github.com/coretide/coretide-armor-plugin")
            bugTracker.set("https://github.com/coretide/coretide-armor-plugin/issues")
        }

        inceptionYear.set("2025")
        vendor.set("Kushal Patel")
    }

    signing {
        active.set(org.jreleaser.model.Active.RELEASE)
        armored.set(true)
    }

    deploy {
        maven {
            mavenCentral {
                register("sonatype") {
                    active.set(org.jreleaser.model.Active.RELEASE)
                    url.set("https://central.sonatype.com/api/v1/publisher")
                    connectTimeout.set(60)
                    readTimeout.set(300)
                    retryDelay.set(10)
                    stagingRepositories.add("build/staging-deploy")
                    maxRetries.set(3)
                }
            }
        }
    }

    release {
        github {
            enabled.set(false)
            name.set("coretide-armor-plugin")
            repoUrl.set("https://github.com/coretide/coretide-armor-plugin")
            tagName.set("{{projectVersion}}")
            releaseName.set("{{projectVersion}}")
        }
    }
}

tasks.register("createStagingDir") {
    doLast {
        layout.buildDirectory
            .dir("staging-deploy")
            .get()
            .asFile
            .mkdirs()
    }
}

tasks.named("jreleaserDeploy") {
    dependsOn("createStagingDir")
}

tasks.test {
    useJUnitPlatform()
    // Print a failing test's full assertion message, which for TestKit tests includes the build's
    // output, so a CI failure can be diagnosed from the log alone.
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
        // Like javac's --release: fail the build on any JDK API newer than 17.
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}

tasks.configureEach {
    when {
        name.contains("dependencyCheck") -> {
            notCompatibleWithConfigurationCache("OWASP dependency check uses runtime project access")
        }

        name.contains("sonar") -> {
            notCompatibleWithConfigurationCache("SonarQube uses runtime project access")
        }

        name.contains("veracode") -> {
            notCompatibleWithConfigurationCache("Veracode uses runtime project access")
        }
    }
}

gradle.taskGraph.whenReady {
    val hasConfigurationCacheIndicators =
        System.getProperty("org.gradle.configuration-cache") != null ||
            System.getProperty("org.gradle.unsafe.configuration-cache") != null ||
            System.getenv("GRADLE_OPTS")?.contains("configuration-cache") == true

    if (hasConfigurationCacheIndicators) {
        println("🔧 Configuration cache detected - third-party plugins may show compatibility warnings")
        println("💡 These warnings are from external plugins and don't affect your code quality")
    }
}
