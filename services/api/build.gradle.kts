// The private API staff tools and the website call.
plugins {
    id("openrac.service-conventions")
}

dependencies {
    implementation(project(":common"))
    implementation(libs.h2)
    implementation(libs.bcrypt)
    implementation(libs.gson)
    implementation(libs.netty.codec.http)
    testImplementation(testFixtures(project(":common")))
    testImplementation(project(":server"))
    testImplementation(project(":hub")) {
        // The embedded database already supplies the hub's MVStore version.
        exclude(group = "com.h2database", module = "h2-mvstore")
    }
}

tasks {
    // MODE and the hub address are process-wide constants.
    test {
        systemProperty("io.netty.bootstrap.extensions", "serviceload")
        forkEvery = 1
        maxParallelForks = 1
    }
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

// Whole matches over a line with loss and jitter, against a server in a process of its own.
tasks.register<JavaExec>("movementLoad") {
    group = "verification"
    description = "Play matches with every player's movement and measure the server and the delay."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.openrac.server.net.MovementLoad")
    workingDir = rootProject.projectDir
}

// The players of movementLoad as a folder that runs on any machine with Java.
tasks.register<Sync>("loadFiles") {
    group = "verification"
    description = "Collect what movementLoad needs in build/load."
    from(configurations.testRuntimeClasspath)
    into("classes") { from(sourceSets.test.get().output, sourceSets.main.get().output) }
    into(layout.buildDirectory.dir("load"))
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
