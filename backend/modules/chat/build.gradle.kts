plugins {
    id("flowcortex.spring-module-conventions")
}

dependencies {
    implementation(project(":modules:jobs"))
    implementation(project(":modules:user"))
    implementation(project(":modules:llm"))
    implementation(project(":modules:workflow"))
    implementation(project(":modules:media"))
    implementation(project(":modules:realtime"))
    implementation(project(":modules:onboarding"))
    implementation(project(":shared:web"))
    implementation(project(":shared:security"))
    implementation(project(":shared:ratelimit"))

    // Gradle exposes a project dependency's `implementation` deps at runtime only,
    // so the web/security types this module compiles against are declared here.
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    implementation("tools.jackson.core:jackson-databind")
    // Validates the arguments of a model's tool call against the tool's declared schema.
    implementation("com.networknt:json-schema-validator:${providers.gradleProperty("jsonSchemaValidatorVersion").get()}")
    implementation("io.micrometer:micrometer-core")
    implementation("io.micrometer:context-propagation")
    // @Operation / @Schema shape the OpenAPI snapshot; :boot:app brings springdoc at runtime,
    // so compile-only here.
    compileOnly("org.springdoc:springdoc-openapi-starter-common:${providers.gradleProperty("springdocVersion").get()}")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation(testFixtures(project(":shared:ratelimit")))
}
