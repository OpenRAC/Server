plugins {
    id("openrac.java-conventions")
    application
    alias(libs.plugins.shadow)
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
