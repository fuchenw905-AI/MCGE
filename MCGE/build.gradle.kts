plugins { java }

group = "io.mcge"
version = "2.0.0-b3"

// 目标运行时 Java 21（Paper 1.21.11 要求）。
// 抽象层源码不依赖 21 的语言特性，因此也能用低版本编译器做等价验收入口。
java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(21)) }
}

repositories {
    mavenCentral()
    // 官方 getting-started 核验过的仓库（见 MCGE_PE_API_核验报告.md §1）
    maven { url = uri("https://repo.codemc.io/repository/maven-releases/") }
}

// B3：适配层独立 sourceSet，是唯一允许依赖 PacketEvents 的地方（D016）。
// 不挂到 check，保证 gradle selfTest / gradle check 仍然是零外部依赖验收。
sourceSets {
    create("adapter") {
        java.setSrcDirs(listOf("src/adapter/java"))
        compileClasspath += sourceSets["main"].output
    }
}

// 双端交叉一致性测试需要客户端两个零依赖类（AttestCodec / AttestMac）。
// 直接把客户端源码根挂进 test，但排除依赖 Fabric API 的 McgeAttestClient，
// 这样 gradle selfTest 与沙盒手动 javac 跑的是同一批源码，不产生副本、不会漂移。
sourceSets.named("test") {
    java.srcDir("../MCGE-Client/src/main/java")
    java.exclude("io/mcge/client/McgeAttestClient.java")
}

dependencies {
    "adapterCompileOnly"("com.github.retrooper:packetevents-spigot:2.11.0")
}

// B2/B3 抽象层零外部依赖：不引入 Bukkit / JUnit。
// selfTest 是纯 main 自测，沙盒与本地都能跑；JUnit 5 在 B4+ 引入。
tasks.register<JavaExec>("selfTest") {
    group = "verification"
    description = "Run zero-dependency self tests for core/config/reputation/firewall/codec"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("io.mcge.McgeSelfTest")
}

tasks.named("check") { dependsOn("selfTest") }

// 适配层真实编译验收：本地需能访问 CodeMC 仓库
tasks.register("verifyAdapter") {
    group = "verification"
    description = "Compile the PacketEvents adapter against the real 2.11.0 jar"
    dependsOn("compileAdapterJava")
}
