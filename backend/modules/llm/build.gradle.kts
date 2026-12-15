plugins {
    id("flowcortex.spring-module-conventions")
}

dependencies {
    implementation(project(":shared:web"))
    implementation(project(":shared:security"))
    // The text price routes read and change per-model prices through the credit api package.
    implementation(project(":modules:credit"))
    // The Ark file sweep runs as a cluster job.
    implementation(project(":modules:jobs"))

    // RestClient and its HTTP request factories.
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("tools.jackson.core:jackson-databind")
    // The cooldown store's own small connection pool and plain JDBC statements.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    // Parses answers to strip links, images and HTML.
    implementation("org.commonmark:commonmark:${providers.gradleProperty("commonmarkVersion").get()}")
    // Every provider call is timed by outcome and model.
    implementation("io.micrometer:micrometer-core")
    // A call with a deadline runs each attempt on its own thread that keeps the caller's observation.
    implementation("io.micrometer:context-propagation")
    // @Operation / @ApiResponse shape the OpenAPI snapshot; :boot:app brings springdoc at runtime,
    // so compile-only here.
    compileOnly("org.springdoc:springdoc-openapi-starter-common:${providers.gradleProperty("springdocVersion").get()}")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
}
