// The game server: parties and their traffic, listed by a hub.
plugins {
    id("openrac.service-conventions")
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

    // The menu checker starts the jar with the settings beside it.
    named("buildServerJar") {
        val settings = rootProject.file(".env.defaults")
        val jars = layout.buildDirectory.dir("libs")
        doLast { settings.copyTo(jars.get().file(settings.name).asFile, overwrite = true) }
    }
}
