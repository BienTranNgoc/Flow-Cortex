plugins {
    id("flowcortex.spring-module-conventions")
}

dependencies {
    implementation(project(":modules:llm"))
    implementation(project(":modules:workflow"))
    implementation(project(":modules:media"))
    implementation(project(":modules:credit"))
    implementation(project(":modules:entity"))
    implementation(project(":modules:jobs"))
    implementation(project(":modules:settings"))
    implementation(project(":modules:trash"))
    implementation(project(":shared:web"))
    implementation(project(":shared:security"))

    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    // Gradle exposes a project dependency's `implementation` deps at runtime only,
    // so the web and security types this module compiles against are declared here.
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    // The run-completion listener runs through the persistent publication registry.
    implementation("org.springframework.modulith:spring-modulith-starter-jpa")
    implementation("tools.jackson.core:jackson-databind")
    // @Operation / @Schema give the routes their operation ids and required fields in the OpenAPI snapshot;
    // :boot:app brings springdoc at runtime, so compile-only here.
    compileOnly("org.springdoc:springdoc-openapi-starter-common:${providers.gradleProperty("springdocVersion").get()}")

    testCompileOnly("org.springdoc:springdoc-openapi-starter-common:${providers.gradleProperty("springdocVersion").get()}")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation(platform("org.testcontainers:testcontainers-bom:${providers.gradleProperty("testcontainersVersion").get()}"))
    testImplementation("org.testcontainers:postgresql")
}

tasks.withType<Test> {
    val migrations = rootProject.projectDir.resolve("boot/app/src/main/resources/db/migration")
    systemProperty("flowcortex.migrations.dir", migrations.absolutePath)
    inputs.dir(migrations).withPropertyName("migrations").withPathSensitivity(PathSensitivity.RELATIVE)
}
