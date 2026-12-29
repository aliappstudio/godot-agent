import org.gradle.internal.os.OperatingSystem

plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("com.example.godotaiagent.windows.WindowsMainKt")
    applicationName = "GodotAIAgent"
}

dependencies {
    implementation(project(":shared-core"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.okhttp)
    implementation(libs.org.json)
    implementation(libs.flatlaf)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

val fatJar by tasks.registering(Jar::class) {
    group = "distribution"
    description = "Assembles an executable fat JAR for Godot AI Agent Desktop."
    archiveBaseName.set("GodotAIAgent-x64")
    archiveClassifier.set("all")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest {
        attributes["Main-Class"] = "com.example.godotaiagent.windows.WindowsMainKt"
    }
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({
        configurations.runtimeClasspath.get().filter { it.name.endsWith(".jar") }.map { zipTree(it) }
    })
}

val prepareJpackageInput by tasks.registering(Copy::class) {
    group = "distribution"
    dependsOn(tasks.jar)
    from(tasks.jar.get().archiveFile)
    from(configurations.runtimeClasspath)
    into(layout.buildDirectory.dir("jpackage-input"))
}

val generateWindowsIco by tasks.registering(JavaExec::class) {
    group = "distribution"
    description = "Generates godotaiagent.ico for Windows EXE and installer."
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("com.example.godotaiagent.windows.WindowsIconCliKt")
    args(layout.buildDirectory.file("windows-assets/godotaiagent.ico").get().asFile.absolutePath)
}

fun configureJpackageTask(name: String, packageType: String, extraArgs: List<String>) {
    tasks.register(name) {
        group = "distribution"
        description = "Builds native Windows x64 $packageType using JDK jpackage (must run on Windows x64)."
        dependsOn(prepareJpackageInput, generateWindowsIco)
        doLast {
            if (!OperatingSystem.current().isWindows) {
                throw GradleException(
                    "Windows native packaging (jpackage --type $packageType) requires a Windows x64 host with JDK 17+ and WiX Toolset. " +
                        "Run windows-agent/build-windows.ps1 on Windows or use the included GitHub Actions workflow (.github/workflows/build-windows.yml)."
                )
            }
            val inputDir = layout.buildDirectory.dir("jpackage-input").get().asFile
            val outDir = layout.buildDirectory.dir("windows-dist").get().asFile.apply { mkdirs() }
            val icoFile = layout.buildDirectory.file("windows-assets/godotaiagent.ico").get().asFile
            val mainJarName = tasks.jar.get().archiveFileName.get()
            val appVersion = (project.findProperty("windowsAppVersion") as? String)
                ?.trim()
                ?.takeIf { Regex("""^\d+\.\d+\.\d+$""").matches(it) }
                ?: "1.0.0"
            // Execute jpackage process
            val cmd = mutableListOf(
                "jpackage",
                "--type", packageType,
                "--name", "Godot AI Agent",
                "--app-version", appVersion,
                "--vendor", "Godot AI Agent",
                "--description", "Voice & AI Autonomous Assistant for Godot 4 on Windows",
                "--input", inputDir.absolutePath,
                "--dest", outDir.absolutePath,
                "--main-jar", mainJarName,
                "--main-class", "com.example.godotaiagent.windows.WindowsMainKt",
                "--icon", icoFile.absolutePath
            ) + extraArgs
            val pb = ProcessBuilder(cmd)
            pb.environment().remove("GRADLE_OPTS")
            pb.environment().remove("GRADLE_VERSION")
            val proc = pb.inheritIO().start()
            val code = proc.waitFor()
            if (code != 0) {
                throw GradleException("jpackage exited with code $code")
            }
        }
    }
}

configureJpackageTask(
    name = "packageWindowsAppImage",
    packageType = "app-image",
    extraArgs = emptyList()
)

configureJpackageTask(
    name = "packageWindowsExeInstaller",
    packageType = "exe",
    extraArgs = listOf("--win-dir-chooser", "--win-menu", "--win-shortcut", "--win-per-user-install")
)

configureJpackageTask(
    name = "packageWindowsMsi",
    packageType = "msi",
    extraArgs = listOf("--win-dir-chooser", "--win-menu", "--win-shortcut", "--win-per-user-install")
)
