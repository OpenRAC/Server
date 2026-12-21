// Shared code: the wire protocol (packet ids, opcodes, buffers, codecs, pipeline), the logger
// and the environment.
plugins {
    id("openrac.java-conventions")
    `java-library`
    `java-test-fixtures`
}

dependencies {
    // Exposed so consumers compile against the pipeline's Netty types.
    api(libs.netty.codec.base)
    api(libs.netty.handler)
    // The unclassified artifact alone contains no native engines.
    listOf("linux-aarch_64", "linux-x86_64", "osx-aarch_64", "osx-x86_64", "windows-x86_64").forEach { platform ->
        runtimeOnly(variantOf(libs.netty.native) { classifier(platform) })
    }
    implementation(libs.bcpkix)
    implementation(libs.gson)

    // Reads .env.defaults and .env for the environment.
    implementation(libs.dotenv.java)

    // The embedded peer the services' tests send packets through.
    testFixturesImplementation(platform(libs.junit.bom))
    testFixturesImplementation(libs.junit.jupiter)
}
