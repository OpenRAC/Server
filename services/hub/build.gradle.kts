// The hub players reach first: the game server list and the accounts.
plugins {
    id("openrac.service-conventions")
    `java-library`
}

dependencies {
    api(project(":common"))

    implementation(libs.bcrypt)
    implementation(libs.icu)
    implementation(libs.mvstore)

    testImplementation(testFixtures(project(":common")))
    testImplementation(libs.flyway.core) // The migration tests drive Flyway themselves.
    testImplementation(libs.flyway.postgresql)
}
