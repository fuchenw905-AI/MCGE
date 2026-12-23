plugins {
    java
    `java-library`
}

group = "io.mcge"
version = "2.0.0"

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(21)) }
}

repositories {
    mavenCentral()
    maven { url = uri("https://repo.papermc.io/repository/maven-public/") }
    maven { url = uri("https://repo.codemc.io/repository/maven-releases/") }
}

// 把零依赖抽象层与 PE 适配层源码并进本工程，一次 build 产出完整插件 jar。
// 这样玩家服上只需装 PacketEvents 前置 + 本插件，不需要额外的 core jar。
sourceSets.named("main") {
    java.setSrcDirs(listOf(
        "src/main/java",
        "../MCGE/src/main/java",
        "../MCGE/src/adapter/java"
    ))
    resources.setSrcDirs(listOf("src/main/resources", "../MCGE/src/main/resources"))
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    compileOnly("com.github.retrooper:packetevents-spigot:2.11.0")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-Xlint:deprecation")
}

tasks.named<Jar>("jar") {
    archiveBaseName.set("MCGE")
    archiveVersion.set("2.0.0")
    // 不打版本号以外的后缀，产物固定为 MCGE-2.0.0.jar
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

tasks.register<Copy>("dist") {
    group = "distribution"
    description = "把插件 jar 复制到 dist/"
    from(tasks.jar)
    into("../dist")
}
