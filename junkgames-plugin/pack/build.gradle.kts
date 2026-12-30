// JunkPack: one resource pack out of the assets of all plugins, made with AzisabaNetwork/Packed.
plugins {
    id("com.gradleup.shadow")
}

version = "1.0.0"

repositories {
    maven("https://repo.azisaba.net/repository/maven-public/")
    maven("https://repo.azisaba.net/repository/maven-snapshots/")
}

dependencies {
    implementation("net.azisaba.packed:core:1.0.0-R0.5-SNAPSHOT") {
        // on the server already: in JunkGamesCore, and in Paper
        exclude("org.jetbrains.kotlin")
        exclude("org.jetbrains", "annotations")
        exclude("net.kyori")
        exclude("com.google.code.gson")
        exclude("org.joml")
    }
}

tasks {
    jar { archiveClassifier.set("plain") }
    shadowJar {
        archiveBaseName.set("JunkPack")
        archiveClassifier.set("")
        relocate("kotlinx.serialization", "net.azisaba.jg.plugin.pack.libs.serialization")
        filesMatching("META-INF/*.kotlin_module") { duplicatesStrategy = DuplicatesStrategy.INCLUDE }
    }
    build { dependsOn(shadowJar) }
}
