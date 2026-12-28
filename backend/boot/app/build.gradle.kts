import flowcortex.jacoco.FlowCortexJacoco
import java.io.File

plugins {
    id("flowcortex.spring-boot-app-conventions")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.modulith:spring-modulith-starter-core")
    // Telemetry: spans and logs over OTLP (export off unless OTEL_*_EXPORTER=otlp), metrics scraped
    // from the management port, module and JDBC observations. JDBC parameter values stay out.
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    implementation("io.micrometer:micrometer-registry-prometheus")
    implementation("io.opentelemetry.instrumentation:opentelemetry-logback-appender-1.0:${providers.gradleProperty("otelLogbackAppenderVersion").get()}")
    implementation("org.springframework.modulith:spring-modulith-starter-insight")
    implementation("net.ttddyy.observation:datasource-micrometer-spring-boot:${providers.gradleProperty("datasourceMicrometerVersion").get()}")
    // The management chain matches actuator endpoints with Boot's EndpointRequest.
    implementation("org.springframework.boot:spring-boot-starter-security")
    // Pinned exactly: 3.1.1 is where springdoc's Boot 4 / Jackson 3 introspection settled.
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:${providers.gradleProperty("springdocVersion").get()}")
    // Every module + shared library, so Modulith scans the whole com.flowcortex tree.
    implementation(project(":modules:user"))
    implementation(project(":modules:workflow"))
    implementation(project(":modules:media"))
    implementation(project(":modules:credit"))
    implementation(project(":modules:jobs"))
    implementation(project(":modules:llm"))
    implementation(project(":modules:support"))
    implementation(project(":modules:content"))
    implementation(project(":modules:settings"))
    implementation(project(":modules:space"))
    implementation(project(":modules:drive"))
    implementation(project(":modules:profile"))
    implementation(project(":modules:asset"))
    implementation(project(":modules:entity"))
    implementation(project(":modules:realtime"))
    implementation(project(":modules:onboarding"))
    implementation(project(":modules:notification"))
    implementation(project(":modules:mail"))
    implementation(project(":modules:connector"))
    implementation(project(":modules:billing"))
    implementation(project(":modules:chat"))
    implementation(project(":modules:cvcheck"))
    implementation(project(":modules:trend"))
    implementation(project(":modules:notification"))
    implementation(project(":modules:mail"))
    implementation(project(":modules:trash"))
    implementation(project(":modules:community"))
    implementation(project(":modules:film"))
    implementation(project(":shared:web"))
    implementation(project(":shared:security"))
    implementation(project(":shared:ratelimit"))
    // The limiter store builds its own Hikari pool from Boot's JdbcConnectionDetails.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(testFixtures(project(":shared:ratelimit")))
    // Boot 4 moved the MVC test slice out of spring-boot-starter-test.
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation(platform("org.testcontainers:testcontainers-bom:${providers.gradleProperty("testcontainersVersion").get()}"))
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:junit-jupiter")
    testImplementation("org.testcontainers:postgresql")
    testImplementation("org.testcontainers:rabbitmq")
    testImplementation("org.testcontainers:minio")
    testImplementation("com.networknt:json-schema-validator:${providers.gradleProperty("jsonSchemaValidatorVersion").get()}")
    // The media ITs play the worker: raw AMQP on the broker, raw S3 on the object store.
    testImplementation("org.springframework.boot:spring-boot-starter-amqp")
    // The registration ITs replace JavaMailSender with a capturing one.
    testImplementation("org.springframework.boot:spring-boot-starter-mail")
    testImplementation(platform("software.amazon.awssdk:bom:${providers.gradleProperty("awsSdkVersion").get()}"))
    testImplementation("software.amazon.awssdk:s3")
    // The module convention puts JPA/Flyway/security on the runtime classpath only;
    // this module's own tests compile against them directly.
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa")
    testImplementation("org.flywaydb:flyway-core")
    testImplementation("org.springframework.boot:spring-boot-flyway")
    // spring-boot-resttestclient's auto-config needs RestTemplateBuilder (spring-boot-restclient).
    testImplementation("org.springframework.boot:spring-boot-resttestclient")
    testImplementation("org.springframework.boot:spring-boot-restclient")
    testImplementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    // The publication ITs declare their own @ApplicationModuleListener probes.
    testImplementation("org.springframework.modulith:spring-modulith-events-api")

    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly("org.flywaydb:flyway-database-postgresql")
    testRuntimeOnly("org.postgresql:postgresql")
}

tasks.withType<Test> {
    // Every distinct @SpringBootTest property set is its own cached context, each a full application.
    // Evicting the least recently used keeps at most 8 alive. Each context grows with every module, and
    // 2 GB, 3 GB, 4 GB, then 5 GB, ran out in CI as the modules grew with eight full contexts alive, so the
    // heap is 6 GB (one test JVM, 16 GB runners).
    maxHeapSize = "6g"
    systemProperty("spring.test.context.cache.maxSize", "8")
    // A real env var, as a deployed environment would set it; clearly a test fixture.
    environment("JWT_SECRET", "test-only-jwt-signing-secret-not-a-real-credential-32b")
    // The shipped text models run on a local Ollama no test has. The suite stubs Gemini, so it keeps Gemini
    // chains; the Ollama tests name their models themselves, and ShippedGeminiSlotsTest checks the defaults.
    environment("FLOWCORTEX_CHAT_MODEL", "gemini-3.5-flash")
    environment("FLOWCORTEX_LLM_TEXT_DEFAULT_MODEL", "gemini-3.8-flash")
    environment("FLOWCORTEX_EMBEDDING_MODEL", "gemini-embedding-001")
    environment("FLOWCORTEX_DUB_TRANSLATE_MODELS", "gemini-3.5-flash-lite,gemini-3.8-flash")
    environment("FLOWCORTEX_SUPPORT_ASSISTANT_MODEL", "gemini-3.5-flash-lite,gemini-3.8-flash")
    environment("FLOWCORTEX_IMAGE_INSPECTION_MODELS", "gemini-3.5-flash-lite")
    environment("FLOWCORTEX_CV_CHECK_MODELS", "gemini-3.5-flash-lite,gemini-3.8-flash")
    environment("FLOWCORTEX_CV_RANK_MODEL", "gemini-3.5-flash-lite")
    environment("FLOWCORTEX_QA_QUESTIONS_MODELS", "gemini-3.5-flash-lite")
    environment("FLOWCORTEX_RUN_INSIGHT_MODELS", "gemini-3.5-flash-lite")
    environment("FLOWCORTEX_CHAT_MEMORY_MODELS", "gemini-3.8-flash,gemini-3.5-flash-lite")
    // Absolute path to the committed OpenAPI snapshot; the repo root is backend/'s parent.
    systemProperty(
        "flowcortex.openapi.docsFile",
        rootProject.projectDir.parentFile.resolve("docs/openapi.yaml").absolutePath,
    )
    // The round-trip IT validates the raw job bytes against the committed schema; declared as an
    // input too, or a schema-only edit would be served from the build cache.
    systemProperty(
        "flowcortex.contracts.dir",
        rootProject.projectDir.parentFile.resolve("contracts").absolutePath,
    )
    inputs.dir(rootProject.projectDir.parentFile.resolve("contracts"))
        .withPropertyName("contracts")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

// ITs tagged multi-instance boot extra full app contexts of their own; sharing the main suite's
// heap with its context cache runs it out of memory, so they get a JVM of their own.
val testShardIndex = providers.gradleProperty("testShardIndex").orNull?.toInt()
val testShardTotal = providers.gradleProperty("testShardTotal").orNull?.toInt()

if (testShardTotal != null || testShardIndex != null) {
    require(testShardTotal != null && testShardIndex != null && testShardTotal > 0 && testShardIndex in 0 until testShardTotal) {
        "Both -PtestShardIndex (0..N-1) and -PtestShardTotal (> 0) must be set together."
    }
}

tasks.test {
    useJUnitPlatform {
        excludeTags("multi-instance")
    }
    if (testShardTotal != null && testShardIndex != null) {
        inputs.property("testShardIndex", testShardIndex)
        inputs.property("testShardTotal", testShardTotal)
        extensions.extraProperties.set(FlowCortexJacoco.EXTRA_SHARD_INDEX, testShardIndex)
        extensions.extraProperties.set(FlowCortexJacoco.EXTRA_SHARD_TOTAL, testShardTotal)
        extensions.extraProperties.set(FlowCortexJacoco.EXTRA_OPENAPI_EXCLUDED, true)
        val testSourceRoot = file("src/test/java")
        val allTestSources = fileTree(testSourceRoot) { include("**/*.java") }
            .files
            .map { it.relativeTo(testSourceRoot).invariantSeparatorsPath }
            // OpenApiSnapshotTest runs in the dedicated OpenAPI drift-check job in CI.
            .filterNot { it == "com/flowcortex/app/openapi/OpenApiSnapshotTest.java" }
            .sorted()
        val start = testShardIndex * allTestSources.size / testShardTotal
        val end = (testShardIndex + 1) * allTestSources.size / testShardTotal
        val shardPatterns = allTestSources.subList(start, end).flatMap { relPath ->
            val base = relPath.removeSuffix(".java")
            listOf("$base.class", "$base\$*.class")
        }
        include(shardPatterns)
    }
}

val multiInstanceTest by tasks.registering(Test::class) {
    description = "Runs the ITs tagged multi-instance in their own JVM."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("multi-instance")
    }
    shouldRunAfter(tasks.test)
}

FlowCortexJacoco.registerJacocoManifestTask(project, multiInstanceTest)

val appTestExec = layout.buildDirectory.asFile.map { File(it, "jacoco/test.exec") }
val appMultiExec = layout.buildDirectory.asFile.map { File(it, "jacoco/multiInstanceTest.exec") }
val localAppExecFiles = files(
    provider { listOf(appTestExec.get(), appMultiExec.get()).filter { it.isFile } },
)

tasks.jacocoTestReport {
    mustRunAfter(multiInstanceTest)
    executionData.setFrom(localAppExecFiles)
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.test, multiInstanceTest)
    executionData.setFrom(localAppExecFiles)
}

tasks.check {
    dependsOn(multiInstanceTest)
}
