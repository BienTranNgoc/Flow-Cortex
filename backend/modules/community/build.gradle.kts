plugins {
    id("flowcortex.spring-module-conventions")
}

dependencies {
    implementation(project(":modules:user"))
    implementation(project(":modules:profile"))
    implementation(project(":modules:media"))
    implementation(project(":modules:workflow"))
    implementation(project(":modules:notification"))
    implementation(project(":shared:web"))
    implementation(project(":shared:security"))
    implementation(project(":shared:ratelimit"))

    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    // Gradle exposes a project dependency's `implementation` deps at runtime only,
    // so the web/security types this module compiles against are declared here.
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    // @Operation / @Schema shape the OpenAPI snapshot; :boot:app brings springdoc at runtime, so compile-only here.
    compileOnly("org.springdoc:springdoc-openapi-starter-common:${providers.gradleProperty("springdocVersion").get()}")

    testImplementation(testFixtures(project(":shared:ratelimit")))
    testImplementation(platform("org.testcontainers:testcontainers-bom:${providers.gradleProperty("testcontainersVersion").get()}"))
    testImplementation("org.testcontainers:postgresql")
}

tasks.withType<Test> {
    val migrations = rootProject.projectDir.resolve("boot/app/src/main/resources/db/migration")
    systemProperty("flowcortex.migrations.dir", migrations.absolutePath)
    inputs.dir(migrations).withPropertyName("migrations").withPathSensitivity(PathSensitivity.RELATIVE)
}
