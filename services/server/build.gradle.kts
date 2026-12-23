// The game server: parties and their traffic, listed by a hub.
plugins {
    id("openrac.java-conventions")
    application
    alias(libs.plugins.shadow)
}

application {
    mainClass.set("com.openrac.server.Server")
}

dependencies {
    implementation(project(":common"))
    implementation(project(":hub")) {
        exclude(group = "com.h2database", module = "h2-mvstore")
    }
    implementation(project(":api"))
    implementation(libs.netty.codec.http)
    implementation(libs.gson)
    implementation(libs.h2) // Shares the API's MVStore implementation.

    testImplementation(testFixtures(project(":common")))
    testImplementation(libs.bcrypt) // Pre-migration account for the TLS login tests.
}

tasks {
    // The operator fixture loads its own process-wide identity and private storage.
    val testOperator = register<Test>("testOperator") {
        testClassesDirs = sourceSets.test.get().output.classesDirs
        classpath = sourceSets.test.get().runtimeClasspath
        include("**/OperatorTests.class")
    }

    named<Test>("test") {
        exclude("**/OperatorTests.class")
        dependsOn(testOperator)
    }

    // Run from the repository root, where the .env files are.
    named<JavaExec>("run") {
        workingDir = rootProject.projectDir
    }

    // Flyway, through the hub, finds its PostgreSQL support through service files.
    shadowJar {
        archiveBaseName.set("openrac-server")
        archiveVersion.set("1.0.0")
        archiveClassifier.set("")
        // The merge only sees every copy when duplicates reach it.
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
        mergeServiceFiles()
    }

    // One jar with every dependency inside, run by scripts/run_server.sh.
    register<Copy>("buildServerJar") {
        group = "build"
        description = "Builds the server jar."
        dependsOn(shadowJar)
        from(rootProject.file(".env.defaults"))
        into(layout.buildDirectory.dir("libs"))
    }
}
