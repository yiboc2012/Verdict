plugins {
    java
}

group = "com.verdict.ac"
version = "2.0.0-mc26.4.1"

java {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.4.1.build.94-beta")
    compileOnly("io.netty:netty-transport:4.2.19.Final")
    compileOnly("io.netty:netty-handler:4.2.19.Final")
    compileOnly("io.netty:netty-buffer:4.2.19.Final")
    compileOnly("io.netty:netty-common:4.2.19.Final")
    compileOnly("it.unimi.dsi:fastutil:8.5.19")

    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("io.papermc.paper:paper-api:26.4.1.build.94-beta")
    testImplementation("io.netty:netty-transport:4.2.19.Final")
    testImplementation("io.netty:netty-handler:4.2.19.Final")
    testImplementation("io.netty:netty-buffer:4.2.19.Final")
    testImplementation("io.netty:netty-common:4.2.19.Final")
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(25)
}

tasks.processResources {
    filteringCharset = "UTF-8"
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
}

tasks.test {
    useJUnitPlatform()
}

tasks.jar {
    archiveBaseName.set("Verdict")
    archiveVersion.set(project.version.toString())
}
