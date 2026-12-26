// A service that runs on its own and ships as one jar.
plugins {
    id("openrac.java-conventions")
    application
    id("com.gradleup.shadow")
}

application {
    mainClass.set("com.openrac.${project.name}.Engine")
}

tasks {
    // Run from the repository root, where the .env files are.
    named<JavaExec>("run") {
        workingDir = rootProject.projectDir
    }

    // Flyway finds its PostgreSQL support through service files, so they are merged.
    shadowJar {
        archiveBaseName.set("openrac-${project.name}")
        archiveVersion.set("1.0.0")
        archiveClassifier.set("")
        // The merge only sees every copy when duplicates reach it.
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
        mergeServiceFiles()
        // The logger asks Windows for colours, and Java warns about native calls otherwise.
        manifest.attributes("Enable-Native-Access" to "ALL-UNNAMED")
    }

    // One jar with every dependency inside: buildHubJar, buildApiJar and buildServerJar.
    register("build${project.name.replaceFirstChar(Char::uppercase)}Jar") {
        group = "build"
        description = "Builds the ${project.name} jar."
        dependsOn(shadowJar)
    }
}
