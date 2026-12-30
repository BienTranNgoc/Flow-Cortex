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
    implementation(project(":shared:ratelimit"))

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

    // MeasureFilmAssistant builds the llm module's gateway, whose telemetry takes a registry.
    testImplementation("io.micrometer:micrometer-core")
}

// Asks real models the made-up questions of film-assistant-cases.json; run by hand only. Without MEASURE_PAID=true it
// makes no call. MEASURE_MODELS, MEASURE_MAX_USD and GEMINI_API_KEY are read from the environment too.
tasks.register<JavaExec>("measureFilmAssistant") {
    group = "film"
    description = "Measures how well a model serves the film assistant; without MEASURE_PAID=true it prints the plan"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.flowcortex.film.application.MeasureFilmAssistant")
    maxHeapSize = "256m"
    systemProperty("stdout.encoding", "UTF-8")
}

tasks.withType<Test>().configureEach {
    // The widths the worker breaks the text of a card by (the repo root is backend/'s parent). Declared as an input
    // too, or an edit of the table alone would be served from the build cache.
    val widths = rootProject.projectDir.parentFile.resolve("worker/fonts/glyph-advances.json")
    systemProperty("flowcortex.glyph-advances", widths.absolutePath)
    inputs.file(widths).withPropertyName("glyphAdvances").withPathSensitivity(PathSensitivity.RELATIVE)
}
