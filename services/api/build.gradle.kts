import java.io.File
import com.github.gradle.node.npm.task.NpmTask

plugins {
    id("openrac.java-conventions")
    id("com.github.node-gradle.node") version "7.1.0"
    application
    alias(libs.plugins.shadow)
}

// The Node download adds a project repository, overriding the settings repositories.
repositories {
    mavenCentral()
}

application {
    mainClass.set("com.openrac.api.Api")
}

dependencies {
    implementation(project(":common"))
    implementation(project(":hub")) {
        // The embedded database already supplies the hub's MVStore version.
        exclude(group = "com.h2database", module = "h2-mvstore")
    }
    implementation(libs.h2)
    implementation(libs.bcrypt)
    implementation(libs.gson)
    implementation(libs.netty.codec.http)
    testImplementation(testFixtures(project(":common")))
    testImplementation(project(":server"))
}

tasks {
    // MODE and the hub address are process-wide constants.
    test {
        systemProperty("browserCheck", providers.gradleProperty("browserCheck").isPresent)
        systemProperty("io.netty.bootstrap.extensions", "serviceload")
        inputs.file("src/test/browser.cjs")
        forkEvery = 1
        maxParallelForks = 1
    }

    named<JavaExec>("run") {
        workingDir = rootProject.projectDir
    }

    shadowJar {
        archiveBaseName.set("openrac-api")
        archiveVersion.set("1.0.0")
        archiveClassifier.set("")
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
        mergeServiceFiles()
    }

    register("buildApiJar") {
        group = "build"
        dependsOn(shadowJar)
    }
}

// TypeScript is a build dependency only. The JDK-only image needs a local Node distribution.
node {
    version.set("22.16.0")
    download.set(System.getenv("PATH").split(File.pathSeparator).none {
        file("$it/node").isFile || file("$it/node.exe").isFile
    })
    nodeProjectDir.set(file("web"))
    npmInstallCommand.set("ci")
}

tasks.npmInstall {
    args.addAll("--ignore-scripts", "--no-audit", "--no-fund")
    environment.put("npm_config_cache", layout.buildDirectory.dir("npm-cache").get().asFile.path)
}

val buildWeb = tasks.register<NpmTask>("buildWeb") {
    dependsOn(tasks.npmInstall)
    inputs.files(fileTree("web") { include("*.ts", "*.json") })
    outputs.dir(layout.buildDirectory.dir("web"))
    args.set(listOf("run", "build"))
}

tasks.processResources {
    into("admin") {
        from(buildWeb)
        from("web") { include("index.html", "admin.css") }
    }
}

// The stock launcher still needs a distinct mod-set listener in all mode.
tasks.register<JavaExec>("runAdmin") {
    group = "application"
    description = "Run the combined server with the panel on 7771 and mod sets on 7772."
    dependsOn(":api:buildApiJar", ":server:buildServerJar")
    classpath = files(project(":server").layout.buildDirectory.file("libs/openrac-server-1.0.0.jar"))
    mainClass.set("com.openrac.server.Server")
    workingDir = rootProject.projectDir
    systemProperty("io.netty.bootstrap.extensions", "serviceload")
    args("--mode", "all", "--http-port", "7772")
}

// Starts its own game server and bots on loopback. No access to a deployment.
tasks.register<JavaExec>("relayLoad") {
    group = "verification"
    description = "Play a local relay and voice load scenario, or compare TCP and UDP."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.openrac.server.net.RelayLoad")
    workingDir = rootProject.projectDir
    jvmArgs("-XX:ActiveProcessorCount=4", "-Dio.netty.eventLoopThreads=2", "-Dio.netty.bootstrap.extensions=serviceload")
}

// A separate JVM can use this classpath inside an isolated Linux network namespace.
tasks.register("loadClasspath") {
    group = "verification"
    description = "Print the local test classpath for the network delay trial."
    val runtime = sourceSets.test.get().runtimeClasspath
    dependsOn(runtime)
    doLast { println(runtime.asPath) }
}

// Keep fixtures off the production runtime classpath.
tasks.register<JavaExec>("runWebDemo") {
    group = "application"
    description = "Start a disposable local hub, game, mod store and account API."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.openrac.api.WebDemo")
    workingDir = rootProject.projectDir
    jvmArgs("-XX:ActiveProcessorCount=4", "-Dio.netty.eventLoopThreads=2", "-Dio.netty.bootstrap.extensions=serviceload")
}

// Keep the fuzzer and the growing corpus out of the test and release classpaths.
val parserSources = sourceSets.create("fuzz") {
    val fixtures = sourceSets.test.get().runtimeClasspath
    compileClasspath += fixtures
    runtimeClasspath += fixtures
}

dependencies {
    add(parserSources.runtimeOnlyConfigurationName, "com.code-intelligence:jazzer:0.30.0")
}

val parsers = linkedMapOf(
    "Framing" to ("net.FramingFuzz" to 65536),
    "Chat" to ("server.net.packets.game.in.ChatFuzz" to 512),
    "Voice" to ("server.net.VoiceFuzz" to 1500),
    "Card" to ("server.chat.CardFuzz" to 1024),
    "Profile" to ("hub.home.ProfileFuzz" to 8192),
    "Web" to ("api.WebFuzz" to 65536)
)
val fuzzSeconds = providers.gradleProperty("fuzzSeconds").orElse("30")
val fuzzTasks = parsers.map { (name, parser) ->
    val output = layout.buildDirectory.dir("fuzz/" + name)
    val seeds = file("src/fuzz/seeds/" + name)
    tasks.register<JavaExec>("fuzz" + name) {
        group = "verification"
        description = "Run the " + name + " parser against its seed corpus."
        classpath = parserSources.runtimeClasspath
        mainClass.set("com.code_intelligence.jazzer.Jazzer")
        jvmArgs("-XX:ActiveProcessorCount=4", "-XX:+EnableDynamicAgentLoading", "-Djdk.attach.allowAttachSelf=true",
            "--enable-native-access=ALL-UNNAMED", "-Xmx512m")
        workingDir(output)
        doFirst {
            val seconds = fuzzSeconds.get().toInt()
            require(seconds > 0) { "fuzzSeconds must be positive" }
            val corpus = output.get().dir("corpus").asFile
            corpus.mkdirs()
            args("--target_class=com.openrac." + parser.first, "--instrumentation_includes=com.openrac.**",
                "-max_total_time=" + seconds, "-max_len=" + parser.second, "-timeout=15",
                corpus.absolutePath, seeds.absolutePath)
        }
    }
}
fuzzTasks.zipWithNext { first, next -> next.configure { mustRunAfter(first) } }
tasks.register("fuzz") {
    group = "verification"
    description = "Run the six Jazzer parsers in sequence (30 seconds each by default)."
    dependsOn(fuzzTasks)
}
