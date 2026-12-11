plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
}

// Robolectric fetches its android-all runtime jar itself, inside the test JVM, where Gradle's repository retry does not
// reach: a rate-limited runner (Maven Central answers 429 to a fresh one) turns that fetch into an AssertionError inside
// Robolectric's MavenArtifactFetcher, which reads like a broken test. Warming its own cache with curl only helped when
// the curl happened to win the same race. So the jars are resolved here instead - Gradle retries a failed fetch, and CI
// already restores its dependency cache - copied into one directory, and Robolectric is told to stay offline and use it.
// A Robolectric bump means a new jar name here; the tests fail loudly if one is missing rather than reaching the network.
// The runtimes the tests ask for: SDK 31 and 34 (their @Config values) and 35 (the app's target, which a test with no
// @Config gets). One configuration each, because they are the same module at three versions: in a single configuration
// Gradle's conflict resolution keeps only the newest, and the older two would never be copied.
val robolectricRuntimes = listOf(
    "12-robolectric-7732740-i7",
    "14-robolectric-10818077-i7",
    "15-robolectric-12650502-i7",
).map { version ->
    configurations.create("robolectricRuntime${version.substringBefore('-')}") {
        isCanBeConsumed = false
        isCanBeResolved = true
        project.dependencies.add(name, "org.robolectric:android-all-instrumented:$version")
    }
}
val robolectricRuntimeDir = layout.buildDirectory.dir("robolectric-runtime")
val copyRobolectricRuntime = tasks.register<Copy>("robolectricRuntimeJars") {
    group = "verification"
    description = "Copies the Android runtimes Robolectric would download into build/robolectric-runtime."
    from(robolectricRuntimes)
    into(robolectricRuntimeDir)
}

// Unit-test coverage with Gradle's own JaCoCo plugin (no added dependency). Every JVM test task runs with the agent;
// `jacocoUnitTestReport` in each module writes XML + CSV for its own classes, crediting any module's tests that ran
// them (every module's .exec is read). Run it after the tests, in its own invocation. Reported, never a gate:
// docs/TESTING.md › Coverage. tools/test-report reads the CSVs.
subprojects {
    fun wireCoverage(android: Boolean) {
        apply(plugin = "jacoco")
        extensions.configure<JacocoPluginExtension> { toolVersion = "0.8.13" }
        tasks.withType<Test>().configureEach {
            // Every JVM test task runs Robolectric against the copied runtimes and never the network (see above).
            dependsOn(copyRobolectricRuntime)
            systemProperty("robolectric.offline", "true")
            // A cache hit brings back the JUnit results but not a file a test wrote, and the
            // pictures the screenshot tasks draw are what CI uploads: declared here so a hit
            // restores them instead of leaving the job with nothing to upload.
            outputs.dir(layout.buildDirectory.dir("screenshots"))
            systemProperty("robolectric.dependency.dir", robolectricRuntimeDir.get().asFile.absolutePath)
            extensions.configure<JacocoTaskExtension> {
                // Robolectric loads the classes under test through its own class loader.
                isIncludeNoLocationClasses = true
                excludes = listOf("jdk.internal.*")
            }
        }
        val root = rootProject.layout.projectDirectory
        tasks.register<JacocoReport>("jacocoUnitTestReport") {
            group = "verification"
            description = "Unit-test coverage of this module's classes (XML + CSV)."
            executionData.from(
                rootProject.fileTree(root) { include("core/*/build/jacoco/*.exec", "feature/*/build/jacoco/*.exec", "app/build/jacoco/*.exec") },
            )
            val classes = if (android) "tmp/kotlin-classes/debug" else "classes/kotlin/main"
            classDirectories.from(
                fileTree(layout.buildDirectory.dir(classes)) {
                    exclude(
                        "**/R.class", "**/R$*.class", "**/BuildConfig.*", "**/*_Factory*", "**/*_HiltModules*", "**/Hilt_*",
                        "**/*_MembersInjector*", "**/*_Impl*", "**/dagger/**", "**/hilt_aggregated_deps/**", "**/*ComposableSingletons*",
                    )
                },
            )
            sourceDirectories.from(files("src/main/kotlin", "src/main/java"))
            reports {
                xml.required.set(true)
                csv.required.set(true)
                html.required.set(false)
            }
        }
    }
    pluginManager.withPlugin("com.android.library") { wireCoverage(android = true) }
    pluginManager.withPlugin("com.android.application") { wireCoverage(android = true) }
    pluginManager.withPlugin("org.jetbrains.kotlin.jvm") { wireCoverage(android = false) }
}

// ---------------------------------------------------------------------------
// Build-speed measurement. Off unless panelglass.taskTimings is set, and skipped
// under the configuration cache (a task listener is not part of the cache).
// One line per task start and end, so a CI log says where the time went.
// ---------------------------------------------------------------------------
if (providers.gradleProperty("panelglass.taskTimings").isPresent &&
    !gradle.startParameter.isConfigurationCacheRequested
) {
    val buildStart = System.nanoTime()
    val taskStart = java.util.concurrent.ConcurrentHashMap<String, Long>()
    gradle.addListener(object : org.gradle.api.execution.TaskExecutionListener {
        override fun beforeExecute(task: org.gradle.api.Task) {
            taskStart[task.path] = System.nanoTime()
            println("TIMING start ${task.path} ${(System.nanoTime() - buildStart) / 1_000_000}ms")
        }

        override fun afterExecute(task: org.gradle.api.Task, state: org.gradle.api.tasks.TaskState) {
            val started = taskStart[task.path] ?: buildStart
            println("TIMING end ${task.path} ${(System.nanoTime() - started) / 1_000_000}ms")
        }
    })
}
