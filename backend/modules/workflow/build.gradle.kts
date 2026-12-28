plugins {
    id("flowcortex.spring-module-conventions")
}

dependencies {
    implementation(project(":modules:user"))
    implementation(project(":modules:media"))
    implementation(project(":modules:credit"))
    implementation(project(":modules:realtime"))
    implementation(project(":modules:jobs"))
    implementation(project(":modules:llm"))
    implementation(project(":modules:connector"))
    implementation(project(":modules:settings"))
    implementation(project(":modules:notification"))
    implementation(project(":modules:mail"))
    implementation(project(":modules:cvcheck"))
    implementation(project(":modules:trash"))
    implementation(project(":shared:web"))
    implementation(project(":shared:security"))
    implementation(project(":shared:ratelimit"))

    // Gradle exposes a project dependency's `implementation` deps at runtime only,
    // so the web/security types this module compiles against are declared here.
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    // InputResolver parses a referenced step's JSON output directly.
    implementation("com.fasterxml.jackson.core:jackson-databind")
    // The HTTP converter is Jackson 3, so request and response bodies are typed with its JsonNode.
    implementation("tools.jackson.core:jackson-databind")
    // Persistent Event Publication Registry: an after-commit listener crash mid-run
    // redelivers instead of losing the run (schema: V2026.09.22.003__event_publication.sql).
    implementation("org.springframework.modulith:spring-modulith-starter-jpa")
    // The reaper and the result path count what they close and what they discard.
    implementation("io.micrometer:micrometer-core")
    // The run id travels as trace baggage on everything a run sends.
    implementation("io.micrometer:micrometer-tracing")
    // Reads the IP-to-country database (DB-IP Lite or GeoLite2 Country) the clip region guard resolves addresses with.
    implementation("com.maxmind.geoip2:geoip2:${providers.gradleProperty("geoip2Version").get()}")
    // Reads and writes XLSX and DOCX, and writes PDF, for the document and export steps.
    implementation("org.apache.poi:poi-ooxml:${providers.gradleProperty("poiVersion").get()}")
    implementation("org.apache.pdfbox:pdfbox:${providers.gradleProperty("pdfboxVersion").get()}")
    // Runs a member's own pattern in text.validate in linear time; java.util.regex backtracks.
    implementation("com.google.re2j:re2j:${providers.gradleProperty("re2jVersion").get()}")
    // @Schema marks always-present response fields required in the OpenAPI snapshot; :boot:app
    // brings springdoc (and these annotations) at runtime, so compile-only here.
    compileOnly("org.springdoc:springdoc-openapi-starter-common:${providers.gradleProperty("springdocVersion").get()}")

    // Proves the artifact writer's output matches contracts/workflow-artifact.schema.json; the runtime parser is
    // hand-written, so the validator stays off the runtime classpath.
    testImplementation("com.networknt:json-schema-validator:${providers.gradleProperty("jsonSchemaValidatorVersion").get()}")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.security:spring-security-test")
    // The atomic step-claim IT needs a real Postgres (no H2), scoped to this module's
    // own @DataJpaTest since the Flyway-migrated schema lives in :boot:app.
    testImplementation(platform("org.testcontainers:testcontainers-bom:${providers.gradleProperty("testcontainersVersion").get()}"))
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:junit-jupiter")
    testImplementation("org.testcontainers:postgresql")
    // Boot 4.1 moved @DataJpaTest / @AutoConfigureTestDatabase out of
    // spring-boot-test-autoconfigure into their own starters.
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
}

tasks.withType<Test> {
    // The default 512 MB test heap ran out (OutOfMemoryError in CI) once the module's Spring test
    // contexts, each with its own Testcontainers Postgres pool, grew past what it holds.
    maxHeapSize = "2g"
    // Bound cached @DataJpaTest contexts so distinct @Import/@MockitoBean slices cannot accumulate
    // Hikari pools past the shared Postgres container's max_connections (100).
    systemProperty("spring.test.context.cache.maxSize", "6")
    // The Flyway migrations live in :boot:app; the step-transition IT runs on that real schema.
    // Declared as an input too, or a migration-only edit would be served from the build cache.
    val migrations = rootProject.projectDir.resolve("boot/app/src/main/resources/db/migration")
    systemProperty("flowcortex.migrations.dir", migrations.absolutePath)
    inputs.dir(migrations).withPropertyName("migrations").withPathSensitivity(PathSensitivity.RELATIVE)
    // contracts/limits.json (the repo root is backend/'s parent) holds values the worker shares.
    val contracts = rootProject.projectDir.parentFile.resolve("contracts")
    systemProperty("flowcortex.contracts.dir", contracts.absolutePath)
    inputs.dir(contracts).withPropertyName("contracts").withPathSensitivity(PathSensitivity.RELATIVE)
    // -Dflowcortex.contracts.update=true makes StepParamSchemasContractTest rewrite contracts/step-param-schemas.json;
    // the task must then run even when its inputs did not change.
    if (System.getProperty("flowcortex.contracts.update") == "true") {
        systemProperty("flowcortex.contracts.update", "true")
        outputs.upToDateWhen { false }
    }
    // The step-failure code scan reads every module's main sources; declared as an input too, or a
    // source-only edit would be served from the build cache.
    val modules = rootProject.projectDir.resolve("modules")
    systemProperty("flowcortex.backend.modules.dir", modules.absolutePath)
    inputs.files(fileTree(modules) { include("*/src/main/java/**/*.java") })
        .withPropertyName("backendMainSources").withPathSensitivity(PathSensitivity.RELATIVE)
}
